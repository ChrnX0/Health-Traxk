package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.health.HealthStore.Summary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.ManualSample
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.NightMotion
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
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
        RuntimeEnvironment.getApplication().run {
            deleteDatabase("health.db")
            filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        }
        SleepAdjustmentsStore.forgetCache()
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
                        spo2 = random.maybe(0.3) { random.nextInt(85, 100) },
                        stress = random.maybe(0.4) { random.nextInt(2) * random.nextInt(100) },
                        bodyEnergy = random.maybe(0.2) { random.nextInt(101) },
                    )
                })
            }
            if (random.nextInt(4) == 0) store.putManual(List(random.nextInt(1, 6)) {
                ManualSample(from + random.nextLong(to - from), ManualKind.entries.random(random), random.nextInt(40, 160))
            })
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

    /**
     * Four weeks of nights as a phone can have them: missing, in two stretches, with a nap, brought in from another app, with or without
     * stages, movement and breathing, as this version keeps them or as older ones did, and with the times the user gave them.
     */
    private fun drawNights(random: Random, zone: ZoneId) {
        for (day in days) {
            val midnight = day.atStartOfDay(zone).toEpochSecond()
            fun sleep(start: Long, seconds: Long, nap: Boolean = false) {
                val end = start + seconds
                val file = if (random.nextInt(8) == 0) HealthStore.IMPORT_FILE else "$start"
                val stages = generateSequence(start) { it + random.nextLong(600, 5_400) }.takeWhile { it < end }.toList().plus(end)
                    .zipWithNext { a, b -> HealthStore.Stage(a, b, SleepStage.entries.random(random)) }.filter { random.nextInt(6) > 0 }
                val minutes = List(4) { random.maybe(0.9) { random.nextInt(200) } }
                store.putSleep(
                    HealthStore.Sleep(start, end, 0, minutes[0], minutes[1], minutes[2], minutes[3], null, random.maybe(0.7) { 55 }, null, nap),
                    if (nap || random.nextInt(5) == 0) emptyList() else stages, file,
                )
                val average = random.nextDouble(11.0, 18.0)
                when (random.nextInt(4)) {
                    0, 1 -> store.putBreaths(start - random.nextLong(900), end - random.nextLong(seconds / 2), 0, average, file)
                    2 -> store.putOldBreathing(start, end, average, file)
                }
                if (random.nextInt(4) == 0) SleepAdjustmentsStore.save(store.context, start, end, start + random.nextLong(-3_600, 3_600), end - random.nextLong(-1_800, 1_800))
            }
            if (random.nextInt(5) > 0) {
                val bed = midnight - random.nextLong(7_200)
                val seconds = random.nextLong(10_800, 25_200)
                sleep(bed, seconds)
                if (random.nextInt(3) == 0) sleep(bed + seconds + random.nextLong(600, 14_400), random.nextLong(3_600, 10_800))
            }
            if (random.nextInt(3) == 0) sleep(midnight + 50_400 + random.nextLong(7_200), random.nextLong(1_200, 5_400), nap = random.nextInt(4) > 0)
        }
    }

    private fun drawn(draw: (Random, ZoneId) -> Unit = ::draw, check: (String, ZoneId) -> Unit) {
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

    /** What [day] adds up to, from each of its minutes and of the readings taken by hand. */
    private fun totalsAlone(day: LocalDate, zone: ZoneId): HealthStore.Aggregate {
        val (from, to) = LocalDayWindow.bounds(day, zone)
        val minutes = store.minutes(from, to)
        val hand = store.manual(from, to)
        fun sum(of: (HealthStore.Minute) -> Int?) = minutes.mapNotNull(of).takeIf { it.isNotEmpty() }?.sum()
        fun readings(kind: ManualKind, of: (HealthStore.Minute) -> Int?) = minutes.mapNotNull(of) + hand.filter { it.kind == kind }.map { it.value }
        fun List<Int>.mean() = takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() }
        val hr = readings(ManualKind.HEART_RATE) { it.hr }
        val stress = readings(ManualKind.STRESS) { it.stress }
        val spo2 = readings(ManualKind.SPO2) { it.spo2 }
        val energy = minutes.mapNotNull { it.energy }
        return HealthStore.Aggregate(
            sum { it.steps }, sum { it.activeKcal }, DailyTotals.kcalFloor(minutes.map { it.activeKcal }), sum { it.distance }, hr.mean(), stress.mean(), spo2.mean(),
            minHr = hr.minOrNull(), maxHr = hr.maxOrNull(), minSpo2 = spo2.minOrNull(), minEnergy = energy.minOrNull(), maxEnergy = energy.maxOrNull(),
        )
    }

    @Test
    fun `what many days add up to is what each adds up to alone`() = drawn { which, zone ->
        val around = (listOf(first.minusDays(1)) + days + last.plusDays(1)).shuffled(Random(2))
        val alone = around.map { totalsAlone(it, zone) }
        assertEquals(which, alone, store.aggregates(around, zone))
        assertEquals(which, alone, around.map { day -> LocalDayWindow.bounds(day, zone).let { (from, to) -> store.aggregate(from, to) } })
    }

    /** The average stress of each quarter of an hour on [day], by the hour of the clock, from its minutes. */
    private fun stressAlone(day: LocalDate, zone: ZoneId): Map<Int, List<Double>> {
        val (from, to) = LocalDayWindow.bounds(day, zone)
        return store.minutes(from, to).filter { it.stress != null }.groupBy { it.time / 900 }.entries
            .groupBy({ (quarter, _) -> Instant.ofEpochSecond(quarter * 900).atZone(zone).hour }) { (_, read) -> read.mapNotNull { it.stress }.average() }
    }

    @Test
    fun `the stress of each quarter of an hour of many days is that of its own minutes, asked for once`() = drawn { which, zone ->
        val alone = days.associateWith { stressAlone(it, zone) }.filterValues { it.isNotEmpty() }
        assertTrue("$which has nothing", alone.isNotEmpty())
        assertFew(2, "the stress of four weeks") { assertEquals(which, alone, store.quartersOfStress(first, last, zone)) }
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

    // --- each night is what it is alone ---

    private fun nights(zone: ZoneId) = store.sleeps(0, Long.MAX_VALUE).byDay(zone)

    /** The stages kept of [sleep], between the times it has now. */
    private fun stagesAlone(sleep: HealthStore.Sleep) =
        store.readableDatabase.rawQuery("SELECT start, end_ts, stage FROM sleep_stages WHERE session = ${sleep.recordedStart} ORDER BY start", null)
            .use { c -> c.map { HealthStore.Stage(maxOf(it.getLong(0), sleep.start), minOf(it.getLong(1), sleep.end), SleepStage.entries[it.getInt(2)]) } }
            .filter { it.start < it.end }

    @Test
    fun `the stages of many nights are those of each alone`() {
        val seen = mutableSetOf<String>()
        drawn(::drawNights) { which, zone ->
            val nights = nights(zone)
            val sleeps = nights.flatMap { it.extras + it.main }.shuffled(Random(3))
            if (sleeps.any { it.recorded != null }) seen += "corrected"
            if (nights.any { it.stretches.size > 1 }) seen += "in two stretches"
            if (nights.any { it.main.nap }) seen += "only a nap"
            assertEquals(which, sleeps.associateWith(::stagesAlone), store.stages(sleeps))
            assertEquals(which, nights.associate { it.date to it.whole(::stagesAlone) }, store.whole(nights.shuffled(Random(4))))
        }
        assertEquals(setOf("corrected", "in two stretches", "only a nap"), seen)
    }

    @Test
    fun `the movement and the breathing of many nights are those of each alone`() = drawn(::drawNights) { which, zone ->
        val nights = nights(zone)
        val alone = nights.filter { !it.main.imported }.mapNotNull { day ->
            val told = day.stretches.mapNotNull { s -> store.motion(s.start, s.end).map { it.night }.reduceOrNull(NightMotion::plus) }.reduceOrNull(NightMotion::plus)
            told?.let { day.date to (it to NightMotion.quality(it.seconds, day.stretches.sumOf { s -> s.end - s.start })) }
        }.filter { (_, night) -> night.second.usable }.toMap()
        assertTrue(which, alone.size in 2 until nights.size)
        assertEquals(which, alone, store.nightMotions(nights.shuffled(Random(5))))
        val sleeps = nights.map { it.main }
        val breathing = store.breathing(sleeps.minOf { it.start }, sleeps.maxOf { it.end })
        assertEquals(which, sleeps.map { store.breathingFor(it.start, it.end) }, sleeps.map { breathing.over(it.start, it.end) })
    }

    // --- in a few questions ---

    @Test
    fun `weeks of days take a few questions`() {
        val zone = ZoneId.of("America/Sao_Paulo")
        draw(Random(3), zone)
        val (from, to) = first.atStartOfDay(zone).toEpochSecond() to last.atStartOfDay(zone).toEpochSecond()
        assertFew(6, "the steps of four weeks") { store.dailySteps(days, zone) }
        assertFew(6, "the summaries of four weeks") { store.summaries(from, to) }
        assertFew(2, "what four weeks add up to") { store.aggregates(days, zone) }
        assertFew(6, "the usual hours on foot") { StandingCalc.usual(store, last, zone, emptySet(), WorkCalendar(emptySet())) }
    }

    @Test
    fun `weeks of nights take a few questions`() {
        val zone = ZoneId.of("America/Sao_Paulo")
        drawNights(Random(3), zone)
        val nights = nights(zone)
        assertFew(2, "the stages of four weeks") { store.whole(nights) }
        // The movement of a night the user corrected is counted again, from the band's file of it.
        assertFew(2 + 2 * nights.flatMap { it.stretches }.count { it.recorded != null }, "the movement of four weeks") { store.nightMotions(nights) }
    }
}
