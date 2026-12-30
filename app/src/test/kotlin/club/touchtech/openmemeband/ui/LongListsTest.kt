package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.putCpap
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.health.putWorkout
import club.touchtech.openmemeband.health.recording
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** A long page makes its rows as they come into sight. Made all at once, a month of workouts held the list up while it scrolled. */
class LongListsTest : RealApp() {
    private val store get() = app.features.health.store
    private val zone = ZoneId.systemDefault()
    private val yesterday = LocalDate.now().minusDays(1)
    private val month = LocalDate.now().withDayOfMonth(1).minusMonths(1)
    private val runs = 60

    private fun startOf(run: Int) = month.plusDays(run / 3L).atTime(7 + run % 3 * 5, 0).atZone(zone).toEpochSecond()

    /** 5,0 km for the first of them, 5,1 for the next. */
    private fun lengthOf(run: Int) = "${5 + run / 10},${run % 10} km"

    /** Three runs a day in one month, and all that yesterday can show. */
    @Before
    fun days() {
        repeat(runs) { run ->
            val at = startOf(run)
            store.putWorkout(
                HealthStore.Workout(
                    start = at, end = at + 1_800, tz = 0, sport = 1, fileSubtype = 22, durationS = 1_800, distanceM = 5_000 + run * 100, kcal = 300, avgHr = 140,
                    maxHr = 160, minHr = 90, steps = 5_000, avgPaceS = 360, avgCadence = 168, ascentM = null, descentM = null, load = null, effect = null,
                ),
                null,
            )
        }
        val midnight = yesterday.atStartOfDay(zone)
        val from = midnight.toEpochSecond()
        val tz = midnight.offset.totalSeconds
        store.putMinutes(tz, (0 until 1_440 step 5).map { MinuteSample(from + it * 60L, steps = 25, distanceM = 20, activeKcal = 2, heartRate = 60 + it % 40, stress = 30, spo2 = 96) })
        store.putSummary(DailySummary(from, tz, steps = 7_200, restingHr = 55, avgStress = 30, avgSpo2 = 96), from + 86_000)
        val night = HealthStore.Sleep(from - 3_600, from + 25_200, tz, 120, 240, 90, 30, null, 52, null, nap = false)
        store.putSleep(night, SleepStage.entries.mapIndexed { i, stage -> HealthStore.Stage(night.start + i * 4_000, night.start + (i + 1) * 4_000, stage) }, "night")
        open(width = 384, height = 832)
    }

    private fun list() = nodes().single { SemanticsProperties.VerticalScrollAxisRange in it.config && SemanticsActions.ScrollBy in it.config }

    private fun scroll(dp: Int) {
        list().config[SemanticsActions.ScrollBy].action?.invoke(0f, dp * 2f)
        settle(600)
    }

    /** Goes down the page a bit at a time, with a [look] at each stop. */
    private fun down(look: () -> Unit) {
        look()
        while (list().config[SemanticsProperties.VerticalScrollAxisRange].let { it.value() < it.maxValue() }) {
            scroll(160)
            look()
        }
    }

    /** Goes through the page: its rows come in the order of [all], with no more than a few [made] at once. */
    private fun <T> assertMadeAFewAtATime(all: List<T>, made: () -> List<T>) {
        val seen = LinkedHashSet<T>()
        var most = 0
        down { made().let { seen += it; most = maxOf(most, it.size) } }
        assertEquals(all, seen.toList())
        assertTrue("$most rows made at once", most <= 24)
    }

    /** The lengths of the runs that the page has made: those in sight, the next, and a few of the last ones, kept to be used again. */
    private fun runsMade() = texts().filter { it.startsWith("Corrida ao ar livre") }.map { it.substringAfterLast(" bpm ").removeSuffix(" Recorde") }

    private fun showYesterday() {
        ViewModelProvider(activity)[HealthViewModel::class.java].showDay(yesterday)
        assertSees("7.200 passos")
        waitForReaders()
    }

