package club.touchtech.openmemeband.protocol.data

import kotlin.test.Test
import kotlin.test.fail

/** Teste de prova da caça a erros #1 (sem alterar código do app). */
class CacaBugsSourceComparisonTest {
    @Test
    fun erro1_sourceComparisonSomaRegistrosSobrepostosDaMesmaFonte() {
        val first = listOf(SourceComparison.Counted(Span(0L, 3600L), 3000.0))
        val second = listOf(
            SourceComparison.Counted(Span(0L, 3600L), 3000.0),
            SourceComparison.Counted(Span(0L, 3600L), 3000.0),
        )
        val result = SourceComparison.counted(first, second, 0L, 3600L)
        if ((result.secondShared ?: 0.0) > 3000.0) {
            fail(
                "SourceComparison.counted deveria deduplicar registros sobrepostos da mesma fonte, mas somou secondShared=${result.secondShared} (differencePercent=${result.differencePercent}%) para duas copias de 3000 passos no mesmo intervalo 0..3600",
            )
        }
    }
}
