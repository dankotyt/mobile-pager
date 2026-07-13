// AlertService.kt
package com.pager.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.MutableLiveData

// ИСПРАВЛЕНИЯ / ДОПОЛНЕНИЯ по сравнению с предыдущей версией:
// 1. При отсутствии токена/userId сервис останавливает себя (stopSelf), а не остаётся
//    "живым", но нефункциональным foreground-сервисом.
// 2. WakeLock держится на всё время активного оповещения, а не 60 секунд.
// 3. Добавлен LocalBinder + LiveData (clientsList, alertAcceptedBy, alertTimeoutTarget) —
//    это то, через что MainActivity/AlertActivity общаются с уже работающим сервисом
//    (отправка оповещения, список дежурных, приём оповещения).
// 4. Разделены два разных события с одинаковым по смыслу, но разным названием в протоколе:
//    - onAlertTimeout() — вызывается на устройстве ПОЛУЧАТЕЛЯ (кому звонили), сервер
//      сообщил, что таймаут истёк — нужно заглушить сигнал.
//    - onAlertTimeoutForSender() — вызывается на устройстве ОТПРАВИТЕЛЯ, просто
//      информирует, что адресат не ответил (без звука/wakelock, их тут и не было).
//    Аналогично для onAlertAccepted() (локальное нажатие "Принять" на этом устройстве)
//    и onAlertAcceptedByTarget() (отправителю сообщили, что где-то приняли).

class AlertService : Service() {

    private var socketManager: SocketManager? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val binder = LocalBinder()

    private val NOTIF_ID = 1001
    private val CHANNEL_ID = "alert_channel"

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
        socketManager?.disconnect()
        if (wakeLock?.isHeld == true) wakeLock?.release()
        super.onDestroy()
    }

    // ---------- Вызывается из MainActivity/AlertActivity через биндинг ----------

    fun sendAlert(targetUserId: String) {
        socketManager?.sendAlert(targetUserId)
    }

    fun acceptCurrentAlert() {
        socketManager?.acceptAlert()
    }

    // ---------- Вызывается из SocketManager при событиях от сервера ----------

    fun onClientsUpdate(list: List<DutyUser>) {
        clientsList.postValue(list)
    }

    fun onIncomingAlert(from: String) {
        if (wakeLock?.isHeld != true) {
            wakeLock?.acquire(10 * 60 * 1000L) // предохранитель на 10 минут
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
            // Полноэкранный intent — корректный способ показать экран поверх блокировки
            // для звонко-подобных оповещений (в отличие от прямого startActivity из сервиса,
            // который на современных Android ограничен и может не сработать).
            .setFullScreenIntent(pendingAccept, true)
            .build()
        NotificationManagerCompat.from(this).notify(NOTIF_ID, notification)
        socketManager?.startAlertSound()
    }

    /** Локальное нажатие "Принять" на этом устройстве (мы — адресат). */
    fun onAlertAccepted() {
        socketManager?.stopAlertSound()
        if (wakeLock?.isHeld == true) wakeLock?.release()
        NotificationManagerCompat.from(this).notify(NOTIF_ID, buildNotification("Готов к работе").build())
    }

    /** Мы — отправитель, и сервер сообщил, что адресат принял оповещение. */
    fun onAlertAcceptedByTarget(by: String?) {
        alertAcceptedBy.postValue(by)
    }

    /** Мы — адресат, сервер сообщил, что время на реакцию истекло: глушим сигнал. */
    fun onAlertTimeout() {
        socketManager?.stopAlertSound()
        if (wakeLock?.isHeld == true) wakeLock?.release()
        NotificationManagerCompat.from(this).notify(NOTIF_ID, buildNotification("Оповещение истекло").build())
    }

    /** Мы — отправитель, сервер сообщил, что адресат не ответил вовремя. */
    fun onAlertTimeoutForSender(targetUserId: String?) {
        alertTimeoutTarget.postValue(targetUserId)
    }

    fun onSocketError(message: String) {
        Log.w("AlertService", "Ошибка от сервера: $message")
    }

    /** Новая запись журнала пришла в реальном времени (только для диспетчеров, см. сервер). */
    fun onLogUpdate(entry: LogEntry) {
        val current = logEntries.value.orEmpty()
        logEntries.postValue(current + entry)
    }

    /** Вызывается при открытии LogActivity — подтягивает снимок последних записей с сервера. */
    fun loadInitialLogs() {
        socketManager?.requestLogs { list -> logEntries.postValue(list) }
    }

    private fun buildNotification(text: String) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setContentTitle("Дежурный пейджер")
        .setContentText(text)
        .setSmallIcon(R.drawable.ic_notification)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_ALARM)

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Оповещения", NotificationManager.IMPORTANCE_HIGH)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    companion object {
        fun start(context: Context) = context.startForegroundService(Intent(context, AlertService::class.java))
        fun stop(context: Context) = context.stopService(Intent(context, AlertService::class.java))

        // Общее состояние для UI, наблюдается из MainActivity/AlertActivity.
        val clientsList = MutableLiveData<List<DutyUser>>(emptyList())
        val alertAcceptedBy = MutableLiveData<String?>(null)
        val alertTimeoutTarget = MutableLiveData<String?>(null)
        val logEntries = MutableLiveData<List<LogEntry>>(emptyList())
    }
}
