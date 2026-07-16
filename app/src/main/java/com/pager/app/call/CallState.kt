package com.pager.app.call

sealed class CallState {
    object Idle : CallState()
    data class Outgoing(val targetUserId: String, val callId: String) : CallState()
    data class Incoming(val from: String, val callId: String) : CallState()
    object Connecting : CallState()
    data class Active(val startedAt: Long) : CallState()
    data class Ended(val reason: String) : CallState()
}
