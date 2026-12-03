package com.autoclique.live.data

import com.autoclique.live.model.Bot
import com.autoclique.live.model.ClickPoint
import com.autoclique.live.util.Tempo
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Exporta e importa bots como um arquivo JSON, para o usuário levar a
 * configuração para outro aparelho. Nada aqui toca em disco ou rede: só
 * converte entre texto e objetos, o que deixa tudo testável.
 */
object Backup {

    const val FORMAT = "autoclique-live-backup"
    const val VERSION = 1

    /** Um arquivo maior que isso não é um backup deste app. */
    const val MAX_CHARS = 2_000_000
    const val MAX_BOTS = 200
    const val MAX_POINTS = 5_000
    private const val MAX_NAME = 80

    class Content(val bots: List<Bot>, val points: List<ClickPoint>)

    class InvalidBackup(message: String) : Exception(message)

    fun encode(bots: List<Bot>, points: List<ClickPoint>): String {
        val ids = bots.map { it.id }.toSet()
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("bots", JSONArray().apply { bots.forEach { put(it.toJson()) } })
            .put("points", JSONArray().apply { points.filter { it.botId in ids }.forEach { put(it.toJson()) } })
            .toString(2)
    }

    /**
     * Lê um backup e devolve bots e pontos com ids NOVOS, prontos para somar
     * aos que já existem: importar nunca sobrescreve nem apaga nada.
     */
    @Throws(InvalidBackup::class)
    fun decode(text: String): Content {
        if (text.length > MAX_CHARS) throw InvalidBackup("too large")
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw InvalidBackup("not json")
        }
        if (root.optString("format") != FORMAT) throw InvalidBackup("wrong format")
        if (root.optInt("version", 0) !in 1..VERSION) throw InvalidBackup("unsupported version")

        val botsJson = root.optJSONArray("bots") ?: throw InvalidBackup("no bots")
        val pointsJson = root.optJSONArray("points") ?: JSONArray()
        if (botsJson.length() == 0) throw InvalidBackup("no bots")
        if (botsJson.length() > MAX_BOTS || pointsJson.length() > MAX_POINTS) throw InvalidBackup("too many items")

        val newIds = mutableMapOf<String, String>()
        val bots = (0 until botsJson.length()).mapNotNull { botsJson.optJSONObject(it) }.map { o ->
            val old = Bot.fromJson(o)
            val fresh = UUID.randomUUID().toString()
            newIds[old.id] = fresh
            old.copy(id = fresh, name = cleanName(old.name, "Bot"))
        }
        if (bots.isEmpty()) throw InvalidBackup("no bots")

        val points = (0 until pointsJson.length()).mapNotNull { pointsJson.optJSONObject(it) }.mapNotNull { o ->
            val old = ClickPoint.fromJson(o)
            val botId = newIds[old.botId] ?: return@mapNotNull null
            old.copy(
                id = UUID.randomUUID().toString(),
                botId = botId,
                name = cleanName(old.name, "Point"),
                x = old.x.coerceAtLeast(0),
                y = old.y.coerceAtLeast(0),
                intervalMs = old.intervalMs.coerceAtLeast(Tempo.MIN_MS),
                tapDurationMs = old.tapDurationMs.coerceIn(1L, 5000L),
                pollMs = old.pollMs.coerceAtLeast(Tempo.MIN_MS),
                tolerance = old.tolerance.coerceIn(0, 100),
                screenW = old.screenW.coerceAtLeast(0),
                screenH = old.screenH.coerceAtLeast(0)
            )
        }
        return Content(bots, points)
    }

    private fun cleanName(name: String, fallback: String): String =
        name.trim().take(MAX_NAME).ifBlank { fallback }
}
