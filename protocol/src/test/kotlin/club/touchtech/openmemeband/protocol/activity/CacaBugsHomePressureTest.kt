package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/** Teste de prova da caça a erros #2 (sem alterar código do app). */
class CacaBugsHomePressureTest {
    @Test
    fun erro2_homePressureAlarmingDisparaParaLeituraImpossivel() {
        val at = LocalDateTime.of(2026, 12, 16, 8, 0)
        val impossibleHigh = HomePressure.Reading(at, 300.0, 10.0)
        val inverted = HomePressure.Reading(at.plusMinutes(2), 190.0, 200.0)
        assertEquals(
            listOf(HomePressure.LeftOut.UNLIKELY, HomePressure.LeftOut.UNLIKELY),
            HomePressure.leftOut(listOf(impossibleHigh, inverted)),
        )
        val alarmingHigh = HomePressure.alarming(300.0, 10.0)
        val alarmingInverted = HomePressure.alarming(190.0, 200.0)
        if (alarmingHigh || alarmingInverted) {
            fail(
                "HomePressure.alarming deveria rejeitar leituras impossiveis marcadas como UNLIKELY por leftOut(), mas retornou alarming(300/10)=$alarmingHigh e alarming(190/200)=$alarmingInverted",
            )
        }
    }
}
