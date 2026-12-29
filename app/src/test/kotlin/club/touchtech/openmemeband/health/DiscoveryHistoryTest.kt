package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.SleepStageMinutes
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.ChangeDay
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.discovery.SleepConstancy
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What reaches the discoveries from the database, the diary and the firmware log. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class DiscoveryHistoryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val date = LocalDate.of(2026, 12, 10)
    private val day = date.toEpochDay()
    private lateinit var store: HealthStore

    @Before
    fun open() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        context.deleteDatabase("health.db")
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    private fun midnight(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()

    /** 23:00 to 07:00, woken up on [d]. */
    private fun sleep(d: LocalDate) = HealthStore.Sleep(midnight(d) - 3_600, midnight(d) + 25_200, -10_800, 60, 300, 90, 30, 80, 55, 96, false)

    private fun read(): NightHistory = DiscoveryHistory.read(context, store, date.minusDays(5), date, zone)

    @Test
    fun `a corrected night counts with its own times and the waking inside them`() {
        val night = sleep(date)
        fun awake(from: Long, to: Long) = HealthStore.Stage(night.start + from, night.start + to, SleepStage.AWAKE)
        store.putSleep(night, listOf(awake(0, 1_200), HealthStore.Stage(night.start + 1_200, night.start + 9_000, SleepStage.LIGHT), awake(9_000, 9_600)), "f")
        SleepAdjustmentsStore.save(context, night.start, night.end, night.start + 1_800, night.end)
        val h = read()
        val waking = Span(night.start + 9_000, night.start + 9_600)
        assertEquals(listOf(SleepConstancy.Sleep(night.start + 1_800, night.end, -10_800, awake = listOf(waking))), h.sleeps)
        assertEquals("ten light minutes fell outside", 440.0, h.readings.getValue(NightMetric.SLEEP_MINUTES).single().value, 0.0)
    }

    @Test
    fun `an empty store gives an empty history`() {
        val h = read()
        assertEquals(0, h.readings.values.sumOf { it.size })
        assertEquals(emptyList<ChangeDay.Marker>(), h.markers)
    }

    @Test
    fun `every signal lands on the waking day with its source`() {
        val night = sleep(date)
        val before = sleep(date.minusDays(1))
        store.putSleep(night, listOf(HealthStore.Stage(night.start + 600, night.start + 1_200, SleepStage.AWAKE)), "file")
        store.importBatch {
            it.sleep(before, emptyList())
            it.day(midnight(date.minusDays(1)), -10_800, List(13) { i -> if (i == 2) 52 else null })
        }
        store.putHrv(HealthStore.Hrv(night.start, night.end, -10_800, 44.5, 80, 70), "file")
        store.putBreaths(night.start, night.end, -10_800, 14.2, "file")
        store.putSummary(DailySummary(midnight(date), -12, restingHr = 58), midnight(date) + 40_000)
        val h = read()
        assertEquals(listOf(Reading(day - 1, 52.0, "import"), Reading(day, 58.0, "band")), h.readings[NightMetric.RESTING_HR])
        assertEquals(listOf(Reading(day, 44.5, "band")), h.readings[NightMetric.HRV])
        assertEquals(listOf(Reading(day, 14.2, "band")), h.readings[NightMetric.BREATHING])
        assertEquals(listOf(Reading(day - 1, 450.0, "import"), Reading(day, 450.0, "band")), h.readings[NightMetric.SLEEP_MINUTES])
        assertEquals(listOf(Reading(day - 1, 96.0, "import"), Reading(day, 96.0, "band")), h.readings[NightMetric.SPO2])
        assertEquals(listOf(Span(night.start + 600, night.start + 1_200)), h.sleeps.first { it.start == night.start }.awake)
    }

    @Test
    fun `each day tells only of what somebody was asked, and a mode of itself alone`() {
        val every = SleepDiaryStore.Factor.entries.map { it.key }
        SleepDiaryStore.save(context, day, SleepDiaryStore.Entry(3, 3, setOf("alcohol")))
        SleepDiaryStore.save(context, day - 1, SleepDiaryStore.Entry(3, 3))
        SleepDiaryStore.save(context, day - 40, SleepDiaryStore.Entry(3, 3))
        // Asked only how one woke up, nobody said that there was nothing.
        SleepDiaryStore.update(context, day - 2) { it.copy(energy = 3) }
        LifeModeStore.save(context, LifeModes.Period("trip", LifeMode.TRAVEL, day - 4, day - 4))
        // The quick card asks for the wine of another day, and not for the noise that nobody ever told of.
        SleepDiaryStore.save(context, day - 3, SleepDiaryStore.Entry(3, 3, setOf("own:vinho")))
        SleepDiaryStore.answer(context, day - 5) { it.copy(quality = 3) }
        val common = listOf("caffeine", "late_workout", "travel", "shift_work", "atypical")
        assertEquals(
            mapOf(
                day to every.associateWith { it == "alcohol" },
                day - 1 to every.associateWith { false },
                day - 3 to every.associateWith { false } + ("own:vinho" to true),
                day - 4 to mapOf("travel" to true),
                day - 5 to (common + "alcohol" + "own:vinho").associateWith { false },
            ),
            read().tags,
        )
    }

    @Test
    fun `a day told as out of the ordinary is known as one, by the diary or by a mode that was on`() {
        SleepDiaryStore.save(context, day - 1, SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        SleepDiaryStore.save(context, day - 2, SleepDiaryStore.Entry(3, 3, setOf(SleepDiaryStore.Factor.ALCOHOL.key)))
        LifeModeStore.save(context, LifeModes.Period("trip", LifeMode.TRAVEL, day - 5, day - 4))
        assertEquals(setOf(day - 1, day - 4, day - 5), read().unusual)
    }

    @Test
    fun `the pages of a night and the discoveries have the same usual sleep`() {
        for (back in 0L..45) {
            val s = sleep(date.minusDays(back))
            // Another length each night, so that one night more or less shows.
            store.putSleep(s.copy(lightMin = 200 + (back * 37 % 11).toInt() * 15), emptyList(), "night$back")
        }
        // A second stretch, a nap, and a week away from home.
        midnight(date.minusDays(3)).let { store.putSleep(HealthStore.Sleep(it + 28_800, it + 34_200, -10_800, 10, 60, 10, 5, 80, 55, 96, false), emptyList(), "again") }
        midnight(date.minusDays(4)).let { store.putSleep(HealthStore.Sleep(it + 50_400, it + 57_600, -10_800, 10, 90, 10, 5, 80, 55, 96, true), emptyList(), "nap") }
        for (back in 8L..14) SleepDiaryStore.save(context, day - back, SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.TRAVEL.key)))
        // With every day alike, and then with this one and the day after it off.
        val nights = listOf(emptySet(), setOf(date.dayOfWeek, date.dayOfWeek + 1)).map { free ->
            WorkWeekStore.change(context) { free }
            val history = DiscoveryHistory.read(context, store, date.minusDays(60), date, zone).usual(NightMetric.SLEEP_MINUTES, day)!!
            val pages = store.sleeps(0, Long.MAX_VALUE).byDay(zone).usualSleep(date, unusualDays(context), DaysOffStore.calendar(context))!!
            assertEquals(listOf(history.typical, history.low, history.high, history.of), listOf(pages.typical, pages.low, pages.high, pages.of))
            history.typical.nights
        }
        assertEquals("42 days but for the seven away, and of those the ones before a day off", listOf(35, 10), nights)
    }

    /** A report says why each of these days is held against nothing, in the words of the diary. */
    @Test
    fun `every day that doesn't count as usual has its reason`() {
        val factors = SleepDiaryStore.Factor.entries
        factors.forEachIndexed { back, factor -> SleepDiaryStore.save(context, day - back, SleepDiaryStore.Entry(factors = setOf(factor.key))) }
        LifeMode.entries.forEachIndexed { n, mode -> (day - 40 - 2 * n).let { LifeModeStore.save(context, LifeModes.Period(mode.name, mode, it, it)) } }
        val why = whyUnusual(context)
        assertEquals(unusualDays(context), why.keys)
        assertEquals("the diary's days and those of the modes", SleepDiaryStore.ATYPICAL_KEYS.size + LifeMode.entries.size, why.size)
        assertEquals(emptyMap<Long, Set<String>>(), why.filterValues { keys -> keys.isEmpty() || keys.any { key -> factors.none { it.key == key } } })
    }

    @Test
    fun `the page of a night and Hoje hold its stages against the same usual`() {
        for (back in 0L..60) {
            val s = sleep(date.minusDays(back))
            // None like the one before, so that one night more or less shows; and two days ago only a nap.
            val night = if (back == 2L) s.copy(start = s.start + 57_600, end = s.start + 63_000, nap = true) else s
            store.putSleep(
                night.copy(deepMin = 50 + (back * 13 % 31).toInt(), lightMin = 200 + (back * 37 % 11).toInt() * 15, remMin = 70 + (back * 17 % 41).toInt(), awakeMin = 15 + (back * 7 % 23).toInt()),
                emptyList(), "night$back",
            )
        }
        // An hour up, and then a second stretch.
        midnight(date.minusDays(3)).let { store.putSleep(HealthStore.Sleep(it + 28_800, it + 34_200, -10_800, 10, 60, 11, 5, 80, 55, 96, false), emptyList(), "again") }
        for (back in 8L..14) SleepDiaryStore.save(context, day - back, SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.TRAVEL.key)))
        val history = DiscoveryHistory.read(context, store, date.minusDays(60), date, zone)
        val pages = store.sleeps(0, Long.MAX_VALUE).byDay(zone)
        for (back in 0L..14) {
            val page = pages.stagesOf(pages.first { it.date == date.minusDays(back) }, unusualDays(context))
            assertEquals("$back days ago", history.stagesOf(day - back), page)
            assertEquals("$back days ago", if (back == 2L) null else 4, page?.usual?.size)
        }
        assertEquals("both stretches, and the hour up between them", SleepStageMinutes(68, 275, 91, 101), history.stagesOf(day - 3)!!.minutes)
    }

    @Test
    fun `the nights behind what is usual are read once for a whole screen, and again when anything of them changes`() {
        fun usual() = DiscoveryHistory.upTo(context, store, date, zone)
        store.putSleep(sleep(date), emptyList(), "f")
        assertEquals(1, usual().sleeps.size)
        val asked = store.operations()
        assertEquals("the same for all that ask", usual(), usual())
        assertEquals("and only the first of them goes to the database", asked, store.operations())

        store.putSleep(sleep(date.minusDays(1)), emptyList(), "g")
        store.notifyChanged()
        assertEquals("a night came in", 2, usual().sleeps.size)
        SleepDiaryStore.save(context, day - 1, SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        assertEquals("the user was ill", setOf(day - 1), usual().unusual)
        LifeModeStore.save(context, LifeModes.Period("trip", LifeMode.TRAVEL, day - 5, day - 4))
        assertEquals("and away", setOf(day - 1, day - 4, day - 5), usual().unusual)
        assertEquals("a Thursday", DayKind.WORK, usual().calendar!!.kind(date))
        DaysOffStore.save(context, DaysOffStore.Own("off", "", MarkedDays(date, date, works = false, everyYear = false)))
        assertEquals("off, as the user marked", DayKind.OFF, usual().calendar!!.kind(date))
        val noon = (midnight(date) + 43_200) * 1000
        FirmwareAnswersStore.record(context, "band", "3.2.7", mapOf("a" to true), noon - 3 * 86_400_000L)
        FirmwareAnswersStore.record(context, "band", "3.2.8", mapOf("a" to true), noon)
        assertEquals("the band was updated", listOf(ChangeDay.Marker(day - 3, ChangeDay.Cause.FIRMWARE)), usual().markers)
        assertEquals("another day has its own", 1, DiscoveryHistory.upTo(context, store, date.minusDays(2), zone).sleeps.size)
    }

    @Test
    fun `a whole month has the usual of each of its days as the page of that day has it`() {
        val chance = Random(4)
        for (back in 0L..80) store.putSleep(sleep(date.minusDays(back)).copy(lightMin = 200 + chance.nextInt(160)), emptyList(), "night$back")
        fun NightHistory.told(back: Long) = usual(NightMetric.SLEEP_MINUTES, day - back)!!.let { listOf(it.typical, it.low, it.high) }
        // The last day is asked for right before the month that ends on it: what is kept of the one is not taken for the other.
        val alone = (29L downTo 0).map { back -> DiscoveryHistory.upTo(context, store, date.minusDays(back), zone).told(back) }
        val month = DiscoveryHistory.upTo(context, store, date, zone, first = date.minusDays(29))
        assertEquals(alone, (29L downTo 0).map { back -> month.told(back) })
    }

    @Test
    fun `an older firmware marks the day it last answered`() {
        val noon = (midnight(date) + 43_200) * 1000
        FirmwareAnswersStore.record(context, "band", "3.2.7", mapOf("a" to true), noon - 3 * 86_400_000L)
        assertEquals(emptyList<ChangeDay.Marker>(), read().markers)
        FirmwareAnswersStore.record(context, "band", "3.2.8", mapOf("a" to true), noon)
        assertEquals(listOf(ChangeDay.Marker(day - 3, ChangeDay.Cause.FIRMWARE)), read().markers)
    }
}
