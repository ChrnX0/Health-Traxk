package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putSamples
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** The resting heart rate of each night from so many days ago until yesterday. */
internal fun HealthStore.putResting(bpm: Int, from: Long = 40, to: Long = 0) = (from downTo to).forEach { back ->
    val midnight = LocalDate.now().minusDays(back).atStartOfDay(ZoneId.systemDefault()).toOffsetDateTime()
    putSummary(DailySummary(midnight.toEpochSecond(), midnight.offset.totalSeconds, restingHr = bpm), midnight.toEpochSecond() + 80_000)
}

/** An hour at 5:33 a kilometre, its heart rate read every second: ten minutes to warm up, and from there on a straight line [from] one [to] the other. */
internal fun HealthStore.putHour(at: Long, from: Int, to: Int) {
    val bpm = List(3_601) { s -> (if (s < 600) 110 + (from - 110) * s / 600.0 else from + (to - from) * (s - 600) / 3_000.0).roundToInt() }
    putRoute(at, 3_600 to 3.0, avgHr = bpm.average().roundToInt())
    putSamples(at, bpm.mapIndexed { s, value -> HealthStore.Sample(at + s, value, null, null) })
}

/** What the heart rate of a run says next to its pace, on the run's page. */
class PaceAndHeartTest : RealApp() {
    private val store get() = app.features.health.store

    private fun noon(daysAgo: Long) = LocalDate.now().minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** Seconds a kilometre and beats a minute of one run a day, the last of them so many days ago. */
    private fun runs(vararg each: Pair<Int, Int>, sport: Int = RUN, last: Long = 1, metres: Int = 5_000) = each.forEachIndexed { i, (pace, bpm) ->
        store.putDone(noon(last + each.lastIndex - i), sport, seconds = pace * metres / 1_000, metres = metres, avgHr = bpm)
    }

    private fun show(daysAgo: Long = 1) {
        open("pt-rBR", height = 6000)
        go(Route.Workout(noon(daysAgo)))
    }

    @Test
    fun `a faster run with the same heart rate took less of it than its pace asks for`() {
        store.putResting(54)
        runs(*BEFORE, 320 to 150)
        show()
        assertSees("Batimento mais baixo do que este ritmo costuma pedir")
        assertSees("Seu normal neste ritmo: 159 bpm (treinos comparados: 4)")
        assertSees("Ritmo e batimento")
        assertSees("9 bpm a menos que o seu normal")
        assertSees("Para correr a 5:20 /km")
        assertEquals(List(4) { "159 bpm" } + "150 bpm", tips("Treinos parecidos, levados a este ritmo").map { it.substringAfter(" · ") })
        assertSees("Linha tracejada: seu normal, 159 bpm (treinos comparados: 4)")
        assertSees("Faixa clara: até 5 bpm, a variação de um dia para o outro")
        assertFalse("only a run read all along has two halves", sees("Da primeira à segunda metade"))
        explain("Ritmo e batimento")
        assertSees("o app só fala em mudança a partir de 6 bpm")
        assertFalse(sees("Na esteira"))
    }

    @Test
    fun `a faster run with the heart rate that its pace asks for is an ordinary one`() {
        store.putResting(54)
        runs(*BEFORE, 320 to 159)
        show()
        assertSees("Mais rápido, com o batimento que esse ritmo pede")
        assertSees("Seu normal: 6:00 /km (treinos comparados: 4)")
        assertSees("Dentro do seu normal")
    }

    @Test
    fun `a heart rate above what the pace asks for is told as such`() {
        store.putResting(54)
        runs(*BEFORE, 320 to 166)
        show()
        assertSees("Batimento mais alto do que este ritmo costuma pedir")
        assertSees("7 bpm a mais que o seu normal")
    }

    @Test
    fun `the resting heart rate is the one that was usual by then`() {
        store.putResting(54, from = 90, to = 50)
        store.putResting(70, from = 49)
        runs(*BEFORE, 320 to 150, last = 50)
        show(daysAgo = 50)
        assertSees("Seu normal neste ritmo: 159 bpm (treinos comparados: 4)")
    }

    @Test
    fun `without a resting heart rate there is no pace to hold it against`() {
        runs(*BEFORE, 320 to 150)
        show()
        assertSees("Mais rápido, com o mesmo batimento")
        assertFalse(sees("Ritmo e batimento"))
    }

    @Test
    fun `a trail goes up and down, and its pace says little`() {
        store.putResting(54)
        runs(*BEFORE, 320 to 150, sport = TRAIL)
        show()
        assertSees("Mais rápido, com o mesmo batimento")
        assertFalse(sees("Ritmo e batimento"))
    }

    @Test
    fun `on a treadmill it says that the distance is a guess`() {
        store.putResting(54)
        runs(*BEFORE, 320 to 150, sport = TREADMILL)
        show()
        assertSees("9 bpm a menos que o seu normal")
        explain("Ritmo e batimento")
        assertSees("Na esteira a distância é uma estimativa da pulseira")
    }

    @Test
    fun `the heart rate that rises at the same pace is told from one half to the other`() {
        store.putResting(54)
        store.putHour(noon(1), from = 150, to = 162)
        show()
        assertSees("Ainda não há com o que comparar")
        assertSees("Ritmo e batimento")
        assertSees("Na segunda metade o batimento ficou 6 bpm acima do que o ritmo pedia")
        assertSees("Primeira metade 153 bpm 5:33 /km")
        assertSees("Segunda metade 159 bpm 5:33 /km")
        assertFalse(sees("Treinos parecidos, levados a este ritmo"))
        explain("Ritmo e batimento")
        assertSees("Os primeiros 10 minutos ficam de fora")
        assertFalse("no other run was looked at", sees("Entram até 10 corridas"))
    }

    @Test
    fun `both have room on the same card`() {
        store.putResting(54)
        runs(360 to 142, 350 to 144, 370 to 140, 360 to 142, last = 2, metres = 10_000)
        store.putHour(noon(1), from = 150, to = 150)
        show()
        // 80 standing, and the 62 above it at 6:00 are 67 at 5:33: as many as this run had, with its warm-up.
        assertSees("Linha tracejada: seu normal, 147 bpm (treinos comparados: 4)")
        assertSees("Dentro do seu normal")
        assertSees("Da primeira à segunda metade")
        assertSees("O batimento acompanhou o ritmo do começo ao fim")
    }

    private companion object {
        const val RUN = 1
        const val TREADMILL = 3
        const val TRAIL = 5

        /** Standing takes 80 bpm with a resting heart rate of 54. These runs all come to 159 at 5:20 a kilometre. */
        val BEFORE = arrayOf(360 to 150, 350 to 152, 370 to 148, 360 to 150)
    }
}
