package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.putCpap
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The card "Comparar noites com e sem" of who never wrote in the diary: what the band, the workouts and myAir know of the day before each night. */
class HabitsWithoutDiaryTest : InTheMorning() {
    /** Six weeks, of which sixteen days have much of something and eighteen little. The free days have their share of both. */
    private val nights = 0L..41

    /** 2 for a day with much, 0 for one with little. */
    private fun level(back: Long) = listOf(0, 0, 1, 2, 2)[(back % 5).toInt()]

    /** The band on the wrist from eight in the morning to ten at night, on the day that ended with the night of [back] days ago. */
    private fun day(back: Long, steps: Int, stress: Int = 30) {
        val from = at("08:00", back + 1)
        store.putMinutes(tz, List(56) { MinuteSample(from + it * 900, heartRate = 70, steps = steps / 56, stress = stress) })
    }

    private val tz get() = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds

    private fun look() {
        open()
        go(Route.Sleep())
        tap("Comparar com outras noites")
        assertSees(TITLE)
    }

    private fun choose(habit: String) = explain(TITLE, habit)

    /** The habits offered, and the one whose nights the card shows. */
    private fun chips() = nodes().dropWhile { words(it) != TITLE }.filter { it.config.getOrNull(SemanticsProperties.Selected) != null }
    private fun chosen() = chips().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map(::words)

    @Test
    fun `a day with many steps is held against one with few, and it says how many those are`() {
        daysOff(5, 6)
        for (back in nights) {
            night(back, "23:00" to if (level(back) == 2) "07:10" else "06:30")
            day(back, steps = listOf(4_200, 7_280, 11_200)[level(back)])
        }
        look()
        assertEquals(listOf("Dia com mais passos") to listOf("Dia com mais passos"), chips().map(::words) to chosen())
        assertSees("16 noites com mais · 18 noites com menos")
        assertSees("Em média, 11.200 passos nos dias com mais e 4.200 nos dias com menos.")
        said("Tempo de sono: 40 min a mais", "8h 10m com mais e 7h 30m com menos.")
        assertGone("noites com ·")
        assertGone("Vem dos treinos registrados.")
        tap("Ver as noites usadas")
        for ((title, length) in listOf("Noites com mais (16)" to "8h 10m", "Noites com menos (18)" to "7h 30m")) {
            assertEquals(title, listOf(length), written().dropWhile { it != title }.drop(1).takeWhile { ": " in it }.map { it.substringAfter(": ") }.distinct())
        }
        explain(TITLE, "Como é calculado")
        assertSees("são divididas em três partes iguais")
        assertSees("Só entram os dias em que você usou a pulseira por 10 horas ou mais, sem contar o sono.")
        assertGone("O estresse de cada hora")
        assertGone("no diário daquela manhã")
    }

    @Test
    fun `a night begun late is held against one begun early, and says when they began`() {
        daysOff(5, 6)
        for (back in nights) night(back, listOf("23:00", "23:50", "00:45")[level(back)] to "06:30")
        look()
        assertEquals(listOf("Foi dormir mais tarde"), chosen())
        assertSees("16 noites que começaram mais tarde · 18 noites que começaram mais cedo")
        assertSees("Em média, 00:45 nas que começaram mais tarde e 23:00 nas que começaram mais cedo.")
        said("Tempo de sono: 1h 45m a menos", "5h 45m começando mais tarde e 7h 30m começando mais cedo.")
        assertGone("Início do sono: ")
        tap("Ver as noites usadas")
        assertSees("Noites que começaram mais tarde (16)")
        assertSees("Noites que começaram mais cedo (18)")
        explain(TITLE, "Como é calculado")
        assertSees("são divididas em três partes iguais")
        assertGone("Só entram os dias")
    }