    /** The texts on the screen, each with where it is. */
    private fun shown() = nodes().filter { words(it).isNotBlank() && it.layoutInfo.isPlaced && it.boundsInWindow.height > 0 }.map { "${words(it)} at ${it.positionInWindow.y}" }

    private fun assertSamePlaceAfter(route: Route) {
        val before = shown()
        go(route)
        assertNotEquals(before, shown())
        back()
        await { shown() == before }
        assertEquals(before, shown())
    }

    @Test
    fun `a month of workouts`() {
        go(Tab.WORKOUTS)
        assertSees("Corrida ao ar livre")
        assertMadeAFewAtATime((runs - 1 downTo 0).map(::lengthOf), ::runsMade)
    }

    @Test
    fun `a month of workouts, after a look at one of them`() {
        go(Tab.WORKOUTS)
        assertSees("Corrida ao ar livre")
        scroll(1_500)
        assertSamePlaceAfter(Route.Workout(startOf(40)))
    }

    private fun nightOf(place: Int) = LocalDate.now().minusDays(place + 2L)

    /** Each used for a minute more than the one after it, which tells them apart. */
    private fun fourMonthsOfTheCpap() = 120.also { nights -> store.putCpap((0 until nights).map { CpapNight(nightOf(it), usageMinutes = 300 + it, ahi = 1.0) }) }

    @Test
    fun `four months of nights of the CPAP`() {
        val nights = fourMonthsOfTheCpap()
        go(Route.Cpap)
        assertSees("Últimos 30 dias")
        assertMadeAFewAtATime((300 until 300 + nights).map { "${it / 60}h ${"%02d".format(it % 60)}m" }) {
            texts().filter { it.startsWith("Noite de ") && it.endsWith(" por hora") }.map { Regex("\\dh \\d\\dm").find(it)!!.value }
        }
    }

    @Test
    fun `four months of nights of the CPAP, after a look at one of them`() {
        fourMonthsOfTheCpap()
        go(Route.Cpap)
        assertSees("Últimos 30 dias")
        scroll(3_000)
        assertSamePlaceAfter(Route.CpapNight(nightOf(30)))
    }

    /** Four a day, each higher by one than the one after it, which tells them apart. */
    private fun aMonthOfPressures() = 120.also { count ->
        val readings = (0 until count).map { PressureReading(LocalDate.now().minusDays(1 + it / 4L).atTime(20 - it % 4 * 4, 0), 100 + it, 80, 60, moved = false, irregular = false, cuffWell = true, wristWell = true) }
        store.putOmron(readings.reversed().mapIndexed { place, it -> OmronRecord(place, byteArrayOf(1), it) }, OmronOwner("5f1c09aa", 0), zone)
    }

    @Test
    fun `a month of measurements of the blood pressure`() {
        val pressures = aMonthOfPressures()
        go(Route.Omron(OmronModel.PRESSURE))
        assertSees("Ao longo do tempo")
        assertMadeAFewAtATime((100 until 100 + pressures).map { "$it/80 mmHg" }) { texts().mapNotNull { Regex("\\d+/80 mmHg$").find(it)?.value } }
    }

    @Test
    fun `a month of measurements beside their average`() {
        val pressures = aMonthOfPressures()
        go(Route.OtherAppMetric("pressure"))
        tap("90 dias")
        repeat((pressures - 1) / 30) {
            down {}
            tap("Mostrar mais")
        }
        scroll(-100_000)
        // A row has its hour before the figure that it ends in. The cards over the rows have figures too.
        assertMadeAFewAtATime((100 until 100 + pressures).map { "$it/80 mmHg" }) { texts().mapNotNull { Regex("\\d\\d:00 .*?(\\d+/80 mmHg)$").find(it)?.groupValues?.get(1) } }
    }

