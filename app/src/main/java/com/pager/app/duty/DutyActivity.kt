package com.pager.app.duty

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.pager.app.R
import com.pager.app.alert.AlertService
import com.pager.app.auth.MainActivity
import com.pager.app.dispatcher.GroupedDutyAdapter

/**
 * Домашний экран дежурного. Сам приём оповещений не привязан к этому экрану —
 * им занимается AlertService (работает в фоне) и AlertActivity (открывается поверх
 * всего, включая заблокированный экран, когда приходит оповещение), так что дежурному
 * не обязательно держать это окно открытым.
 */
class DutyActivity : AppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: GroupedDutyAdapter
    private var alertService: AlertService? = null
    private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            alertService = (binder as AlertService.LocalBinder).getService()
            bound = true
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            alertService = null
            bound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_duty)

        val userId = getSharedPreferences("auth", MODE_PRIVATE).getString("user_id", "—")
        findViewById<TextView>(R.id.dutyStatusText).text =
            "Вы вошли как дежурный: $userId\nОжидание оповещений в фоне."

        recyclerView = findViewById(R.id.dispatcherRecyclerView)
        recyclerView.layoutManager = LinearLayoutManager(this)
        adapter = GroupedDutyAdapter(
            onAlertClick = { },
            onCallClick = { targetId -> alertService?.sendCallRequest(targetId) }
        )
        recyclerView.adapter = adapter

        findViewById<Button>(R.id.logoutButton).setOnClickListener { logout() }

        bindService(Intent(this, AlertService::class.java), connection, Context.BIND_AUTO_CREATE)
        AlertService.start(this)

        AlertService.clientsList.observe(this) { list -> refreshDispatchers(list) }
    }

    private fun refreshDispatchers(list: List<DutyUser>) {
        val dispatchers = list.filter { it.isDispatcher }
        val emptyGroup = com.pager.app.dispatcher.Group(
            id = "dispatchers",
            name = "Диспетчеры",
            memberIds = dispatchers.map { it.id }.toMutableList()
        )
        adapter.submit(listOf(emptyGroup), dispatchers)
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

    override fun onDestroy() {
        if (bound) {
            unbindService(connection)
            bound = false
        }
        super.onDestroy()
    }
}
