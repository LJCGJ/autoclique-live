package com.autoclique.live.data

import com.autoclique.live.model.Bot
import com.autoclique.live.model.ClickPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private val bot = Bot(id = "b1", name = "Live", tapLimit = 10, startDelaySeconds = 3, intervalJitterPercent = 15)
    private val point = ClickPoint(
        id = "p1", botId = "b1", name = "Moeda", x = 100, y = 200, intervalMs = 125L,
        useColor = true, targetColor = 0x112233, tolerance = 20, screenW = 1080, screenH = 2340
    )

    @Test
    fun roundTripKeepsSettingsAndGivesNewIds() {
        val content = Backup.decode(Backup.encode(listOf(bot), listOf(point)))

        val importedBot = content.bots.single()
        val importedPoint = content.points.single()
        assertNotEquals(bot.id, importedBot.id)
        assertNotEquals(point.id, importedPoint.id)
        assertEquals(bot.copy(id = importedBot.id), importedBot)
        assertEquals(point.copy(id = importedPoint.id, botId = importedBot.id), importedPoint)
    }

    @Test
    fun exportLeavesOutPointsOfOtherBots() {
        val stray = point.copy(id = "p2", botId = "other")
        val content = Backup.decode(Backup.encode(listOf(bot), listOf(point, stray)))
        assertEquals(1, content.points.size)
    }

    @Test
    fun rejectsFilesThatAreNotABackup() {
        for (text in listOf("", "hello", "[]", "{}", """{"format":"other","version":1,"bots":[{}]}""",
            """{"format":"autoclique-live-backup","version":99,"bots":[{}]}""",
            """{"format":"autoclique-live-backup","version":1,"bots":[]}""")) {
            assertThrows(text, Backup.InvalidBackup::class.java) { Backup.decode(text) }
        }
    }

    @Test
    fun rejectsAmbiguousBotsAndMalformedPointEntries() {
        val files = listOf(
            """{"bots":[{"id":"b1"},{"id":"b1"}],"points":[]}""",
            """{"bots":[{"id":"b1"}],"points":{}}""",
            """{"bots":[{"id":"b1"}],"points":[null]}""",
            """{"bots":[{"id":"b1"}],"points":[{"botId":"b1","y":200}]}""",
            """{"bots":[{"id":"b1"}],"points":[{"botId":"b1","x":"unknown","y":200}]}"""
        )
        for (content in files) {
            val text = """{"format":"${Backup.FORMAT}","version":${Backup.VERSION},${content.drop(1)}"""
            assertThrows(Backup.InvalidBackup::class.java) { Backup.decode(text) }
        }
    }

    @Test
    fun refusesToExportFilesThatExceedTheImportLimits() {
        val bots = List(Backup.MAX_BOTS + 1) { Bot(id = "bot-$it") }
        val points = List(Backup.MAX_POINTS + 1) { point.copy(id = "point-$it") }
        val longName = "a".repeat(Backup.MAX_CHARS)

        assertThrows(Backup.BackupTooLarge::class.java) { Backup.encode(bots, emptyList()) }
        assertThrows(Backup.BackupTooLarge::class.java) { Backup.encode(listOf(bot), points) }
        assertThrows(Backup.BackupTooLarge::class.java) {
            Backup.encode(listOf(bot.copy(name = longName)), emptyList())
        }
    }

    @Test
    fun clampsUnsafeValuesFromEditedFiles() {
        val text = """{"format":"autoclique-live-backup","version":1,
            "bots":[{"id":"b","name":"   "}],
            "points":[{"id":"p","botId":"b","name":"","x":-5,"y":10,"intervalMs":1,
                       "tapDurationMs":999999,"pollMs":0,"tolerance":500},
                      {"id":"q","botId":"missing"}]}"""
        val content = Backup.decode(text)

        assertEquals("Bot", content.bots.single().name)
        val p = content.points.single()
        assertEquals("Point", p.name)
        assertEquals(0, p.x)
        assertEquals(50L, p.intervalMs)
        assertEquals(5000L, p.tapDurationMs)
        assertEquals(50L, p.pollMs)
        assertEquals(100, p.tolerance)
        assertTrue(p.botId == content.bots.single().id)
    }
}
