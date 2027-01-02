package club.touchtech.openmemeband.protocol.discovery

import kotlin.test.Test
import kotlin.test.fail

/** Teste de prova da caça a erros #4 (sem alterar código do app). */
class CacaBugsPersonalRangeTest {
    @Test
    fun erro4_personalRangeSpo2AceitaValorImpossivelEGeraFaixaInvertida() {
        val impossible = (1L..7L).map { Reading(it, 120.0) }
        val range = PersonalRange.of(NightMetric.SPO2, impossible)
        if (range != null) {
            fail(
                "PersonalRange.of(SPO2) deveria rejeitar leituras impossiveis (>100%), mas retornou typical=${range.typical.value}, low=${range.low}, high=${range.high} (faixa invertida: low > high = ${range.low > range.high}, position(100.0)=${range.position(100.0)})",
            )
        }
    }
}
