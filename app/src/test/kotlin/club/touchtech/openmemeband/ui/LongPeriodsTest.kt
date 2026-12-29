package club.touchtech.openmemeband.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.operations
import club.touchtech.openmemeband.health.putBreaths
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.discoveries.Measure
import club.touchtech.openmemeband.ui.discoveries.MeasureReader
import club.touchtech.openmemeband.ui.overview.HealthFacts
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.PeriodViewModel
import club.touchtech.openmemeband.ui.trends.SleepViewModel
import club.touchtech.openmemeband.ui.trends.TrendRange
import club.touchtech.openmemeband.ui.trends.TrendsViewModel
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A page of many days reads them all at once. One day after another, a quarter of them asked the database 800 times and kept the page waiting. */
class LongPeriodsTest : RealApp() {
    private val store get() = app.features.health.store
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()
    private val models = ViewModelStore()

    /** Half a year of days and nights; every other day the band gave no averages of its own. */
    @Before
    fun days() {
        for (back in 1L..190L) {
            val midnight = today.minusDays(back).atStartOfDay(zone)
            val from = midnight.toEpochSecond()
            val tz = midnight.offset.totalSeconds
            store.putMinutes(tz, (8..20).map { MinuteSample(from + it * 3_600, steps = 100, distanceM = 70, activeKcal = 4, heartRate = 60 + it, stress = 30, spo2 = 96) })
            val own = back % 2 == 0L
            store.putSummary(DailySummary(from, tz, steps = 1_400, restingHr = 55, avgStress = 30.takeIf { own }, avgSpo2 = 96.takeIf { own }), from + 80_000)
            val night = HealthStore.Sleep(from - 3_600, from + 25_200, tz, 120, 240, 90, 30, null, 52, null, nap = false)
            val stages = SleepStage.entries.mapIndexed { i, stage -> HealthStore.Stage(night.start + i * 4_000, night.start + (i + 1) * 4_000, stage) }
            store.putSleep(night, stages, "night$back")
            store.putBreaths(night.start, night.end, tz, 14.0, "night$back")
        }
        waitForReaders()
    }

    @After
    fun closeModels() = models.clear()

    private inline fun <reified T : ViewModel> model(): T = ViewModelProvider(models, ViewModelProvider.AndroidViewModelFactory(app))[T::class.java]

    /** How much is asked of the database until [page] has something to show. */
    private fun asked(page: Flow<Any?>): Long {
        val before = store.operations()
        var shown: Any? = null
        CoroutineScope(Dispatchers.Default).launch { shown = page.filterNotNull().first() }
        assertTrue("nothing to show", await { shown != null })
        return store.operations() - before
    }

    private fun assertNoMore(of: String, week: Long, longer: Long) =
        assertTrue("$of: a week asks $week operations, the longer stretch $longer", longer <= week + 8)

    @Test
    fun `a month of a measure asks as much as a week of it`() {
        val month = today.minusMonths(2).withDayOfMonth(1)
        val periods = model<PeriodViewModel>()
        assertNoMore("a measure", asked(periods.data(Period.WEEK, month)), asked(periods.data(Period.MONTH, month)))
    }

    @Test
    fun `a quarter of trends asks as much as a week of them`() {
        val trends = model<TrendsViewModel>()
        assertNoMore("trends", asked(trends.page(TrendRange.WEEK, 1, today)), asked(trends.page(TrendRange.QUARTER, 1, today)))
    }

    @Test
    fun `a month of nights asks as much as a week of them`() {
        val month = today.minusMonths(2).withDayOfMonth(1)
        val sleep = model<SleepViewModel>()
        assertNoMore("sleep", asked(sleep.period(Period.WEEK, month)), asked(sleep.period(Period.MONTH, month)))
    }

    /** The tab Health joins eight weeks of everything. Only the lowest pulse asks once for each night, whose minutes take as long to read all at once. */
    @Test
    fun `the health as a whole asks for its weeks at once`() {
        fun asked(day: LocalDate): Pair<Long, Int> {
            val before = store.operations()
            val known = HealthFacts.read(app, store, null, 180, day, zone).known
            return store.operations() - before to known.first { it.kind.key == "sleep" }.days.size
        }
        val (few, begun) = asked(today.minusDays(170))
        // Not today, which asks how much of the last workout is still to recover from.
        val (many, whole) = asked(today.minusDays(2))
        assertEquals("nights", listOf(21, 56), listOf(begun, whole))
        assertNoMore("the health as a whole", few, many - 2 * (whole - begun))
    }

    @Test
    fun `a year of a measure takes a few questions`() {
        for (measure in listOf(Measure.STRESS, Measure.MOVES)) {
            val reader = MeasureReader(app, store, null, today, zone)
            val before = store.operations()
            assertTrue("$measure has nothing", reader[measure].size > 100)
            val asked = store.operations() - before
            assertTrue("$measure asked $asked operations", asked <= 8)
        }
    }
}
