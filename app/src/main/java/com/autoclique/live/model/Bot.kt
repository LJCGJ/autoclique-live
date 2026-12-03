package com.autoclique.live.model

import org.json.JSONObject
import java.util.UUID

/**
 * Um conjunto nomeado de pontos de clique — por exemplo "Shopee moedas" ou
 * "Recompensa da live". Só o bot selecionado roda quando você aperta Iniciar,
 * então dá para ter vários configurados sem que um atrapalhe o outro.
 */
data class Bot(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "Novo bot",
    val tapLimit: Int = 0,
    val timeLimitSeconds: Int = 0,
    /** Espera, em segundos, entre ligar o bot e o primeiro toque. */
    val startDelaySeconds: Int = 0,
    /** Variação aleatória do intervalo, em % para mais ou para menos (0 = ritmo fixo). */
    val intervalJitterPercent: Int = 0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("tapLimit", tapLimit)
        put("timeLimitSeconds", timeLimitSeconds)
        put("startDelaySeconds", startDelaySeconds)
        put("intervalJitterPercent", intervalJitterPercent)
    }

    companion object {
        fun fromJson(o: JSONObject): Bot = Bot(
            id = o.optString("id", UUID.randomUUID().toString()),
            name = o.optString("name", "Novo bot"),
            tapLimit = o.optInt("tapLimit").coerceAtLeast(0),
            timeLimitSeconds = o.optInt("timeLimitSeconds").coerceAtLeast(0),
            startDelaySeconds = o.optInt("startDelaySeconds").coerceIn(0, MAX_START_DELAY_SECONDS),
            intervalJitterPercent = o.optInt("intervalJitterPercent").coerceIn(0, MAX_JITTER_PERCENT)
        )

        const val MAX_START_DELAY_SECONDS = 3600
        const val MAX_JITTER_PERCENT = 50
    }
}
