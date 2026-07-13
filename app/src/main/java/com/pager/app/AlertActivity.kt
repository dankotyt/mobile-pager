// AlertActivity.kt
package com.pager.app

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

/**
 * Открывается по нажатию на уведомление / full-screen intent, когда кто-то
 * оповещает текущего пользователя. Показывается поверх заблокированного экрана.
 */
class AlertActivity : AppCompatActivity() {

    private var alertService: AlertService? = null
    private var bound = false
    private lateinit var acceptButton: Button

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            alertService = (binder as AlertService.LocalBinder).getService()
            bound = true
            acceptButton.isEnabled = true // сервис уже работает, биндинг обычно мгновенный
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            alertService = null
            bound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_alert)
        showOverLockScreen()

        val from = intent.getStringExtra("from") ?: "неизвестно"
        findViewById<TextView>(R.id.alertFromText).text = "Вас оповещает: $from"

        acceptButton = findViewById(R.id.acceptButton)
        acceptButton.isEnabled = false // включится, когда привяжемся к сервису
        acceptButton.setOnClickListener {
            alertService?.acceptCurrentAlert()
            finish()
        }

        bindService(Intent(this, AlertService::class.java), connection, Context.BIND_AUTO_CREATE)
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
    }

    override fun onDestroy() {
        if (bound) {
            unbindService(connection)
            bound = false
        }
        super.onDestroy()
    }
}
