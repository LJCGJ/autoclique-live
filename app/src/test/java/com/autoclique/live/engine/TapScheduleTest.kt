package com.autoclique.live.engine

import com.autoclique.live.model.ClickPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TapScheduleTest {
    private val first = ClickPoint(id = "first")
    private val second = ClickPoint(id = "second")
    private val points = listOf(first, second)

    @Test
    fun pointAlreadyWaitingRunsBeforeTheOneThatJustTapped() {
        val schedule = TapSchedule()
        assertEquals(points, schedule.due(points, 1000L))
        schedule.defer(first.id, 1000L, 50L)

        // O primeiro gesto durou mais que seu intervalo, mas o segundo já esperava.
        assertEquals(listOf(second, first), schedule.due(points, 1100L))
    }

    @Test
    fun overduePointIsDueOnceAndUsesItsNewInterval() {
        val schedule = TapSchedule()
        schedule.defer(first.id, 1000L, 1000L)
        assertEquals(listOf(first), schedule.due(listOf(first), 5000L))
        schedule.defer(first.id, 5000L, 1000L)

        assertTrue(schedule.due(listOf(first), 5999L).isEmpty())
        assertEquals(listOf(first), schedule.due(listOf(first), 6000L))
    }

    @Test
    fun colorComparisonUsesRgbAndHonorsTolerance() {
        assertTrue(AutoClicker.colorMatches(0x00112233, 0xFF112233.toInt(), 0))
        assertFalse(AutoClicker.colorMatches(0x00112234, 0x00112233, 0))
        assertTrue(AutoClicker.colorMatches(0x00112234, 0x00112233, 1))
        assertFalse(AutoClicker.colorMatches(0, 0xFFFFFF, 99))
        assertTrue(AutoClicker.colorMatches(0, 0xFFFFFF, 100))
    }
}
