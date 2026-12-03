package com.autoclique.live.engine

import com.autoclique.live.model.ClickPoint
import com.autoclique.live.util.Tempo

/**
 * Intervalo com variação aleatória de até [percent]% para mais ou para menos.
 * [unit] é um sorteio em [0, 1). Com 0% devolve o intervalo sem mexer.
 */
internal fun jitteredInterval(intervalMs: Long, percent: Int, unit: Double): Long {
    if (percent <= 0) return intervalMs
    val spread = percent.coerceAtMost(100) / 100.0
    val factor = 1.0 + (unit * 2.0 - 1.0) * spread
    return Math.round(intervalMs * factor).coerceAtLeast(Tempo.MIN_MS)
}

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
