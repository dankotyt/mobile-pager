package com.pager.app.alert

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.MutableLiveData
import com.pager.app.R
import com.pager.app.call.CallActivity
import com.pager.app.call.CallState
import com.pager.app.call.WebRtcManager
import com.pager.app.duty.DutyUser
import com.pager.app.log.LogEntry
import org.json.JSONObject
import org.webrtc.IceCandidate
import org.webrtc.SessionDescription

class AlertService : Service() {

    private var socketManager: SocketManager? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val binder = LocalBinder()

    private val NOTIF_ID = 1001
    private val CHANNEL_ID = "alert_channel"
    private val CALL_CHANNEL_ID = "call_channel"

    private var currentCallId: String? = null
    private var webrtcManager: WebRtcManager? = null

    inner class LocalBinder : Binder() {
        fun getService(): AlertService = this@AlertService
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("Ожидание...").build())

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Alert::WakeLock")

        val prefs = getSharedPreferences("auth", MODE_PRIVATE)
        val token = prefs.getString("access_token", null)
        val userId = prefs.getString("user_id", null)

        if (token == null || userId == null) {
            Log.e("AlertService", "Нет токена/userId — сервис остановлен")
            stopSelf()
            return
        }

        socketManager = SocketManager(token, userId, this)
        socketManager?.connect()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        webrtcManager?.dispose()
        webrtcManager = null
        socketManager?.disconnect()
        if (wakeLock?.isHeld == true) wakeLock?.release()
        super.onDestroy()
    }

    fun sendAlert(targetUserId: String) {
        socketManager?.sendAlert(targetUserId)
    }

    fun acceptCurrentAlert() {
        socketManager?.acceptAlert()
    }

    fun onClientsUpdate(list: List<DutyUser>) {
        clientsList.postValue(list)
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    fun onIncomingAlert(from: String) {
        if (wakeLock?.isHeld != true) {
            wakeLock?.acquire(10 * 60 * 1000L)
        }
        val acceptIntent = Intent(this, AlertActivity::class.java).apply {
            putExtra("from", from)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingAccept = PendingIntent.getActivity(
            this, 0, acceptIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = buildNotification("Вас оповещает $from")
            .addAction(R.drawable.ic_accept, "Принять", pendingAccept)
            .setFullScreenIntent(pendingAccept, true)
            .build()
        NotificationManagerCompat.from(this).notify(NOTIF_ID, notification)
        socketManager?.startAlertSound()
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    fun onAlertAccepted() {
        socketManager?.stopAlertSound()
        if (wakeLock?.isHeld == true) wakeLock?.release()
        NotificationManagerCompat.from(this).notify(NOTIF_ID, buildNotification("Готов к работе").build())
    }

    fun onAlertAcceptedByTarget(by: String?) {
        alertAcceptedBy.postValue(by)
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    fun onAlertTimeout() {
        socketManager?.stopAlertSound()
        if (wakeLock?.isHeld == true) wakeLock?.release()
        NotificationManagerCompat.from(this).notify(NOTIF_ID, buildNotification("Оповещение истекло").build())
    }

    fun onAlertTimeoutForSender(targetUserId: String?) {
        alertTimeoutTarget.postValue(targetUserId)
    }

    fun onSocketError(message: String) {
        Log.w("AlertService", "Ошибка от сервера: $message")
    }

    fun onLogUpdate(entry: LogEntry) {
        val current = logEntries.value.orEmpty()
        logEntries.postValue(current + entry)
    }

    fun loadInitialLogs() {
        socketManager?.requestLogs { list -> logEntries.postValue(list) }
    }

    // ---------- Звонки ----------

    fun sendCallRequest(targetUserId: String) {
        socketManager?.sendCallRequest(targetUserId)
    }

    fun acceptCall(callId: String) {
        socketManager?.acceptCall(callId)
        currentCallId = callId
        initializeWebRtc(isCaller = false)
    }

    fun rejectCall(callId: String) {
        socketManager?.rejectCall(callId)
    }

    fun endCurrentCall() {
        currentCallId?.let { callId ->
            socketManager?.endCall(callId)
            endCallCleanup()
        }
    }

    fun toggleSpeaker(enabled: Boolean) {
        webrtcManager?.setSpeakerMode(enabled)
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    fun onIncomingCall(from: String, callId: String) {
        currentCallId = callId
        callState.postValue(CallState.Incoming(from, callId))
        if (wakeLock?.isHeld != true) {
            wakeLock?.acquire(10 * 60 * 1000L)
        }
        val callIntent = Intent(this, CallActivity::class.java).apply {
            putExtra("from", from)
            putExtra("callId", callId)
            putExtra("mode", "incoming")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingCall = PendingIntent.getActivity(
            this, 2, callIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = buildCallNotification("Входящий звонок от $from")
            .setFullScreenIntent(pendingCall, true)
            .build()
        NotificationManagerCompat.from(this).notify(NOTIF_ID + 1, notification)
    }

    fun onCallAcceptedByRemote(by: String?, callId: String?) {
        if (callId != null && callId == currentCallId) {
            callState.postValue(CallState.Connecting)
            // Caller создаёт offer после принятия звонка callee
            webrtcManager?.createOffer()
        }
        callAcceptedBy.postValue(by)
    }

    fun onCallRejectedByRemote(by: String?) {
        currentCallId = null
        callState.postValue(CallState.Ended("rejected"))
        callRejectedBy.postValue(by)
        endCallCleanup()
    }

    fun onCallEndedByRemote(by: String?) {
        callEndedBy.postValue(by)
        endCallCleanup()
    }

    fun onCallTimeout(role: String?, callId: String?) {
        callTimeoutRole.postValue(role)
        endCallCleanup()
    }

    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    fun onCallStartedLocally(from: String, callId: String) {
        currentCallId = callId
        callState.postValue(CallState.Connecting)
        if (wakeLock?.isHeld != true) {
            wakeLock?.acquire(10 * 60 * 1000L)
        }
        val callIntent = Intent(this, CallActivity::class.java).apply {
            putExtra("from", from)
            putExtra("callId", callId)
            putExtra("mode", "outgoing")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(callIntent)
    }

    fun onCallSignal(signalData: JSONObject) {
        val type = signalData.optString("type")
        when (type) {
            "offer" -> {
                val sdp = SessionDescription(SessionDescription.Type.OFFER, signalData.optString("sdp"))
                webrtcManager?.setRemoteDescription(sdp)
                // Callee создаёт answer после получения offer
                webrtcManager?.createAnswer()
            }
            "answer" -> {
                val sdp = SessionDescription(SessionDescription.Type.ANSWER, signalData.optString("sdp"))
                webrtcManager?.setRemoteDescription(sdp)
                callState.postValue(CallState.Active(System.currentTimeMillis()))
            }
            "candidate" -> {
                val candidate = IceCandidate(
                    signalData.optString("sdpMid"),
                    signalData.optInt("sdpMLineIndex"),
                    signalData.optString("candidate")
                )
                webrtcManager?.addIceCandidate(candidate)
            }
        }
    }

    private fun initializeWebRtc(isCaller: Boolean) {
        webrtcManager?.dispose()
        val manager = WebRtcManager(this)

        manager.onConnected = {
            Log.i("AlertService", "WebRTC connected")
            callState.postValue(CallState.Active(System.currentTimeMillis()))
        }
        manager.onDisconnected = {
            Log.i("AlertService", "WebRTC disconnected")
            endCallCleanup()
        }
        manager.onLocalSdp = { sdp ->
            currentCallId?.let { callId ->
                Log.i("AlertService", "Sending SDP: ${sdp.type}")
                socketManager?.sendCallSignal(callId, JSONObject().apply {
                    put("type", sdp.type.canonicalForm())
                    put("sdp", sdp.description)
                })
            }
        }
        manager.onIceCandidate = { candidate ->
            currentCallId?.let { callId ->
                Log.i("AlertService", "Sending ICE candidate")
                socketManager?.sendCallSignal(callId, JSONObject().apply {
                    put("type", "candidate")
                    put("sdpMid", candidate.sdpMid)
                    put("sdpMLineIndex", candidate.sdpMLineIndex)
                    put("candidate", candidate.sdp)
                })
            }
        }
        manager.onError = { error ->
            Log.e("AlertService", "WebRTC error: $error")
            endCallCleanup()
        }

        manager.initialize()
        manager.createPeerConnection()
        webrtcManager = manager

        // Caller создаёт offer сразу (callee создаст answer когда получит offer через onCallSignal)
        if (isCaller) {
            manager.createOffer()
        }
    }

    private fun endCallCleanup() {
        webrtcManager?.dispose()
        webrtcManager = null
        currentCallId = null
        callState.postValue(CallState.Idle)
        if (wakeLock?.isHeld == true) wakeLock?.release()
        NotificationManagerCompat.from(this).cancel(NOTIF_ID + 1)
    }

    private fun buildNotification(text: String) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setContentTitle("Дежурный пейджер")
        .setContentText(text)
        .setSmallIcon(R.drawable.ic_notification)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_ALARM)

    private fun buildCallNotification(text: String) = NotificationCompat.Builder(this, CALL_CHANNEL_ID)
        .setContentTitle("Звонок")
        .setContentText(text)
        .setSmallIcon(R.drawable.ic_notification)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_CALL)
        .setOngoing(true)

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val alertChannel = NotificationChannel(CHANNEL_ID, "Оповещения", NotificationManager.IMPORTANCE_HIGH)
            val callChannel = NotificationChannel(CALL_CHANNEL_ID, "Звонки", NotificationManager.IMPORTANCE_HIGH)
            callChannel.setShowBadge(false)
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(alertChannel)
            nm.createNotificationChannel(callChannel)
        }
    }

    companion object {
        fun start(context: Context) = context.startForegroundService(Intent(context, AlertService::class.java))
        fun stop(context: Context) = context.stopService(Intent(context, AlertService::class.java))

        val clientsList = MutableLiveData<List<DutyUser>>(emptyList())
        val alertAcceptedBy = MutableLiveData<String?>(null)
        val alertTimeoutTarget = MutableLiveData<String?>(null)
        val logEntries = MutableLiveData<List<LogEntry>>(emptyList())

        val callState = MutableLiveData<CallState>(CallState.Idle)
        val callAcceptedBy = MutableLiveData<String?>(null)
        val callRejectedBy = MutableLiveData<String?>(null)
        val callEndedBy = MutableLiveData<String?>(null)
        val callTimeoutRole = MutableLiveData<String?>(null)
    }
}
