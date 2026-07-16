package com.pager.app.dispatcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.widget.Button
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.pager.app.R
import com.pager.app.alert.AlertService
import com.pager.app.auth.MainActivity
import com.pager.app.duty.DutyUser
import com.pager.app.log.LogActivity

/**
 * Домашний экран диспетчера: список дежурных (сгруппированный локально, см. GroupStorage),
 * кнопка "Оповестить" на каждого, переход в управление группами и в журнал событий.
 */
class DispatcherActivity : AppCompatActivity() {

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
        setContentView(R.layout.activity_dispatcher)

        recyclerView = findViewById(R.id.dutyRecyclerView)
        recyclerView.layoutManager = LinearLayoutManager(this)
        adapter = GroupedDutyAdapter(
            onAlertClick = { targetId -> alertService?.sendAlert(targetId) },
            onCallClick = { targetId -> alertService?.sendCallRequest(targetId) }
        )
        recyclerView.adapter = adapter

        findViewById<Button>(R.id.manageGroupsButton).setOnClickListener {
            startActivity(Intent(this, GroupManagementActivity::class.java))
        }
        findViewById<Button>(R.id.viewLogButton).setOnClickListener {
            startActivity(Intent(this, LogActivity::class.java))
        }
        findViewById<Button>(R.id.logoutButton).setOnClickListener { logout() }

        bindService(Intent(this, AlertService::class.java), connection, Context.BIND_AUTO_CREATE)

        AlertService.clientsList.observe(this) { list -> refreshList(list) }
        AlertService.alertAcceptedBy.observe(this) { by ->
            if (by != null) Toast.makeText(this, "$by принял оповещение", Toast.LENGTH_SHORT).show()
        }
        AlertService.alertTimeoutTarget.observe(this) { target ->
            if (target != null) Toast.makeText(this, "$target не ответил вовремя", Toast.LENGTH_SHORT).show()
        }
        AlertService.callAcceptedBy.observe(this) { by ->
            if (by != null) Toast.makeText(this, "$by принял звонок", Toast.LENGTH_SHORT).show()
        }
        AlertService.callRejectedBy.observe(this) { by ->
            if (by != null) Toast.makeText(this, "$by отклонил звонок", Toast.LENGTH_SHORT).show()
        }
        AlertService.callTimeoutRole.observe(this) { role ->
            if (role != null) Toast.makeText(this, "Нет ответа на звонок", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshList(AlertService.clientsList.value.orEmpty())
    }

    private fun refreshList(list: List<DutyUser>) {
        val groups = GroupStorage.loadGroups(this)
        adapter.submit(groups, list)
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
