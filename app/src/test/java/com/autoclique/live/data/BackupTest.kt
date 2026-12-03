package com.autoclique.live.data

import com.autoclique.live.model.Bot
import com.autoclique.live.model.ClickPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private val bot = Bot(id = "b1", name = "Live", tapLimit = 10, startDelaySeconds = 3, intervalJitterPercent = 15)
    private val point = ClickPoint(
        id = "p1", botId = "b1", name = "Moeda", x = 100, y = 200, intervalMs = 125L,
        useColor = true, targetColor = 0xFF112233.toInt(), tolerance = 20, screenW = 1080, screenH = 2340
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
            "points":[{"id":"p","botId":"b","name":"","x":5,"y":10,"intervalMs":1,
                       "tapDurationMs":999999,"pollMs":0,"tolerance":500},
                      {"id":"q","botId":"missing"}]}"""
        val content = Backup.decode(text)

        assertEquals("Bot", content.bots.single().name)
        val p = content.points.single()
        assertEquals("Point", p.name)
        assertEquals(5, p.x)
        assertEquals(50L, p.intervalMs)
        assertEquals(5000L, p.tapDurationMs)
        assertEquals(50L, p.pollMs)
        assertEquals(100, p.tolerance)
        assertTrue(p.botId == content.bots.single().id)
    }

    private fun backupWithPoint(pointFields: String, version: String = "1") =
        """{"format":"${Backup.FORMAT}","version":$version,
            "bots":[{"id":"b"}],"points":[{"botId":"b",$pointFields}]}"""

    @Test
    fun versionMustBeAWholeNumber() {
        for (version in listOf("1.9", "\"1\"", "0", "2", "1e30")) {
            assertThrows(version, Backup.InvalidBackup::class.java) {
                Backup.decode(backupWithPoint(""""x":1,"y":2""", version))
            }
        }
        assertEquals(1, Backup.decode(backupWithPoint(""""x":1,"y":2""", "1.0")).points.size)
    }

    @Test
    fun rejectsCoordinatesThatWouldWrapOrTruncate() {
        // 4294967396 viraria 100 num Int; 12.5 viraria 12.
        // -5 viraria 0 e criaria um toque na borda, onde ninguém marcou.
        for (x in listOf("4294967396", "12.5", "1e30", "true", "100001", "-5", "-1")) {
            assertThrows(x, Backup.InvalidBackup::class.java) {
                Backup.decode(backupWithPoint(""""x":$x,"y":2"""))
            }
        }
        val p = Backup.decode(backupWithPoint(""""x":100000,"y":0""")).points.single()
        assertEquals(Backup.MAX_COORD, p.x)
    }

    @Test
    fun capsIntervalsThatWouldNeverComeDue() {
        val p = Backup.decode(
            backupWithPoint(""""x":1,"y":2,"intervalMs":9223372036854775807,"pollMs":1e30""")
        ).points.single()
        assertEquals(Backup.MAX_INTERVAL_MS, p.intervalMs)
        assertEquals(Backup.MAX_INTERVAL_MS, p.pollMs)
    }

    @Test
    fun rejectsTimesThatAreNotWholeNumbers() {
        for (field in listOf(""""intervalMs":"fast"""", """"pollMs":0.5""", """"tapDurationMs":[]""")) {
            assertThrows(field, Backup.InvalidBackup::class.java) {
                Backup.decode(backupWithPoint(""""x":1,"y":2,$field"""))
            }
        }
    }

    @Test
    fun colorTriggerWithoutAColorStaysOnButHasNoColor() {
        // Desligar o gatilho faria o ponto tocar sem conferir nada.
        for (fields in listOf(""""useColor":true""", """"useColor":true,"targetColor":0""",
            """"useColor":true,"targetColor":null""")) {
            val p = Backup.decode(backupWithPoint(""""x":1,"y":2,$fields""")).points.single()
            assertTrue(fields, p.useColor)
            assertFalse(fields, p.hasColor)
        }
    }

    @Test
    fun acceptsColorsWrittenByHandAndRejectsOutOfRange() {
        // Sem alfa, sem sinal e com sinal (como o app exporta) dão a mesma cor.
        for (color in listOf("1122867", "4279312947", "-15654349")) {
            val p = Backup.decode(
                backupWithPoint(""""x":1,"y":2,"useColor":true,"targetColor":$color""")
            ).points.single()
            assertEquals(color, 0xFF112233.toInt(), p.targetColor)
            assertTrue(color, p.hasColor)
        }
        // 4294967296 viraria 0 com optInt, apagando a cor em silêncio.
        for (color in listOf("4294967296", "-2147483649", "1.5", "\"red\"")) {
            assertThrows(color, Backup.InvalidBackup::class.java) {
                Backup.decode(backupWithPoint(""""x":1,"y":2,"targetColor":$color"""))
            }
        }
    }

    @Test
    fun screenSizeIsBothOrNeither() {
        val known = Backup.decode(backupWithPoint(""""x":1,"y":2,"screenW":1080,"screenH":2340""")).points.single()
        assertEquals(1080, known.screenW)
        assertEquals(2340, known.screenH)
        for (size in listOf(""""screenW":1080""", """"screenH":2340""", """"screenW":0,"screenH":2340""",
            """"screenW":-1,"screenH":2340""")) {
            assertThrows(size, Backup.InvalidBackup::class.java) {
                Backup.decode(backupWithPoint(""""x":1,"y":2,$size"""))
            }
        }
    }

    @Test
    fun botLimitsAreReadStrictly() {
        fun bot(fields: String) = Backup.decode(
            """{"format":"${Backup.FORMAT}","version":1,"bots":[{"id":"b",$fields}]}"""
        ).bots.single()

        val ok = bot(""""tapLimit":500,"timeLimitSeconds":2147483647,"startDelaySeconds":99999,"intervalJitterPercent":80""")
        assertEquals(500, ok.tapLimit)
        assertEquals(Int.MAX_VALUE, ok.timeLimitSeconds)
        assertEquals(Bot.MAX_START_DELAY_SECONDS, ok.startDelaySeconds)
        assertEquals(Bot.MAX_JITTER_PERCENT, ok.intervalJitterPercent)
        assertEquals(0, bot(""""tapLimit":-3,"timeLimitSeconds":null""").tapLimit)

        // 4294967296 viraria 0: o bot perderia a parada configurada.
        for (fields in listOf(""""tapLimit":4294967296""", """"timeLimitSeconds":2147483648""",
            """"tapLimit":1.5""", """"startDelaySeconds":"soon"""")) {
            assertThrows(fields, Backup.InvalidBackup::class.java) { bot(fields) }
        }
    }

    @Test
    fun longIntervalsFromOlderExportsAreKept() {
        val twoDays = 2L * 24 * 60 * 60 * 1000
        val p = Backup.decode(backupWithPoint(""""x":1,"y":2,"intervalMs":$twoDays,"pollMs":null""")).points.single()
        assertEquals(twoDays, p.intervalMs)
        assertEquals(ClickPoint().pollMs, p.pollMs)
    }

    @Test
    fun missingOptionalFieldsKeepTheDefaults() {
        val p = Backup.decode(backupWithPoint(""""x":1,"y":2""")).points.single()
        val defaults = ClickPoint()
        assertEquals(defaults.intervalMs, p.intervalMs)
        assertEquals(defaults.tapDurationMs, p.tapDurationMs)
        assertEquals(defaults.pollMs, p.pollMs)
        assertEquals(defaults.tolerance, p.tolerance)
        assertEquals(0, p.screenW)
        assertEquals(0, p.screenH)
    }

    @Test
    fun repeatedImportsStopAtTheBackupLimits() {
        val content = Backup.decode(Backup.encode(listOf(bot), listOf(point)))
        assertTrue(Backup.fits(Backup.MAX_BOTS - 1, Backup.MAX_POINTS - 1, content))
        assertFalse(Backup.fits(Backup.MAX_BOTS, 0, content))
        assertFalse(Backup.fits(0, Backup.MAX_POINTS, content))
        assertFalse(Backup.fits(Int.MAX_VALUE, Int.MAX_VALUE, content))
    }
}
