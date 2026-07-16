package com.pager.app.log

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.pager.app.R
import com.pager.app.alert.AlertService

/**
 * Журнал: кто/кого/когда оповестил, кто/когда принял, что истекло по таймауту.
 * Хранится на сервере (см. index.js appendLog) и доступен только диспетчерам —
 * сервер сам откажет в get_logs, если роли нет, так что здесь дополнительных
 * проверок не требуется.
 */
class LogActivity : AppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: LogAdapter

    private var alertService: AlertService? = null
    private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            alertService = (binder as AlertService.LocalBinder).getService()
            bound = true
            alertService?.loadInitialLogs()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            alertService = null
            bound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_log)

        recyclerView = findViewById(R.id.logRecyclerView)
        recyclerView.layoutManager = LinearLayoutManager(this)
        adapter = LogAdapter()
        recyclerView.adapter = adapter

        bindService(Intent(this, AlertService::class.java), connection, Context.BIND_AUTO_CREATE)

        AlertService.logEntries.observe(this) { entries ->
            adapter.submit(entries.sortedByDescending { it.timestamp })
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
