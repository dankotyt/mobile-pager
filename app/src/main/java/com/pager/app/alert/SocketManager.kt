package com.pager.app.alert

import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import com.pager.app.R
import com.pager.app.auth.Config
import com.pager.app.duty.DutyUser
import com.pager.app.log.LogEntry
import io.socket.client.Ack
import io.socket.client.IO
import io.socket.client.Socket
import org.json.JSONArray
import org.json.JSONObject
import android.annotation.SuppressLint
import java.net.URISyntaxException

@SuppressLint("MissingPermission")
class SocketManager(
    private val token: String,
    private val userId: String,
    private val service: AlertService
) {
    private var socket: Socket? = null
    private var mediaPlayer: MediaPlayer? = null
    private var manualDisconnect = false
    private var originalAlarmVolume: Int = -1
    private var vibrator: Vibrator? = null

    fun connect() {
        manualDisconnect = false
        try {
            val options = IO.Options().apply {
                auth = mapOf("token" to token)
                reconnection = true
                reconnectionDelay = 5000
            }
            socket = IO.socket(Config.SERVER_URL, options)

            socket?.on(Socket.EVENT_CONNECT) {
                Log.i("SocketManager", "Подключено как $userId")
            }

            socket?.on("clients_update") { args ->
                val arr = args.getOrNull(0) as? JSONArray ?: return@on
                val list = mutableListOf<DutyUser>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    list.add(DutyUser(
                        id = obj.optString("id"),
                        status = obj.optString("status"),
                        isDispatcher = obj.optBoolean("isDispatcher"),
                        onCall = obj.optBoolean("onCall")
                    ))
                }
                service.onClientsUpdate(list)
            }

            socket?.on("incoming_alert") { args ->
                val data = args.getOrNull(0) as? JSONObject ?: return@on
                val from = data.optString("from")
                service.onIncomingAlert(from)
            }

            socket?.on("alert_accepted") { args ->
                val data = args.getOrNull(0) as? JSONObject
                service.onAlertAcceptedByTarget(data?.optString("by"))
            }

            socket?.on("alert_timeout") { args ->
                val data = args.getOrNull(0) as? JSONObject
                when (data?.optString("role")) {
                    "target" -> service.onAlertTimeout()
                    "sender" -> service.onAlertTimeoutForSender(data.optString("targetUserId"))
                }
            }

            socket?.on("error") { args ->
                val data = args.getOrNull(0) as? JSONObject
                service.onSocketError(data?.optString("message") ?: "Неизвестная ошибка")
            }

            socket?.on("log_update") { args ->
                val data = args.getOrNull(0) as? JSONObject ?: return@on
                service.onLogUpdate(parseLogEntry(data))
            }

            // ---------- Звонки ----------
            socket?.on("incoming_call") { args ->
                val data = args.getOrNull(0) as? JSONObject ?: return@on
                service.onIncomingCall(data.optString("from"), data.optString("callId"))
            }

            socket?.on("call_accepted") { args ->
                val data = args.getOrNull(0) as? JSONObject ?: return@on
                service.onCallAcceptedByRemote(data?.optString("by"), data?.optString("callId"))
            }

            socket?.on("call_rejected") { args ->
                val data = args.getOrNull(0) as? JSONObject ?: return@on
                service.onCallRejectedByRemote(data?.optString("by"))
            }

            socket?.on("call_ended") { args ->
                val data = args.getOrNull(0) as? JSONObject ?: return@on
                service.onCallEndedByRemote(data?.optString("by"))
            }

            socket?.on("call_timeout") { args ->
                val data = args.getOrNull(0) as? JSONObject ?: return@on
                service.onCallTimeout(data?.optString("role"), data?.optString("callId"))
            }

            socket?.on("call_signal") { args ->
                val data = args.getOrNull(0) as? JSONObject ?: return@on
                val signalData = data.optJSONObject("data") ?: return@on
                service.onCallSignal(signalData)
            }

            socket?.on(Socket.EVENT_DISCONNECT) {
                Log.w("SocketManager", "Соединение разорвано")
            }

            socket?.connect()
        } catch (e: URISyntaxException) {
            Log.e("SocketManager", "Некорректный адрес сервера", e)
        }
    }

    fun disconnect() {
        manualDisconnect = true
        socket?.disconnect()
        socket?.off()
        socket = null
        stopAlertSound()
    }

    fun sendAlert(targetUserId: String) {
        socket?.emit("send_alert", JSONObject().apply {
            put("targetUserId", targetUserId)
        })
    }

    fun acceptAlert() {
        socket?.emit("accept_alert")
        service.onAlertAccepted()
    }

    // ---------- Звонки ----------

    fun sendCallRequest(targetUserId: String) {
        socket?.emit("call_request", JSONObject().apply {
            put("targetUserId", targetUserId)
        })
    }

    fun acceptCall(callId: String) {
        socket?.emit("call_accept", JSONObject().apply {
            put("callId", callId)
        })
    }

    fun rejectCall(callId: String) {
        socket?.emit("call_reject", JSONObject().apply {
            put("callId", callId)
        })
    }

    fun endCall(callId: String) {
        socket?.emit("call_end", JSONObject().apply {
            put("callId", callId)
        })
    }

    fun sendCallSignal(callId: String, signalData: JSONObject) {
        socket?.emit("call_signal", JSONObject().apply {
            put("callId", callId)
            put("data", signalData)
        })
    }

    fun requestLogs(onResult: (List<LogEntry>) -> Unit) {
        socket?.emit("get_logs", Ack { args ->
            val data = args.getOrNull(0) as? JSONObject
            if (data == null || data.has("error")) {
                onResult(emptyList())
                return@Ack
            }
            val arr = data.optJSONArray("logs") ?: JSONArray()
            val list = mutableListOf<LogEntry>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(parseLogEntry(obj))
            }
            onResult(list)
        })
    }

    private fun parseLogEntry(obj: JSONObject) = LogEntry(
        type = obj.optString("type"),
        from = obj.optString("from").ifEmpty { null },
        to = obj.optString("to").ifEmpty { null },
        by = obj.optString("by").ifEmpty { null },
        timestamp = obj.optLong("timestamp")
    )

    fun startAlertSound() {
        stopAlertSound()

        val audioManager = service.getSystemService(AudioManager::class.java)
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val targetVolume = (maxVolume * 0.5).toInt().coerceAtLeast(1)
        originalAlarmVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        audioManager.setStreamVolume(AudioManager.STREAM_ALARM, targetVolume, 0)
        Log.i("SocketManager", "Громкость будильника: $originalAlarmVolume -> $targetVolume (макс: $maxVolume)")

        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = service.getSystemService(VibratorManager::class.java)
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            service.getSystemService(Vibrator::class.java)
        }
        val vibrationPattern = longArrayOf(0, 500, 300, 500, 300, 500)
        vibrator?.vibrate(VibrationEffect.createWaveform(vibrationPattern, 0))
        Log.i("SocketManager", "Вибрация запущена")

        mediaPlayer = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            try {
                val afd = service.resources.openRawResourceFd(R.raw.alert_sound)
                setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                isLooping = true
                setVolume(1.0f, 1.0f)
                prepare()
                start()
            } catch (e: Exception) {
                Log.e("SocketManager", "Не удалось запустить звук оповещения", e)
            }
        }
    }

    fun stopAlertSound() {
        mediaPlayer?.apply {
            try {
                if (isPlaying) stop()
            } catch (e: IllegalStateException) {
            }
            release()
        }
        mediaPlayer = null

        vibrator?.cancel()
        vibrator = null
        Log.i("SocketManager", "Вибрация остановлена")

        if (originalAlarmVolume >= 0) {
            val audioManager = service.getSystemService(AudioManager::class.java)
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, originalAlarmVolume, 0)
            Log.i("SocketManager", "Громкость будильника восстановлена: $originalAlarmVolume")
            originalAlarmVolume = -1
        }
    }
}