    @Test
    fun `four months of weighings beside their trend`() {
        val days = 120
        // Each heavier by a tenth of a kilo than the one after it, which tells them apart.
        val readings = (0 until days).map { BodyReading(LocalDate.now().minusDays(1L + it).atTime(7, 0), 80 + it / 10.0, 30.0, null, null, null, null, number = it) }
        store.putOmron(readings.reversed().mapIndexed { place, it -> OmronRecord(place, byteArrayOf(1), it) }, OmronOwner("5f1c09aa", 0), zone)
        go(Route.OtherAppMetric("weight"))
        tap("1 ano")
        repeat((days - 1) / 30) {
            down {}
            tap("Mostrar mais")
        }
        scroll(-100_000)
        val row = Regex("07:00.*?(\\d+,\\d kg)$")
        assertMadeAFewAtATime((0 until days).map { "${80 + it / 10},${it % 10} kg" }) { texts().mapNotNull { row.find(it)?.groupValues?.get(1) } }
    }

    private fun sessionOf(place: Int) = LocalDate.now().minusDays(place + 1L).atTime(18, 0).atZone(zone).toEpochSecond()

    /** Each with a kilogram more than the one after it, which tells them apart. */
    private fun fourMonthsOfStrength() = 120.also { sessions -> repeat(sessions) { app.putSession(sessionOf(it), "Supino" to "1x${40 + it}") } }

    @Test
    fun `four months of strength sessions`() {
        val sessions = fourMonthsOfStrength()
        go(Route.StrengthLog)
        assertSees("Evolução e recordes")
        assertMadeAFewAtATime((40 until 40 + sessions).map { "$it kg no total" }) { texts().mapNotNull { Regex("\\d+ kg no total").find(it)?.value } }
    }

    @Test
    fun `four months of strength sessions, after a look at one of them`() {
        fourMonthsOfStrength()
        go(Route.StrengthLog)
        assertSees("Evolução e recordes")
        scroll(3_000)
        assertSamePlaceAfter(Route.StrengthSession(sessionOf(40)))
    }

    /** Each asleep a minute later than the one after it, which tells them apart. */
    private fun twoMonthsOfRecordings() = 60.also { nights ->
        repeat(nights) {
            val asleep = LocalDate.now().minusDays(it + 2L).atTime(23, it).atZone(zone).toEpochSecond()
            RecordingStore.keep(app, recording(asleep - 600, awake = asleep + 7 * 3_600), now = asleep + 8 * 3_600)
        }
    }

    @Test
    fun `two months of recorded nights`() {
        val nights = twoMonthsOfRecordings()
        go(Route.NightRecordings)
        assertSees("Exportar todas as noites")
        assertMadeAFewAtATime((0 until nights).map { "23:%02d".format(it) }) { texts().mapNotNull { Regex("23:\\d\\d(?= – )").find(it)?.value } }
    }

    @Test
    fun `two months of recorded nights, after a look at one of them`() {
        twoMonthsOfRecordings()
        go(Route.NightRecordings)
        assertSees("Exportar todas as noites")
        scroll(1_500)
        assertSamePlaceAfter(Route.NightRecording(RecordingStore.list(app)[25].key))
    }

    @Test
    fun `the cards of a day`() {
        showYesterday()
        // Sleep and steps say no figure of their own here: the line over them has the same one. The card of the steps is told by its chart of hours.
        val cards = listOf("Sono 23:00", "Frequência cardíaca", "Oxigênio no sangue", "Estresse", "Passos ", "Minutos ativos")
        val made = mutableListOf<List<String>>()
        down { made += cards.filter { card -> texts().any { it.startsWith(card) && "Aprendendo" !in it && (card != "Passos " || "00 06" in it) } } }
        assertEquals(cards, made.flatten().distinct())
        assertTrue("all at once: $made", made.first { it.isNotEmpty() }.size < cards.size)
    }

    @Test
    fun `the cards of a day, after a look at one of them`() {
        showYesterday()
        while (shown().none { it.startsWith("Estresse") }) scroll(160)
        assertSamePlaceAfter(Route.MetricDetail(Metric.STRESS, yesterday))
    }
}
