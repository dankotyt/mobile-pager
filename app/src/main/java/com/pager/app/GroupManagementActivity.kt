// GroupManagementActivity.kt
package com.pager.app

import android.app.AlertDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.UUID

/**
 * Экран управления группами диспетчера. Группы хранятся только локально на этом телефоне
 * (см. GroupStorage) — сервер о них не знает, это чисто способ организовать отображение.
 */
class GroupManagementActivity : AppCompatActivity() {

    private lateinit var groups: MutableList<Group>
    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: GroupManageAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_group_management)

        groups = GroupStorage.loadGroups(this)

        recyclerView = findViewById(R.id.groupsRecyclerView)
        recyclerView.layoutManager = LinearLayoutManager(this)
        adapter = GroupManageAdapter(
            groups = groups,
            onRename = { group -> showRenameDialog(group) },
            onDelete = { group -> deleteGroup(group) },
            onEditMembers = { group -> showMembersDialog(group) }
        )
        recyclerView.adapter = adapter

        findViewById<Button>(R.id.addGroupButton).setOnClickListener { showAddGroupDialog() }
    }

    private fun persistAndRefresh() {
        GroupStorage.saveGroups(this, groups)
        adapter.notifyDataSetChanged()
    }

    private fun showAddGroupDialog() {
        val input = EditText(this).apply { hint = "Название группы" }
        AlertDialog.Builder(this)
            .setTitle("Новая группа")
            .setView(input)
            .setPositiveButton("Создать") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    groups.add(Group(id = UUID.randomUUID().toString(), name = name))
                    persistAndRefresh()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showRenameDialog(group: Group) {
        val input = EditText(this).apply { setText(group.name) }
        AlertDialog.Builder(this)
            .setTitle("Переименовать группу")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    group.name = name
                    persistAndRefresh()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun deleteGroup(group: Group) {
        AlertDialog.Builder(this)
            .setTitle("Удалить группу «${group.name}»?")
            .setMessage("Дежурные не удаляются, только группа. Они попадут в «Без группы».")
            .setPositiveButton("Удалить") { _, _ ->
                groups.remove(group)
                persistAndRefresh()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    /** Диалог выбора участников группы — чекбоксы по текущему списку дежурных с сервера. */
    private fun showMembersDialog(group: Group) {
        val allDuty = AlertService.clientsList.value.orEmpty().filter { !it.isDispatcher }
        if (allDuty.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Список дежурных пуст")
                .setMessage("Список подтягивается с сервера в реальном времени — убедитесь, что хотя бы один дежурный сейчас в сети.")
                .setPositiveButton("ОК", null)
                .show()
            return
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 16, 32, 16)
        }
        val checkBoxes = allDuty.map { user ->
            CheckBox(this).apply {
                text = user.id
                isChecked = group.memberIds.contains(user.id)
            }.also { container.addView(it) }
        }

        AlertDialog.Builder(this)
            .setTitle("Участники группы «${group.name}»")
            .setView(container)
            .setPositiveButton("Сохранить") { _, _ ->
                group.memberIds.clear()
                checkBoxes.forEachIndexed { index, cb ->
                    if (cb.isChecked) group.memberIds.add(allDuty[index].id)
                }
                persistAndRefresh()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }
}

private class GroupManageAdapter(
    private val groups: List<Group>,
    private val onRename: (Group) -> Unit,
    private val onDelete: (Group) -> Unit,
    private val onEditMembers: (Group) -> Unit
) : RecyclerView.Adapter<GroupManageAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(R.id.groupName)
        val memberCount: TextView = view.findViewById(R.id.groupMemberCount)
        val renameButton: Button = view.findViewById(R.id.renameGroupButton)
        val membersButton: Button = view.findViewById(R.id.editMembersButton)
        val deleteButton: Button = view.findViewById(R.id.deleteGroupButton)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_group_manage, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val group = groups[position]
        holder.name.text = group.name
        holder.memberCount.text = "${group.memberIds.size} участник(ов)"
        holder.renameButton.setOnClickListener { onRename(group) }
        holder.membersButton.setOnClickListener { onEditMembers(group) }
        holder.deleteButton.setOnClickListener { onDelete(group) }
    }

    override fun getItemCount() = groups.size
}
