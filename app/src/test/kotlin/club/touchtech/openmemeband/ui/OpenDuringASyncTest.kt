package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putRoute
import club.touchtech.openmemeband.health.putSamples
import club.touchtech.openmemeband.health.putWorkout
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** A page that is open while a sync brings what it shows: whoever is reading it sees what someone who opened it later would. */
class OpenDuringASyncTest : InTheMorning() {
    private val offset get() = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds

    /** What a sync does: it stores what the band sent and, at its end, says that there is something new. */
    private fun sync(stored: () -> Unit) {
        stored()
        store.notifyChanged()
    }

    /** Half an hour of exercise, as the summary that the band sends first tells it. */
    private fun workout(at: Long, sport: Int, subtype: Int, distanceM: Int? = null) = store.putWorkout(
        HealthStore.Workout(
            start = at, end = at + 1_800, tz = offset, sport = sport, fileSubtype = subtype, durationS = 1_800, distanceM = distanceM,
            kcal = 240, avgHr = 120, maxHr = 150, minHr = 80, steps = null, avgPaceS = null, avgCadence = null,
            ascentM = null, descentM = null, load = null, effect = null,
        ),
        null,
    )

    private fun aRun(at: Long) = workout(at, sport = 1, subtype = 22, distanceM = 3_000)

    private fun strength(at: Long) = workout(at, sport = 308, subtype = 8)

    /** The way a run went, a point a minute, always the same street. */
    private fun route(at: Long) = store.putRoute(at, List(31) { HealthStore.Point(at + it * 60, -23.55 + it * 0.0009, -46.63, null, null) }, source = 1)

    private fun see(route: Route) {
        open(height = 6000, width = 384)
        go(route)
    }

    /** What is written under [title]. */
    private fun under(title: String): String = texts().let { it.getOrNull(it.indexOf(title) + 1) }.orEmpty()

    /** Waits until what is under [title] has [text] in it. */
    private fun assertUnder(title: String, text: String) {
        val there = await { title in texts() && text in under(title) }
        assertTrue("under '$title' there is '${under(title)}' and not '$text': ${texts().distinct().take(80)}", there)
    }

    @Test
    fun `a workout's seconds and its route come to its page`() {
        val run = at("18:00", 1)
        aRun(run)
        see(Route.Workout(run))
        assertSees("Ainda não há com o que comparar")
        assertFalse("${texts()}", sees("média 120 · máx. 150") || sees("GPS da pulseira"))
        sync { store.putSamples(run, List(120) { HealthStore.Sample(run + it * 15, 95 + it % 5 * 18, null, null) }) }
        assertSees("média 120 · máx. 150")
        sync { route(run) }
        assertSees("GPS da pulseira")
    }

    @Test
    fun `a workout is compared as soon as there are enough like it`() {
        val last = at("18:00", 1)
        strength(last)
        for (back in 2L..4) strength(at("18:00", back))
        see(Route.Workout(last))
        assertSees("Há 3.")
        sync { strength(at("18:00", 5)) }
        assertSees("Um treino como os seus outros")
    }

    @Test
    fun `another workout on the same route is the one to compare with`() {
        val run = at("18:00", 1)
        aRun(run)
        route(run)
        see(Route.Workout(run))
        assertSees("GPS da pulseira")
        sync {
            aRun(at("18:00", 2))
            route(at("18:00", 2))
        }
        assertSees("No mesmo percurso")
    }

    @Test
    fun `the workout picked to compare with stays when another one comes, and when the phone is turned`() {
        for (back in 1L..3) {
            aRun(at("18:00", back))
            route(at("18:00", back))
        }
        see(Route.Workout(at("18:00", 1)))
        fun picked() = nodes().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map(::words)
        tap("Comparar")
        val first = picked().single()
        val other = nodes().first { it.config.getOrNull(SemanticsProperties.Selected) == false }
        val chosen = words(other)
        assertNotEquals(first, chosen)
        tap(chosen)
        assertTrue("${picked()}", await { picked() == listOf(chosen) })
        sync {
            aRun(at("18:00", 4))
            route(at("18:00", 4))
        }
        assertTrue("the third one isn't there: ${texts()}", await { nodes().count { SemanticsProperties.Selected in it.config } == 3 })
        assertEquals(listOf(chosen), picked())
        rotate()
        assertTrue("${picked()}", await { picked() == listOf(chosen) })
    }

    @Test
    fun `a set has the pulse that the band sends later`() {
        val start = at("08:00")
        StrengthLogStore.change(app, start) { StrengthLog.add(it, "Supino", StrengthLog.Entry(8, 40.0, start + 300)) }
        see(Route.StrengthSession(start))
        assertSees("sem leitura de batimentos")
        sync { store.putMinutes(offset, listOf(MinuteSample(start + 240, heartRate = 128))) }
        assertSees("128 bpm")
        assertGone("sem leitura de batimentos")
    }

    @Test
    fun `nights are parted by the workouts that come later too`() {
        for (back in 0L..6) night(back, "23:00" to "06:00")
        strength(at("18:00", 3))
        see(Route.Sleep())
        tap("Comparar com outras noites")
        tap("Treinou no dia")
        assertSees("Com: 1 · Sem: 6")
        sync { strength(at("18:00", 1)) }
        assertSees("Com: 2 · Sem: 5")
    }

    @Test
    fun `what the phone keeps is counted again on Controle`() {
        night(1, "23:00" to "06:00")
        open(height = 6000, width = 384)
        go(Tab.BAND)
        tap("Conexão e dados")
        assertSees("Arquivos: 0 · sono: 1 · treinos: 0")
        sync { night(0, "23:00" to "06:00") }
        assertSees("Arquivos: 0 · sono: 2 · treinos: 0")
    }

    @Test
    fun `the last time that something was measured is the last one`() {
        see(Route.SettingsSub(SettingsPage.FIRMWARE_MAP))
        assertUnder("Passos", "Sem registro")
        sync { store.putMinutes(offset, listOf(MinuteSample(at("08:00"), steps = 90))) }
        assertUnder("Passos", "08:00")
    }

    @Test
    fun `what the app learned takes in the night that comes`() {
        for (back in 1L..8) night(back, "23:00" to "06:00")
        see(Route.SettingsSub(SettingsPage.GUIDANCE))
        assertUnder("Tempo de sono usual", "a partir de 7 dias")
        sync { night(0, "23:00" to "06:00") }
        assertUnder("Tempo de sono usual", "a partir de 8 dias")
    }

    @Test
    fun `the report has what came while it was being chosen`() {
        store.putMinutes(offset, listOf(MinuteSample(at("08:00", 1), steps = 8_000)))
        open(height = 7000, width = 384)
        tap("Todas")
        tap("Relatório de saúde em PDF")
        tap("Leituras diárias")
        assertTrue("${texts()}", await { nodes().any { "Revisar relatório" in words(it) && it.config.getOrNull(SemanticsProperties.Disabled) == null } })
        sync { store.putMinutes(offset, listOf(MinuteSample(at("08:00", 2), steps = 6_000))) }
        settle(1500)
        tap("Revisar relatório")
        assertSees("Revise antes de compartilhar")
        val report = texts().single { it.startsWith("Relatório de saúde em PDF\n") }
        val day = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.forLanguageTag("pt-BR")).format(LocalDate.now().minusDays(2))
        assertTrue(report, report.lines().any { it.startsWith("$day: ") && "Passos 6000" in it })
    }
}
