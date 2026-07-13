// Group.kt
package com.pager.app

/**
 * Группа дежурных, которую диспетчер создаёт для удобного отображения списка.
 * Это чисто локальная сущность (см. GroupStorage) — сервер о группах не знает,
 * они не влияют ни на кого, кроме UI на телефоне диспетчера.
 */
data class Group(
    val id: String,
    var name: String,
    val memberIds: MutableList<String> = mutableListOf()
)