    /** On the days with a run in the evening there are more steps and more stress, and one goes to bed later. */
    @Test
    fun `what else sets the nights apart is told, but not that a run has steps`() {
        daysOff(5, 6)
        for (back in nights) {
            val much = level(back) == 2
            night(back, listOf("23:00", "23:50", "00:45")[level(back)] to "06:30")
            day(back, steps = listOf(4_200, 7_280, 11_200)[level(back)], stress = 20 + 15 * level(back))
            if (much) store.putDone(at("20:00", back), sport = 1, seconds = 1_800, metres = 5_000)
        }
        look()
        val all = listOf("Treinou no dia", "Treino tarde", "Dia com mais passos", "Dia com mais estresse medido", "Foi dormir mais tarde")
        assertEquals(all.toSet(), chips().map(::words).toSet())
        choose("Dia com mais passos")
        assertSees("Foi dormir mais tarde: 100% das noites com mais, 0% das noites com menos")
        assertSees("Dia com mais estresse medido: 100% das noites com mais, 0% das noites com menos")
        assertGone("Treinou no dia: ")
        assertGone("Treino tarde: ")
        choose("Foi dormir mais tarde")
        for (habit in all - "Foi dormir mais tarde") assertSees("$habit: 100% das noites que começaram mais tarde, 0% das que começaram mais cedo")
        choose("Dia com mais estresse medido")
        assertSees("16 noites com mais · 18 noites com menos")
        assertGone("Em média, ")
        explain(TITLE, "Como é calculado")
        assertSees("O estresse de cada hora fora do sono é comparado com o da mesma hora dos outros dias.")
        assertGone("Só entram os dias em que")
        choose("Treino tarde")
        assertSees("16 noites com · 26 noites sem")
        assertSees("Conta o treino registrado que terminou menos de 4 horas antes do horário em que você costuma dormir, e o que você marcou no diário.")
        assertGone("Dia com mais passos: ")
        assertGone("são divididas em três partes iguais")
        assertSees("Abrir Descobertas")
    }

    @Test
    fun `a nap and the CPAP say where they come from`() {
        daysOff(5, 6)
        for (back in nights) {
            night(back, "23:00" to "06:30")
            day(back, steps = 5_600)
            if (back % 3 == 0L) nap(back)
        }
        store.putCpap(nights.map { CpapNight(LocalDate.now().minusDays(it + 1), usageMinutes = if (it % 2 == 0L) 400 else 100) })
        look()
        choose("Cochilo")
        assertSees("14 noites com · 28 noites sem")
        assertSees("Conta o cochilo que a pulseira registrou e o que você marcou no diário.")
        choose("CPAP por 4 horas ou mais")
        assertSees("21 noites com · 21 noites sem")
        assertSees("Vem do myAir. Uma noite com menos de 4 horas de uso conta como sem.")
        assertGone("Conta o cochilo")
    }

    /** At two in the afternoon of the day that ended with the night of [back] days ago. */
    private fun nap(back: Long) {
        val start = at("14:00", back)
        val end = start + 40 * 60
        store.putSleep(HealthStore.Sleep(start, end, tz, 0, 40, 0, 0, null, 55, 96, nap = true), listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "nap$start")
    }

    /** Whoever took the trouble to write it down looks for it, and there is always more of what nobody has to write. */
    @Test
    fun `what was noted comes ahead of what the app knows by itself, where neither differs`() {
        daysOff(5, 6)
        for (back in nights) {
            night(back, "23:00" to "06:30")
            day(back, steps = listOf(4_200, 7_280, 11_200)[level(back)])
            note(back, *listOfNotNull(SleepDiaryStore.Factor.CAFFEINE.takeIf { back % 6 == 0L }).toTypedArray())
        }
        look()
        assertEquals(listOf("Cafeína tarde", "Dia com mais passos") to listOf("Cafeína tarde"), chips().map(::words) to chosen())
        assertGone("O que só você sabe")
        choose("Dia com mais passos")
        assertSees("Nenhuma diferença clara até agora.")
    }

    @Test
    fun `the diary is offered for what nobody else knows, until something is marked there`() {
        daysOff(5, 6)
        for (back in nights) {
            night(back, "23:00" to "06:30")
            day(back, steps = listOf(4_200, 7_280, 11_200)[level(back)])
            note(back)
        }
        look()
        assertSees("O que só você sabe, como café tarde ou álcool, marque no diário matinal desta página para comparar também.")
        note(1, SleepDiaryStore.Factor.ALCOHOL)
        await { "Álcool" in chips().map(::words) }
        assertGone("O que só você sabe")
    }

    /** Eleven nights: of each kind of day nine are needed to tell what is much, and then five that have it. */
    @Test
    fun `few days with much and little say how many it takes`() {
        daysOff()
        for (back in 0L..10) {
            night(back, "23:00" to "06:30")
            day(back, steps = 4_000 + 560 * back.toInt())
        }
        look()
        assertSees("4 noites com mais · 4 noites com menos")
        assertSees("Para comparar, são precisas pelo menos 5 noites de um grupo e 4 noites do outro, do mesmo tipo de dia (trabalho ou folga) e a no máximo 6 semanas umas das outras.")
        assertFalse("${texts()}", texts().any { "noites com e 4 noites sem" in it })
    }

    private fun note(back: Long, vararg factors: SleepDiaryStore.Factor) =
        SleepDiaryStore.save(app, LocalDate.now().toEpochDay() - back, SleepDiaryStore.Entry(quality = 4, factors = factors.map { it.key }.toSet()))

    private companion object {
        const val TITLE = "Comparar noites com e sem"
    }
}
