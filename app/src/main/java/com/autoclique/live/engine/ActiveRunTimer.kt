package com.autoclique.live.engine

/** Conta somente os trechos ativos usando um relógio que para durante a suspensão. */
internal class ActiveRunTimer(private val uptime: () -> Long) {
    private var activeSince: Long? = null
    private var accumulatedMs = 0L

    fun resume() {
        if (activeSince == null) activeSince = uptime()
    }

    fun pause() {
        val startedAt = activeSince ?: return
        accumulatedMs += uptime() - startedAt
        activeSince = null
    }

    fun elapsedMs(): Long = accumulatedMs + (activeSince?.let { uptime() - it } ?: 0L)
}
