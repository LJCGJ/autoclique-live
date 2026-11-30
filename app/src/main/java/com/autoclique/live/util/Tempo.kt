package com.autoclique.live.util

import android.content.Context
import com.autoclique.live.R
import java.util.Locale

/**
 * Conversões entre o que o usuário lê (segundos) e o que o motor usa
 * (milissegundos), mais o cálculo de cliques por segundo.
 *
 * Por dentro tudo continua em ms: é a unidade dos relógios do Android e evita
 * erro de arredondamento acumulado. A troca para segundos é só na tela.
 */
object Tempo {

    /** Separador decimal do idioma do aparelho ("1,5" em pt-BR, "1.5" em inglês). */
    private val locale: Locale get() = Locale.getDefault()

    /** Intervalo mínimo aceito: 50 ms, ou seja 20 cliques por segundo. */
    const val MIN_MS = 50L

    /** "1,5" ou "1.5" -> 1500 ms. Devolve null se não for um número válido. */
    fun segundosParaMs(texto: String?): Long? {
        val limpo = texto?.trim()?.replace(',', '.') ?: return null
        val segundos = limpo.toDoubleOrNull() ?: return null
        // "NaN" e "Infinity" passam pelo toDoubleOrNull, mas não são um tempo.
        if (!segundos.isFinite() || segundos <= 0.0) return null
        // Arredonda em vez de truncar: 1,005 * 1000 dá 1004,999… em ponto flutuante.
        return Math.round(segundos * 1000.0).coerceAtLeast(MIN_MS)
    }

    /**
     * 1500 ms -> "1,5" (sem zeros à toa: 1000 vira "1").
     * Três casas: é a precisão do próprio milissegundo, então abrir e salvar um
     * ponto nunca muda o intervalo (125 ms aparece como "0,125", não "0,13").
     */
    fun msParaSegundos(ms: Long): String {
        val segundos = ms / 1000.0
        return if (segundos == segundos.toLong().toDouble()) {
            segundos.toLong().toString()
        } else {
            String.format(locale, "%.3f", segundos).trimEnd('0').trimEnd(',').trimEnd('.')
        }
    }

    /** "a cada 1,5 s" -> "0,67 clique/s". Texto pronto para exibir. */
    fun cliquesPorSegundo(ctx: Context, ms: Long): String {
        if (ms <= 0L) return ""
        return ctx.getString(
            if (ms == 1000L) R.string.rate_per_second_one else R.string.rate_per_second,
            taxaFormatada(ms)
        )
    }

    /** Versão curta para a lista: "a cada 1,5 s  -  0,67/s". */
    fun resumo(ctx: Context, ms: Long): String {
        return ctx.getString(R.string.detail_every, msParaSegundos(ms), taxaFormatada(ms))
    }

    internal fun taxaFormatada(ms: Long): String = formatarTaxa(if (ms > 0) 1000.0 / ms else 0.0)

    /** Sem casa decimal quando é número redondo: "1", "2", "1,5", "0,67". */
    private fun formatarTaxa(taxa: Double): String = when {
        taxa >= 10 -> String.format(locale, "%.0f", taxa)
        taxa >= 1 ->
            if (taxa == Math.floor(taxa)) String.format(locale, "%.0f", taxa)
            else String.format(locale, "%.1f", taxa)
        else -> String.format(locale, "%.2f", taxa)
    }
}
