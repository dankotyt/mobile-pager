// LogAdapter.kt
package com.pager.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogAdapter : RecyclerView.Adapter<LogAdapter.ViewHolder>() {

    private var items: List<LogEntry> = emptyList()
    private val formatter = SimpleDateFormat("dd.MM HH:mm:ss", Locale.getDefault())

    fun submit(newItems: List<LogEntry>) {
        items = newItems
        notifyDataSetChanged()
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val text: TextView = view.findViewById(R.id.logEntryText)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_log_entry, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val entry = items[position]
        val time = formatter.format(Date(entry.timestamp))
        holder.text.text = when (entry.type) {
            "sent" -> "$time — ${entry.from} оповестил ${entry.to}"
            "accepted" -> "$time — ${entry.by} принял оповещение от ${entry.from}"
            "timeout" -> "$time — ${entry.to} не ответил на оповещение от ${entry.from}"
            else -> "$time — неизвестное событие"
        }
    }

    override fun getItemCount() = items.size
}
