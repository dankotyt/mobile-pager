// LogEntry.kt
package com.pager.app

/**
 * Запись журнала: кто/кого/когда оповестил, кто/когда принял, либо что оповещение
 * истекло по таймауту. Формат совпадает с тем, что пишет сервер (см. index.js appendLog).
 */
data class LogEntry(
    val type: String, // "sent" | "accepted" | "timeout"
    val from: String? = null,
    val to: String? = null,
    val by: String? = null,
    val timestamp: Long
)
