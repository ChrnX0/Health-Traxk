package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.health.HealthStore.Summary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Weeks of days read at once. Each must be what that day says read alone, whatever is stored of it, and all of them take a few
 * questions to the database, where one or two for each day kept a page waiting. JUnit 4, for Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthStoreDaysTest {
    private lateinit var store: HealthStore

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private fun startAgain() {
        close()
        open()
    }

    private val first = LocalDate.of(2026, 10, 20)
    private val last = first.plusDays(27)
    private val days = List(28) { first.plusDays(it.toLong()) }

    private fun assertFew(most: Int, what: String, work: () -> Unit) {
        val before = store.operations()
        work()
        val took = store.operations() - before
        assertTrue("$what took $took operations", took <= most)
    }

    // --- what is drawn ---

    private fun <T> Random.maybe(share: Double, value: () -> T): T? = if (nextDouble() < share) value() else null

    /** Where a day can have been recorded. */
    private val offsets = listOf(-12, -5, -3, 0, 9, 14).map { it * 3_600 } + (5 * 3_600 + 45 * 60)

    /**
     * Four weeks as a phone can have them: days with nothing, with only minutes or only a summary, recorded on a trip, of one band or two,
     * with a counter that started over, filled by an import or stored twice.
     */
    private fun draw(random: Random, zone: ZoneId) {
        for (day in days) {
            val (from, to) = LocalDayWindow.bounds(day, zone)
            val here = zone.rules.getOffset(Instant.ofEpochSecond(from)).totalSeconds
            if (random.nextInt(4) > 0) {
                val times = List(random.nextInt(1, 12)) { from + random.nextLong((to - from) / 60) * 60 }.distinct()
                store.putMinutes(here, times.map { time ->
                    MinuteSample(
                        time,
                        steps = random.maybe(0.7) { random.nextInt(3) * random.nextInt(900) },
                        distanceM = random.maybe(0.6) { random.nextInt(200) },
                        activeKcal = random.maybe(0.7) { random.nextInt(4) * random.nextInt(40) },
                        heartRate = random.maybe(0.6) { random.nextInt(2) * random.nextInt(50, 150) },
                    )
                })
            }
            if (random.nextInt(4) == 0) continue
            val tz = if (random.nextInt(4) > 0) here else offsets.random(random)
            val midnight = day.toEpochDay() * 86_400 - tz + random.nextInt(-1, 2) * 3_600
            fun copy() = DailySummary(
                midnight, tz, steps = random.maybe(0.8) { random.nextLong(9_000) }, activeKcal = random.maybe(0.8) { random.nextInt(600) },
                restingHr = random.maybe(0.7) { random.nextInt(45, 70) }, avgHr = random.maybe(0.5) { random.nextInt(55, 90) },
                standingMask = random.maybe(0.7) { random.nextInt(1 shl 24) }, trainingLoadDay = random.maybe(0.5) { random.nextInt(90) },
            )
            fun import() {
                val there = offsets.random(random)
                store.importBatch { it.day(day.toEpochDay() * 86_400 - there, there, List(13) { random.maybe(0.5) { random.nextInt(300) } }) }
            }
            if (random.nextInt(4) == 0) import()
            repeat(random.nextInt(1, 4)) { store.putSummary(copy(), midnight + random.nextLong(90_000), band = if (random.nextInt(3) > 0) 1 else 2) }
            if (random.nextInt(4) == 0) import()
            // Versions before the days had their own date could keep a second row of one.
            if (random.nextInt(5) == 0) {
                val other = offsets.random(random)
                val written = random.maybe(0.5) { midnight + random.nextLong(90_000) }
                store.writableDatabase.execSQL(
                    "INSERT OR IGNORE INTO summaries (ts, tz, steps, updated_at) VALUES (${day.toEpochDay() * 86_400 - other}, $other, 77, $written)",
                )
            }
        }
    }

    private fun drawn(check: (String, ZoneId) -> Unit) {
        val zones = listOf("America/Sao_Paulo", "Asia/Tokyo", "Pacific/Kiritimati", "Etc/GMT+12", "Asia/Kathmandu", "America/New_York")
        repeat(18) { seed ->
            val zone = ZoneId.of(zones[seed % zones.size])
            draw(Random(seed), zone)
            check("draw $seed in $zone", zone)
            startAgain()
        }
    }

    // --- each day is what it is alone ---

    /** A day's summary looked for the long way: of the rows dated that day, a band's before an import's, then the last written, then the latest. */
    private fun alone(day: LocalDate): Summary? = store.readableDatabase.rawQuery("SELECT ts, tz, updated_at FROM summaries", null).use { c ->
        c.map { Triple(it.getLong(0), it.getInt(1), if (it.isNull(2)) null else it.getLong(2)) }
    }.filter { (ts, tz) -> dayOf(ts, tz) == day }
        .sortedWith(compareBy({ it.third == null }, { -(it.third ?: 0) }, { -it.first }))
        .firstOrNull()?.let { (ts) -> store.summary(ts, ts + 1) }

    /** A day's steps from each of its minutes. */
    private fun stepsAlone(day: LocalDate, zone: ZoneId): Int? {
        val (from, to) = LocalDayWindow.bounds(day, zone)
        val minutes = store.minutes(from, to)
        fun sum(of: (HealthStore.Minute) -> Int?) = minutes.mapNotNull(of).takeIf { it.isNotEmpty() }?.sum()
        return DailyTotals.resolve(sum { it.steps }, sum { it.activeKcal }, DailyTotals.kcalFloor(minutes.map { it.activeKcal }), alone(day)?.toSummaryCounters()).steps
    }

    @Test
    fun `many days' steps are those of each day alone`() = drawn { which, zone ->
        val around = (listOf(first.minusDays(1)) + days + last.plusDays(1)).shuffled(Random(1))
        assertEquals(which, around.map { stepsAlone(it, zone) }, store.dailySteps(around, zone))
    }

    @Test
    fun `the summaries of a stretch are those of each of its days, once`() = drawn { which, zone ->
        val from = first.atStartOfDay(zone).toEpochSecond()
        val to = last.atStartOfDay(zone).toEpochSecond()
        val inside = store.readableDatabase.rawQuery("SELECT ts, tz FROM summaries WHERE ts >= $from AND ts < $to ORDER BY ts", null).use { c ->
            c.map { dayOf(it.getLong(0), it.getInt(1)) }
        }.distinct()
        assertEquals(which, inside.map { alone(it) }, store.summaries(from, to))
    }

    @Test
    fun `the half hours with the band on are those that have something in them`() = drawn { which, zone ->
        val start = first.atStartOfDay(zone).toEpochSecond()
        val random = Random(which.length)
        val whole = listOf(start to last.atStartOfDay(zone).toEpochSecond(), 0L to Long.MAX_VALUE, start to start)
        for ((from, to) in whole + List(20) { start + random.nextLong(2_000_000) to start + random.nextLong(2_000_000) }) {
            assertEquals("$which, from $from to $to", store.halfHours(from, to).map { it.first }, store.wornHalfHours(from, to))
        }
    }

    // --- in a few questions ---

    @Test
    fun `weeks of days take a few questions`() {
        val zone = ZoneId.of("America/Sao_Paulo")
        draw(Random(3), zone)
        val (from, to) = first.atStartOfDay(zone).toEpochSecond() to last.atStartOfDay(zone).toEpochSecond()
        assertFew(6, "the steps of four weeks") { store.dailySteps(days, zone) }
        assertFew(6, "the summaries of four weeks") { store.summaries(from, to) }
        assertFew(6, "the usual hours on foot") { StandingCalc.usual(store, last, zone) }
    }
}
