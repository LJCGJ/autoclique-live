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
}
