// DutyUser.kt
package com.pager.app

data class DutyUser(
    val id: String,
    val status: String, // "online" | "offline" | "alerting"
    val isDispatcher: Boolean = false
)
