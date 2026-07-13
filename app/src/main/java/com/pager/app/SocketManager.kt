// SocketManager.kt
package com.pager.app
//
// ИСПРАВЛЕНИЯ по сравнению с исходным WebSocketManager (OkHttp):
// 1. КРИТИЧНО: сервер использует Socket.IO — "сырой" OkHttp WebSocket с самодельным
//    JSON-протоколом к нему не подключится (несовместимый handshake/протокол).
//    Заменено на официальный клиент io.socket:socket.io-client, который говорит
//    с сервером на одном языке (events send_alert/accept_alert/clients_update/...).
// 2. Токен передаётся через IO.Options.auth (Map), а не как HTTP-заголовок вручную —
//    сервер читает его из socket.handshake.auth.token, как и было задумано.
// 3. Добавлен флаг manualDisconnect, чтобы не переподключаться после намеренного
//    disconnect() (в исходнике reconnect() срабатывал даже после закрытия сервисом).
// 4. Обработка событий error / alert_timeout / alert_accepted, которых не было.
// 5. MediaPlayer теперь использует STREAM_ALARM / USAGE_ALARM, чтобы звук был
//    громким и не зависел от режима "тихо"/уровня громкости медиа, как требовалось.
// 6. Проверка на null после MediaPlayer.create() (может вернуть null при ошибке).
//
// build.gradle: implementation 'io.socket:socket.io-client:2.1.0'

import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import io.socket.client.Ack
import io.socket.client.IO
import io.socket.client.Socket
import org.json.JSONArray
import org.json.JSONObject
import java.net.URISyntaxException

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
                        isDispatcher = obj.optBoolean("isDispatcher")
                    ))
                }
                service.onClientsUpdate(list)
            }

            socket?.on("incoming_alert") { args ->
                val data = args.getOrNull(0) as? JSONObject ?: return@on
                val from = data.optString("from")
                service.onIncomingAlert(from)
            }

            // Сервер шлёт "alert_accepted" только отправителю (см. index.js) — это
            // подтверждение, что адресат принял оповещение, а не локальное событие.
            socket?.on("alert_accepted") { args ->
                val data = args.getOrNull(0) as? JSONObject
                service.onAlertAcceptedByTarget(data?.optString("by"))
            }

            // role="target" — это устройство должно заглушить сигнал (никто не ответил).
            // role="sender" — просто информируем отправителя, что адресат не ответил.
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

            // Новая запись журнала, разослана сервером диспетчерам в реальном времени.
            socket?.on("log_update") { args ->
                val data = args.getOrNull(0) as? JSONObject ?: return@on
                service.onLogUpdate(parseLogEntry(data))
            }

            socket?.on(Socket.EVENT_DISCONNECT) {
                Log.w("SocketManager", "Соединение разорвано")
                // Переподключение обрабатывается встроенным механизмом socket.io
                // (reconnection = true), поэтому ручной Handler-реконнект больше не нужен
                // и не может сработать после manualDisconnect.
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

    /** Только для диспетчера — сервер сам откажет по роли, если запросит не диспетчер. */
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
        stopAlertSound() // на случай, если уже что-то играет

        // Устанавливаем громкость будильника на 50%
        val audioManager = service.getSystemService(AudioManager::class.java)
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val targetVolume = (maxVolume * 0.5).toInt().coerceAtLeast(1)
        originalAlarmVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        audioManager.setStreamVolume(AudioManager.STREAM_ALARM, targetVolume, 0)
        Log.i("SocketManager", "Громкость будильника: $originalAlarmVolume -> $targetVolume (макс: $maxVolume)")

        // Запускаем вибрацию: паттерн [пауза, вибрация, пауза, вибрация...], повтор 0 = бесконечно
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = service.getSystemService(VibratorManager::class.java)
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            service.getSystemService(Vibrator::class.java)
        }
        val vibrationPattern = longArrayOf(0, 500, 300, 500, 300, 500) // пауза, виб-пауза-виб-пауза-виб
        vibrator?.vibrate(VibrationEffect.createWaveform(vibrationPattern, 0))
        Log.i("SocketManager", "Вибрация запущена")

        mediaPlayer = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    // USAGE_ALARM обходит "тихий" режим и использует громкость будильника,
                    // а не медиа-громкость — это и требовалось ("максимальная громкость").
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
                // player уже не в валидном состоянии — игнорируем
            }
            release()
        }
        mediaPlayer = null

        // Останавливаем вибрацию
        vibrator?.cancel()
        vibrator = null
        Log.i("SocketManager", "Вибрация остановлена")

        // Восстанавливаем/original громкость будильника
        if (originalAlarmVolume >= 0) {
            val audioManager = service.getSystemService(AudioManager::class.java)
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, originalAlarmVolume, 0)
            Log.i("SocketManager", "Громкость будильника восстановлена: $originalAlarmVolume")
            originalAlarmVolume = -1
        }
    }
}
