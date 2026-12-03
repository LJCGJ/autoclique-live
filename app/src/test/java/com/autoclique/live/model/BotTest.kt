package com.autoclique.live.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class BotTest {
    @Test
    fun readsExistingBotsWithoutLimits() {
        val bot = Bot.fromJson(JSONObject().put("id", "existing").put("name", "Original"))
        assertEquals(Bot(id = "existing", name = "Original"), bot)
    }

    @Test
    fun savesAndReadsBothLimits() {
        val bot = Bot(name = "Example", tapLimit = 5, timeLimitSeconds = 30)
        assertEquals(bot, Bot.fromJson(JSONObject(bot.toJson().toString())))
    }

    @Test
    fun savesAndReadsStartDelayAndJitter() {
        val bot = Bot(name = "Example", startDelaySeconds = 5, intervalJitterPercent = 20)
        assertEquals(bot, Bot.fromJson(JSONObject(bot.toJson().toString())))
    }

    @Test
    fun clampsOutOfRangeOptions() {
        val bot = Bot.fromJson(
            JSONObject().put("id", "x").put("name", "X")
                .put("startDelaySeconds", 999999).put("intervalJitterPercent", -4)
        )
        assertEquals(Bot.MAX_START_DELAY_SECONDS, bot.startDelaySeconds)
        assertEquals(0, bot.intervalJitterPercent)
    }
}
