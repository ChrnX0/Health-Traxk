package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSamples
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** How far the heart rate comes down in a workout's rests and after its end, on the workout's page. */
class WorkoutFallsTest : RealApp() {
    private val store get() = app.features.health.store

    private fun noon(daysAgo: Long) = LocalDate.now().minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** Half an hour of effort told to the second, and after it the one reading a minute of the rest of the day. */
    private fun steady(at: Long, vararg after: Int) {
        store.putStrength(at, 1_800)
        store.putSamples(at, List(1_800) { HealthStore.Sample(at + it, 150, null, null) })
        store.putMinutes(0, after.mapIndexed { i, bpm -> MinuteSample(at + 1_800 + i * 60, heartRate = bpm) })
    }

    private fun show(at: Long, fontScale: Float = 1f, language: String = "pt-rBR", width: Int = 384) {
        open(language, height = 6000, fontScale = fontScale, width = width)
        go(Route.Workout(at))
    }

    @Test
    fun `each rest between sets is told, and the one in the middle speaks for them`() {
        val end = store.putSets(noon(1), 20, 26, 40, 24, 28)
        // The minute that began at the end or right after it, and the next one.
        store.putMinutes(0, listOf(112, 102).mapIndexed { i, bpm -> MinuteSample((end + 59) / 60 * 60 + i * 60, heartRate = bpm) })
        show(noon(1))
        assertSees("Queda do batimento")
        assertSees("26 bpm a menos em 1 min")
        assertSees("O normal dos 5 descansos deste treino")
        assertSees("A maior: 40 bpm, aos 7:01 de treino")
        assertSees("Depois do fim do treino: cerca de 10 bpm em 1 min e cerca de 20 bpm em 2 min")
        assertEquals(
            listOf(
                "1:22 · 20 bpm, de 150 para 130", "4:12 · 26 bpm, de 150 para 124", "7:01 · 40 bpm, de 150 para 110", "9:52 · 24 bpm, de 150 para 126",
                "12:42 · 28 bpm, de 150 para 122",
            ),
            tips("Queda do batimento"),
        )
        assertFalse("nothing to hold it against yet", sees("Nos treinos parecidos"))
        explain("Queda do batimento")
        assertSees("Um descanso é uma queda de 10 bpm ou mais em 1 min")
        assertSees("o valor do meio entre os 5 descansos")
    }

    @Test
    fun `a couple of rests are told one by one, with nothing called usual`() {
        store.putSets(noon(1), 20, 33)
        show(noon(1))
        assertSees("33 bpm a menos em 1 min")
        assertSees("A maior queda de 2 descansos")
        assertSees("1:22 · 20 bpm, de 150 para 130")
        assertSees("4:11 · 33 bpm, de 150 para 117")
        assertFalse(sees("O normal dos"))
    }

    @Test
    fun `a rest may be missing where only a part of the workout was read`() {
        val end = store.putSets(noon(1), 20, unread = 170)
        store.putMinutes(0, listOf(MinuteSample(end - 60, heartRate = 130), MinuteSample(end, heartRate = 118)))
        show(noon(1))
        assertSees("Medido em parte: 50% coberto")
        assertSees("20 bpm a menos em 1 min")
        assertSees("No único descanso deste treino")
        assertSees("Depois do fim do treino: cerca de 12 bpm em 1 min")
        explain("Queda do batimento")
        assertSees("As leituras próximas o bastante cobrem 50% do treino, então pode faltar algum descanso")
    }

    @Test
    fun `after the end the band reads once a minute, so the fall is only about right`() {
        steady(noon(1), 120, 110, 104)
        show(noon(1))
        assertSees("Cerca de 30 bpm a menos em 1 min")
        assertSees("Depois do fim do treino")
        assertSees("Em 2 min: cerca de 40 bpm")
        assertFalse("nothing was measured in the rests", sees("Bem medido"))
        explain("Queda do batimento")
        assertSees("“Cerca de” quer dizer que não houve leitura bem naquele momento")
        assertFalse(sees("continuou ouvindo a pulseira"))
        assertFalse(sees("Um descanso é"))
    }

    @Test
    fun `read to the second, the fall after the end speaks when there were too few rests`() {
        store.putSets(noon(1), 20, 33, on = 150)
        show(noon(1))
        assertSees("20 bpm a menos em 1 min")
        assertSees("Depois do fim do treino")
        assertSees("Em 2 min: 32 bpm")
        assertSees("Descansos durante o treino")
        assertSees("4:11 · 33 bpm, de 150 para 117")
        explain("Queda do batimento")
        assertSees("Depois do fim o app continuou ouvindo a pulseira por 2 minutos e meio")
        assertFalse(sees("“Cerca de” quer dizer"))
    }

    @Test
    fun `a fall is held against those of the workouts like it`() {
        (2L..6L).forEach { store.putSets(noon(it), 20, 21, 19, 20, 20) }
        store.putSets(noon(1), 30, 31, 29, 30, 30)
        show(noon(1))
        assertSees("Seu coração acalmou mais rápido que o normal")
        assertSees("Seu normal: 20 bpm (treinos comparados: 5)")
        assertSees("Nos treinos parecidos")
        assertSees("Linha tracejada: seu normal, 20 bpm (treinos comparados: 5)")
        assertEquals(List(5) { "20 bpm" } + "30 bpm", tips("Nos treinos parecidos").map { it.substringAfter(" · ") })
        explain("Queda do batimento")
        assertSees("quando a diferença chega a um quarto do seu normal, e a pelo menos 5 bpm")
    }

    @Test
    fun `one reading a minute doesn't decide how fast the heart settles`() {
        // Half a minute sooner or later changes such a fall by more than this.
        (2L..6L).forEach { steady(noon(it), 130, 120) }
        steady(noon(1), 118, 110)
        show(noon(1))
        assertSees("Um treino como os seus outros")
        assertFalse(sees("Seu coração acalmou"))
        assertFalse(sees("Nos treinos parecidos"))
    }

    @Test
    fun `a workout begun right after another leaves no recovery to tell`() {
        steady(noon(1), 120, 110)
        store.putStrength(noon(1) + 1_830, 900)
        show(noon(1))
        assertSees("Ainda não há com o que comparar")
        assertFalse(sees("Queda do batimento"))
    }
}
