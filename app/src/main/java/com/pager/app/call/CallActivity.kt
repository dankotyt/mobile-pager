package com.pager.app.call

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.pager.app.R
import com.pager.app.alert.AlertService

class CallActivity : AppCompatActivity() {

    private var alertService: AlertService? = null
    private var bound = false
    private var isSpeakerOn = false

    private lateinit var fromText: TextView
    private lateinit var userNameText: TextView
    private lateinit var statusText: TextView
    private lateinit var acceptButton: Button
    private lateinit var rejectButton: Button
    private lateinit var endCallButton: Button
    private lateinit var speakerButton: Button

    private var callId: String? = null
    private var mode: String = "incoming" // "incoming" or "outgoing"

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            alertService = (binder as AlertService.LocalBinder).getService()
            bound = true
            if (mode == "incoming") {
                acceptButton.isEnabled = true
                acceptButton.visibility = Button.VISIBLE
                rejectButton.visibility = Button.VISIBLE
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            alertService = null
            bound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_call)
        showOverLockScreen()

        fromText = findViewById(R.id.callFromText)
        userNameText = findViewById(R.id.callUserName)
        statusText = findViewById(R.id.callStatusText)
        acceptButton = findViewById(R.id.acceptCallButton)
        rejectButton = findViewById(R.id.rejectCallButton)
        endCallButton = findViewById(R.id.endCallButton)
        speakerButton = findViewById(R.id.speakerButton)

        val from = intent.getStringExtra("from") ?: "неизвестно"
        callId = intent.getStringExtra("callId")
        mode = intent.getStringExtra("mode") ?: "incoming"

        fromText.text = if (mode == "incoming") "Входящий звонок" else "Исходящий звонок"
        userNameText.text = from

        acceptButton.setOnClickListener {
            callId?.let { id -> alertService?.acceptCall(id) }
        }

        rejectButton.setOnClickListener {
            callId?.let { id -> alertService?.rejectCall(id) }
            finish()
        }

        endCallButton.setOnClickListener {
            alertService?.endCurrentCall()
            finish()
        }

        speakerButton.setOnClickListener {
            isSpeakerOn = !isSpeakerOn
            alertService?.toggleSpeaker(isSpeakerOn)
            speakerButton.backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (isSpeakerOn) 0xFF2196F3.toInt() else 0xFF555555.toInt()
            )
        }

        bindService(Intent(this, AlertService::class.java), connection, Context.BIND_AUTO_CREATE)

        observeCallState()
    }

    private fun observeCallState() {
        AlertService.callState.observe(this) { state ->
            when (state) {
                is CallState.Idle -> finish()
                is CallState.Connecting -> {
                    statusText.text = "Соединение..."
                    if (mode == "outgoing") {
                        acceptButton.visibility = Button.GONE
                        rejectButton.visibility = Button.GONE
                        endCallButton.visibility = Button.VISIBLE
                    }
                }
                is CallState.Active -> {
                    val elapsed = (System.currentTimeMillis() - state.startedAt) / 1000
                    statusText.text = formatDuration(elapsed)
                    acceptButton.visibility = Button.GONE
                    rejectButton.visibility = Button.GONE
                    endCallButton.visibility = Button.VISIBLE
                    speakerButton.visibility = Button.VISIBLE
                }
                is CallState.Ended -> {
                    statusText.text = when (state.reason) {
                        "rejected" -> "Звонок отклонён"
                        "ended" -> "Звонок завершён"
                        "timeout" -> "Нет ответа"
                        else -> "Звонок завершён"
                    }
                    endCallButton.postDelayed({ finish() }, 1500)
                }
                else -> {}
            }
        }

        AlertService.callEndedBy.observe(this) { by ->
            if (by != null) {
                statusText.text = "Звонок завершён"
                endCallButton.postDelayed({ finish() }, 1500)
            }
        }

        AlertService.callRejectedBy.observe(this) { by ->
            if (by != null) {
                statusText.text = "Звонок отклонён"
                endCallButton.postDelayed({ finish() }, 1500)
            }
        }

        AlertService.callTimeoutRole.observe(this) { role ->
            statusText.text = "Нет ответа"
            endCallButton.postDelayed({ finish() }, 1500)
        }
    }

    private fun formatDuration(seconds: Long): String {
        val mins = seconds / 60
        val secs = seconds % 60
        return "%02d:%02d".format(mins, secs)
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onDestroy() {
        if (bound) {
            unbindService(connection)
            bound = false
        }
        super.onDestroy()
    }
}
