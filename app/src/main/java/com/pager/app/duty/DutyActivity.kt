package com.pager.app.duty

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.pager.app.R
import com.pager.app.alert.AlertService
import com.pager.app.auth.MainActivity

/**
 * Домашний экран дежурного. Сам приём оповещений не привязан к этому экрану —
 * им занимается AlertService (работает в фоне) и AlertActivity (открывается поверх
 * всего, включая заблокированный экран, когда приходит оповещение), так что дежурному
 * не обязательно держать это окно открытым.
 */
class DutyActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_duty)

        val userId = getSharedPreferences("auth", MODE_PRIVATE).getString("user_id", "—")
        findViewById<TextView>(R.id.dutyStatusText).text =
            "Вы вошли как дежурный: $userId\nОжидание оповещений в фоне."

        findViewById<Button>(R.id.logoutButton).setOnClickListener { logout() }

        AlertService.start(this)
    }

    private fun logout() {
        AlertService.stop(this)
        getSharedPreferences("auth", MODE_PRIVATE).edit().clear().apply()
        startActivity(Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("logged_out", true)
        })
        finish()
    }
}
