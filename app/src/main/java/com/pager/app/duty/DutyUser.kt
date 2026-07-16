package com.pager.app.duty

data class DutyUser(
    val id: String,
    val status: String, // "online" | "offline" | "alerting"
    val isDispatcher: Boolean = false,
    val onCall: Boolean = false
)
