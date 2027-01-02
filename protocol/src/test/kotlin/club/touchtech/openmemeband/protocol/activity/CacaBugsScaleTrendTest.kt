package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.fail

/** Teste de prova da caça a erros #3 (sem alterar código do app). */
class CacaBugsScaleTrendTest {
    @Test
    fun erro3_scaleTrendDescartaPesagemRealEMantemPesoZeroImpossivel() {
        val day = LocalDate.of(2026, 12, 14)
        val weighings = listOf(
            ScaleTrend.Reading(day.atTime(7, 0), 0.0),
            ScaleTrend.Reading(day.plusDays(1).atTime(7, 0), 80.0),
            ScaleTrend.Reading(day.plusDays(2).atTime(7, 0), 0.0),
        )
        val odd = ScaleTrend.odd(weighings)
        val kept = weighings.filterIndexed { i, _ -> i !in odd }
        val trendDays = ScaleTrend.days(kept)
        if (1 in odd || trendDays.any { it.trend < Weights.RANGE.start }) {
            fail(
                "ScaleTrend.odd/days deveria rejeitar pesagens impossiveis (0.0 kg, fora de Weights.RANGE=${Weights.RANGE}), mas odd=$odd descartou a pesagem real de 80.0 kg e gerou tendencia=${trendDays.map { it.day to it.trend }}",
            )
        }
    }
}
