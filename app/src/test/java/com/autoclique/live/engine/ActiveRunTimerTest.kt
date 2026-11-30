package com.autoclique.live.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class ActiveRunTimerTest {
    @Test
    fun preservesTheRemainingTimeAcrossAPause() {
        var uptime = 100L
        val timer = ActiveRunTimer { uptime }
        timer.resume()

        uptime = 9_100L
        timer.pause()
        uptime = 39_100L
        assertEquals(9_000L, timer.elapsedMs())

        timer.resume()
        uptime = 40_100L
        assertEquals(10_000L, timer.elapsedMs())
    }

    @Test
    fun repeatedPauseAndResumeSignalsDoNotChangeTheTime() {
        var uptime = 0L
        val timer = ActiveRunTimer { uptime }
        timer.pause()
        uptime = 100L
        assertEquals(0L, timer.elapsedMs())

        timer.resume()
        uptime = 300L
        timer.resume()
        uptime = 600L
        timer.pause()
        uptime = 900L
        timer.pause()
        assertEquals(500L, timer.elapsedMs())
    }
}
