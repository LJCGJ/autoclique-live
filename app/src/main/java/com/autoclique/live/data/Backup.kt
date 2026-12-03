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

    /** Nenhuma tela chega perto disso; acima é arquivo corrompido ou editado errado. */
    const val MAX_COORD = 100_000

    /**
     * Teto para intervalo e reconferência: um ano. Não corta nenhuma configuração
     * real (o editor não tem teto) e tira de cena os valores perto de Long.MAX_VALUE.
     */
    const val MAX_INTERVAL_MS = 365L * 24 * 60 * 60 * 1000

    class Content(val bots: List<Bot>, val points: List<ClickPoint>)

    class InvalidBackup(message: String) : Exception(message)

    class BackupTooLarge : Exception()

    fun encode(bots: List<Bot>, points: List<ClickPoint>): String {
        val ids = bots.map { it.id }.toSet()
        val includedPoints = points.filter { it.botId in ids }
        if (bots.size > MAX_BOTS || includedPoints.size > MAX_POINTS) throw BackupTooLarge()
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("bots", JSONArray().apply { bots.forEach { put(it.toJson()) } })
            .put("points", JSONArray().apply { includedPoints.forEach { put(it.toJson()) } })
            .toString()
            .also { if (it.length > MAX_CHARS) throw BackupTooLarge() }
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
        // optInt aceitaria 1.9 como 1; a versão tem de ser um inteiro de verdade.
        if ((wholeNumber(root, "version") ?: 0L) !in 1L..VERSION.toLong()) throw InvalidBackup("unsupported version")

        val botsJson = root.optJSONArray("bots") ?: throw InvalidBackup("no bots")
        val pointsJson = if (root.has("points")) {
            root.optJSONArray("points") ?: throw InvalidBackup("invalid points")
        } else {
            JSONArray()
        }
        if (botsJson.length() == 0) throw InvalidBackup("no bots")
        if (botsJson.length() > MAX_BOTS || pointsJson.length() > MAX_POINTS) throw InvalidBackup("too many items")

        val newIds = mutableMapOf<String, String>()
        val bots = (0 until botsJson.length()).map { index ->
            val o = botsJson.optJSONObject(index) ?: throw InvalidBackup("invalid bot")
            val oldId = o.optString("id", "")
            if (oldId.isBlank() || oldId in newIds) throw InvalidBackup("invalid bot id")
            val old = Bot.fromJson(o)
            val fresh = UUID.randomUUID().toString()
            newIds[oldId] = fresh
            // Leitura estrita: com optInt, um limite de 4294967296 viraria 0 e o bot
            // perderia a parada configurada.
            old.copy(
                id = fresh,
                name = cleanName(old.name, "Bot"),
                tapLimit = limit(o, "tapLimit"),
                timeLimitSeconds = limit(o, "timeLimitSeconds"),
                startDelaySeconds = (wholeNumber(o, "startDelaySeconds") ?: 0L)
                    .coerceIn(0L, Bot.MAX_START_DELAY_SECONDS.toLong()).toInt(),
                intervalJitterPercent = (wholeNumber(o, "intervalJitterPercent") ?: 0L)
                    .coerceIn(0L, Bot.MAX_JITTER_PERCENT.toLong()).toInt()
            )
        }

        val points = (0 until pointsJson.length()).mapNotNull { index ->
            val o = pointsJson.optJSONObject(index) ?: throw InvalidBackup("invalid point")
            val oldBotId = o.optString("botId", "")
            if (oldBotId.isBlank()) throw InvalidBackup("missing point bot")
            val botId = newIds[oldBotId] ?: return@mapNotNull null
            val x = coordinate(o, "x")
            val y = coordinate(o, "y")
            val old = ClickPoint.fromJson(o)
            val screenW = dimension(o, "screenW")
            val screenH = dimension(o, "screenH")
            // Só uma das duas preenchida desligaria a checagem de rotação do motor.
            if ((screenW == 0) != (screenH == 0)) throw InvalidBackup("inconsistent screen size")
            old.copy(
                id = UUID.randomUUID().toString(),
                botId = botId,
                name = cleanName(old.name, "Point"),
                x = x,
                y = y,
                intervalMs = (wholeNumber(o, "intervalMs") ?: old.intervalMs).coerceIn(Tempo.MIN_MS, MAX_INTERVAL_MS),
                tapDurationMs = (wholeNumber(o, "tapDurationMs") ?: old.tapDurationMs).coerceIn(1L, 5000L),
                pollMs = (wholeNumber(o, "pollMs") ?: old.pollMs).coerceIn(Tempo.MIN_MS, MAX_INTERVAL_MS),
                // useColor fica como veio, mesmo sem cor: desligar o gatilho aqui faria o
                // ponto tocar sem conferir nada. Sem cor ele não dispara, e o editor e a
                // mira pedem a gravação (ClickPoint.hasColor).
                targetColor = color(o),
                tolerance = (wholeNumber(o, "tolerance") ?: old.tolerance.toLong()).coerceIn(0L, 100L).toInt(),
                screenW = screenW,
                screenH = screenH
            )
        }
        return Content(bots, points)
    }

    /**
     * Somar [content] ao que já existe ainda cabe nos limites de um backup?
     * Sem isso, importações seguidas criariam um acervo que não dá mais para exportar.
     */
    fun fits(currentBots: Int, currentPoints: Int, content: Content): Boolean =
        currentBots.toLong() + content.bots.size <= MAX_BOTS &&
            currentPoints.toLong() + content.points.size <= MAX_POINTS

    private const val OPAQUE = 0xFF000000.toInt()

    /**
     * Lê um campo como número inteiro, sem as conversões silenciosas do optInt
     * (que corta 1.9 para 1 e dobra 4294967396 para 100). Devolve null se o campo
     * não existe; lança se existe e não é um inteiro.
     */
    private fun wholeNumber(o: JSONObject, key: String): Long? {
        if (!o.has(key) || o.isNull(key)) return null
        val value = o.opt(key) as? Number ?: throw InvalidBackup("invalid $key")
        val d = value.toDouble()
        if (d.isNaN() || d.isInfinite() || d != Math.floor(d)) throw InvalidBackup("invalid $key")
        // Fora do que um Long guarda com exatidão vindo de um Double: satura.
        if (d >= 9.0e18) return Long.MAX_VALUE
        if (d <= -9.0e18) return Long.MIN_VALUE
        return value.toLong()
    }

    /**
     * Coordenada obrigatória, de 0 a MAX_COORD. Fora disso o arquivo é recusado:
     * ajustar para a borda criaria um toque num lugar que ninguém marcou.
     */
    private fun coordinate(o: JSONObject, key: String): Int {
        val v = wholeNumber(o, key) ?: throw InvalidBackup("missing point coordinates")
        if (v !in 0L..MAX_COORD.toLong()) throw InvalidBackup("coordinate out of range")
        return v.toInt()
    }

    /** Limite do bot: 0 = sem limite. Negativo vira 0; acima de Int é recusado. */
    private fun limit(o: JSONObject, key: String): Int {
        val v = wholeNumber(o, key) ?: return 0
        if (v > Int.MAX_VALUE) throw InvalidBackup("$key out of range")
        return v.coerceAtLeast(0L).toInt()
    }

    /**
     * Cor ARGB. O app exporta como Int com sinal; à mão costuma vir sem sinal
     * (0xFFRRGGBB) ou sem alfa (0xRRGGBB). 0 ou ausente = nenhuma cor gravada.
     */
    private fun color(o: JSONObject): Int {
        val v = wholeNumber(o, "targetColor") ?: return 0
        if (v !in Int.MIN_VALUE.toLong()..0xFFFFFFFFL) throw InvalidBackup("targetColor out of range")
        val argb = v.toInt()
        return if (argb == 0) 0 else argb or OPAQUE
    }

    /** Tamanho de tela opcional: 0 = desconhecido. */
    private fun dimension(o: JSONObject, key: String): Int =
        (wholeNumber(o, key) ?: 0L).coerceIn(0L, MAX_COORD.toLong()).toInt()

    private fun cleanName(name: String, fallback: String): String =
        name.trim().take(MAX_NAME).ifBlank { fallback }
}
