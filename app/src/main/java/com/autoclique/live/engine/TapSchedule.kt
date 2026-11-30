package com.autoclique.live.engine

import com.autoclique.live.model.ClickPoint
import com.autoclique.live.util.Tempo

/** Mantém um vencimento por ponto, sem acumular toques atrasados. */
internal class TapSchedule {
    private val nextDue = mutableMapOf<String, Long>()

    fun due(points: List<ClickPoint>, now: Long): List<ClickPoint> = points
        .filter { (nextDue[it.id] ?: 0L) <= now }
        .sortedBy { nextDue[it.id] ?: 0L }

    fun defer(pointId: String, now: Long, delayMs: Long) {
        nextDue[pointId] = now + delayMs.coerceIn(Tempo.MIN_MS, Long.MAX_VALUE - now)
    }
}
