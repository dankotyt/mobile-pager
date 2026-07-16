package com.pager.app.dispatcher

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.pager.app.R
import com.pager.app.duty.DutyUser

private const val TYPE_HEADER = 0
private const val TYPE_USER = 1

private sealed class Row {
    data class Header(val title: String) : Row()
    data class UserRow(val user: DutyUser) : Row()
}

/**
 * Показывает дежурных, сгруппированных по группам диспетчера (см. GroupStorage).
 * Дежурные, не входящие ни в одну группу, попадают в псевдогруппу "Без группы".
 * Другие диспетчеры (isDispatcher == true) в список не попадают вовсе.
 */
class GroupedDutyAdapter(
    private val onAlertClick: (targetUserId: String) -> Unit,
    private val onCallClick: (targetUserId: String) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var rows: List<Row> = emptyList()

    fun submit(groups: List<Group>, allUsers: List<DutyUser>) {
        val duty = allUsers.filter { !it.isDispatcher }
        val byId = duty.associateBy { it.id }
        val assigned = mutableSetOf<String>()
        val newRows = mutableListOf<Row>()

        groups.forEach { group ->
            val members = group.memberIds.mapNotNull { byId[it] }
            if (members.isNotEmpty()) {
                newRows.add(Row.Header(group.name))
                members.forEach {
                    newRows.add(Row.UserRow(it))
                    assigned.add(it.id)
                }
            }
        }

        val unassigned = duty.filter { it.id !in assigned }
        if (unassigned.isNotEmpty()) {
            newRows.add(Row.Header("Без группы"))
            unassigned.forEach { newRows.add(Row.UserRow(it)) }
        }

        rows = newRows
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int) = when (rows[position]) {
        is Row.Header -> TYPE_HEADER
        is Row.UserRow -> TYPE_USER
    }

    class HeaderHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.groupHeaderText)
    }

    class UserHolder(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(R.id.userName)
        val status: TextView = view.findViewById(R.id.userStatus)
        val alertButton: Button = view.findViewById(R.id.alertButton)
        val callButton: Button = view.findViewById(R.id.callButton)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderHolder(inflater.inflate(R.layout.item_group_header, parent, false))
        } else {
            UserHolder(inflater.inflate(R.layout.item_duty_user, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Row.Header -> (holder as HeaderHolder).title.text = row.title
            is Row.UserRow -> {
                val h = holder as UserHolder
                h.name.text = row.user.id
                h.status.text = when {
                    row.user.onCall -> "В звонке"
                    row.user.status == "online" -> "На месте"
                    row.user.status == "alerting" -> "Вызывается"
                    else -> "Не на месте"
                }
                val canInteract = row.user.status == "online" && !row.user.onCall
                h.alertButton.isEnabled = canInteract
                h.alertButton.setOnClickListener { onAlertClick(row.user.id) }
                h.callButton.isEnabled = canInteract
                h.callButton.setOnClickListener { onCallClick(row.user.id) }
            }
        }
    }

    override fun getItemCount() = rows.size
}
