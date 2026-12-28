package club.touchtech.openmemeband.protocol.mifitness

import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.SleepOverlap
import club.touchtech.openmemeband.protocol.activity.SleepSession
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.Category
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.CategoryCount
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.DayField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MiFitnessImportAuditTest {
    private class FakeLookup(
        private val minutes: Map<Long, Int> = emptyMap(),
        private val summaries: Map<Long, Int> = emptyMap(),
        private val manual: Set<Pair<Long, Int>> = emptySet(),
        private val vo2: Set<Long> = emptySet(),
        private val workouts: List<Pair<Long, Long>> = emptyList(),
        private val sleeps: Map<SleepOverlap.Session, Boolean> = emptyMap(),
        private val minuteCounts: Map<Long, MiFitnessImportAudit.Counts> = emptyMap(),
        private val summaryCounts: Map<Long, MiFitnessImportAudit.Counts> = emptyMap(),
        private val deleted: List<Pair<Long, Long>> = emptyList(),
    ) : MiFitnessImportAudit.ExistingLookup {
        override fun minuteFieldMask(time: Long): Int = minutes[time] ?: 0
        override fun summaryFieldMask(dayStart: Long): Int = summaries[dayStart] ?: 0
        override fun minuteCounts(time: Long) = minuteCounts[time] ?: MiFitnessImportAudit.Counts()
        override fun summaryCounts(dayStart: Long) = summaryCounts[dayStart] ?: MiFitnessImportAudit.Counts()
        override fun hasManual(time: Long, kindOrdinal: Int): Boolean = (time to kindOrdinal) in manual
        override fun hasVo2Max(time: Long): Boolean = time in vo2
        override fun hasOverlappingWorkout(start: Long, end: Long): Boolean =
            workouts.any { it.first < end && it.second > start }
        override fun sleeps() = sleeps
        override fun isDeletedWorkout(start: Long, end: Long): Boolean = deleted.any { it.first < end && it.second > start }
        override fun isDeletedSleep(start: Long, end: Long): Boolean = isDeletedWorkout(start, end)
    }

    /** A night that the band sent. */
    private fun band(start: Long, end: Long) = SleepOverlap.Session(start, end, rank = 1, staged = true)

    @Test
    fun `a larger count than the stored one is worth importing`() {
        val steps = MiFitnessImportAudit.MINUTE_STEPS
        val existing = FakeLookup(
            minutes = mapOf(60L to steps, 120L to steps),
            summaries = mapOf(0L to DayField.STEPS.bit),
            minuteCounts = mapOf(60L to MiFitnessImportAudit.Counts(steps = 40), 120L to MiFitnessImportAudit.Counts(steps = 90)),
            summaryCounts = mapOf(0L to MiFitnessImportAudit.Counts(steps = 1_200)),
        )
        val acc = MiFitnessImportAudit.Accumulator(existing) { it }
        acc.inspect(ExportRecord.Minute(time = 60L, steps = 41))
        acc.inspect(ExportRecord.Minute(time = 60L, steps = 41)) // the same again
        acc.inspect(ExportRecord.Minute(time = 120L, steps = 90))
        acc.inspect(ExportRecord.Daily(dayAnchor = 0L, steps = 8_412))
        acc.inspect(ExportRecord.Daily(dayAnchor = 0L, steps = 900))
        acc.inspect(ExportRecord.Daily(dayAnchor = 0L, steps = 8_412)) // the same again

        val counts = acc.build(MiFitnessExport.Stats()).categories.associate { it.category to (it.pending to it.duplicate) }
        assertEquals(
            mapOf(MiFitnessImportAudit.Category.MINUTES to (1 to 2), MiFitnessImportAudit.Category.DAILY_SUMMARIES to (1 to 2)),
            counts,
        )
    }

    private fun sleep(start: Long, end: Long, score: Int? = null): ExportRecord.Sleep =
        ExportRecord.Sleep(
            session = SleepSession(
                start = start,
                end = end,
                zoneOffsetSeconds = -10_800,
                source = MiFitnessExport.SLEEP_SOURCE,
                nap = false,
                segments = emptyList(),
                score = score,
            ),
            zoneKnown = true,
        )

    @Test
    fun `classifies pending, duplicates, order-independent sleep scores, and incompatible rows`() {
        val existing = FakeLookup(
            minutes = mapOf(1_000L to MiFitnessImportAudit.MINUTE_STEPS),
            summaries = mapOf(0L to DayField.STEPS.bit),
            manual = setOf(2_000L to ManualKind.SPO2.ordinal),
            vo2 = setOf(3_000L),
            workouts = listOf(5_000L to 5_600L),
            sleeps = mapOf(band(10_000L, 20_000L) to true, band(30_000L, 35_000L) to false),
        )
        val acc = MiFitnessImportAudit.Accumulator(existing) { anchor -> (anchor / 86_400L) * 86_400L }
        acc.recordTableFound()
        acc.recordTableFound()
        acc.recordIgnoredFile()

        // Sleep scores seen BEFORE the sleep row itself.
        acc.inspect(ExportRecord.SleepScore(bedtime = 40_000L, score = 84)) // matches pending sleep below
        acc.inspect(ExportRecord.SleepScore(bedtime = 10_000L, score = 77)) // DB already has score -> duplicate
        acc.inspect(ExportRecord.SleepScore(bedtime = 30_000L, score = 81)) // DB sleep has null score -> pending
        acc.inspect(ExportRecord.SleepScore(bedtime = 99_000L, score = 70)) // unmatched -> incompatible

        // Minutes: same field duplicate, new field on same minute pending, exact repeat pending -> duplicate, empty -> incompatible
        acc.inspect(ExportRecord.Minute(time = 1_000L, steps = 50)) // duplicate (steps already in DB)
        acc.inspect(ExportRecord.Minute(time = 1_000L, heartRate = 68)) // pending (adds HR)
        acc.inspect(ExportRecord.Minute(time = 1_000L, heartRate = 70)) // duplicate (HR already queued)
        acc.inspect(ExportRecord.Minute(time = 1_060L)) // empty -> incompatible

        // Daily summaries: duplicate steps, new HR fills missing field -> pending, empty -> incompatible
        acc.inspect(ExportRecord.Daily(dayAnchor = 100L, steps = 5000)) // duplicate
        acc.inspect(ExportRecord.Daily(dayAnchor = 200L, restingHr = 55)) // pending
        acc.inspect(ExportRecord.Daily(dayAnchor = 300L)) // empty -> incompatible

        // Manual & VO2
        acc.inspect(ExportRecord.Manual(time = 2_000L, kind = ManualKind.SPO2, value = 97)) // duplicate
        acc.inspect(ExportRecord.Manual(time = 2_000L, kind = ManualKind.HEART_RATE, value = 65)) // pending
        acc.inspect(ExportRecord.Vo2Max(time = 3_000L, value = 45, level = 2)) // duplicate
        acc.inspect(ExportRecord.Vo2Max(time = 3_500L, value = 46, level = 2)) // pending

        // Workouts: overlapping DB -> duplicate, new -> pending, overlapping new -> duplicate
        acc.inspect(ExportRecord.Workout(5_200L, 5_800L, -10_800, 1, 1, 600, 1000, 100, 140, 160, 120, 1000, 360, 160, 10, 10, 20, 2.1))
        acc.inspect(ExportRecord.Workout(6_000L, 6_600L, -10_800, 1, 1, 600, 1000, 100, 140, 160, 120, 1000, 360, 160, 10, 10, 20, 2.1))
        acc.inspect(ExportRecord.Workout(6_500L, 7_000L, -10_800, 1, 1, 500, 900, 90, 140, 160, 120, 900, 360, 160, 10, 10, 20, 2.0))

        // Sleep: covered by DB -> duplicate, new unscored (matches score 40_000L) -> pending, duplicate overlap -> duplicate
        acc.inspect(sleep(12_000L, 18_000L)) // overlaps DB 10_000..20_000 -> duplicate
        acc.inspect(sleep(40_000L, 65_000L, score = null)) // pending
        acc.inspect(sleep(41_000L, 60_000L, score = 80)) // overlaps pending 40_000..65_000 -> duplicate

        val stats = MiFitnessExport.Stats().apply {
            rows = 25
            badRows = 2
            dropped = 1
            unknownKeys["extra/foo"] = 3
        }
        val report = acc.build(stats)

        assertEquals(2, report.tablesFound)
        assertEquals(1, report.ignoredFiles)
        assertEquals(25, report.totalRows)
        assertTrue(report.hasPending)

        // Pending: 1 minute + 1 summary + 1 manual + 1 vo2 + 1 workout + 1 sleep + 2 sleep scores = 8
        assertEquals(8, report.pendingRecords)
        // Duplicates: 2 minutes + 1 summary + 1 manual + 1 vo2 + 2 workouts + 2 sleeps + 1 sleep score = 10
        assertEquals(10, report.duplicateRecords)
        assertEquals(18, report.validRecords)
        // Incompatible: 2 badRows + 1 dropped + 3 unknown + 2 empty (minute+daily) + 1 unmatched score = 9
        assertEquals(9, report.incompatibleRecords)
        assertEquals(mapOf("extra/foo" to 3), report.unknownKeyCounts)

        val byCat = report.categories.associateBy { it.category }
        assertEquals(MiFitnessImportAudit.CategoryCount(MiFitnessImportAudit.Category.MINUTES, pending = 1, duplicate = 2), byCat[MiFitnessImportAudit.Category.MINUTES])
        assertEquals(MiFitnessImportAudit.CategoryCount(MiFitnessImportAudit.Category.SLEEP_SCORES, pending = 2, duplicate = 1), byCat[MiFitnessImportAudit.Category.SLEEP_SCORES])
    }

    @Test
    fun `a year of minutes takes little memory, whatever the order of its rows`() {
        fun used(): Long {
            repeat(3) { System.gc() }
            return Runtime.getRuntime().run { totalMemory() - freeMemory() }
        }
        val acc = MiFitnessImportAudit.Accumulator(FakeLookup()) { it }
        val year = 525_600
        val before = used()
        // All of one kind, then all of another, and the first again, as a file ordered by kind and saved twice.
        repeat(year) { acc.inspect(ExportRecord.Minute(it * 60L, heartRate = 60)) }
        repeat(year) { acc.inspect(ExportRecord.Minute(it * 60L, steps = it % 90 + 1, distanceM = it % 70, kcal = it % 7)) }
        repeat(year) { acc.inspect(ExportRecord.Minute(it * 60L, heartRate = 61)) }
        repeat(year) { acc.inspect(ExportRecord.Minute(it * 60L, steps = it % 90 + 1 + it % 2)) }
        val kept = (used() - before) / 1_000_000
        // Every heart rate and every count is new once, and half of the counts are larger the second time.
        val minutes = acc.build(MiFitnessExport.Stats()).categories.single()
        assertEquals(2 * year + year / 2, minutes.pending)
        assertEquals(year + year / 2, minutes.duplicate)
        assertTrue(kept < 20, "a year of minutes kept $kept MB")
    }

    /** Neither new nor in the app: it was, until somebody took it out. */
    @Test
    fun `what was deleted here is left out`() {
        val acc = MiFitnessImportAudit.Accumulator(FakeLookup(sleeps = mapOf(band(50_000L, 60_000L) to false), deleted = listOf(6_000L to 6_600L, 40_000L to 65_000L))) { it }
        acc.inspect(ExportRecord.Workout(6_000L, 6_600L, -10_800, 1, 1, 600, 1000, 100, 140, 160, 120, 1000, 360, 160, 10, 10, 20, 2.1))
        acc.inspect(sleep(41_000L, 49_000L))
        acc.inspect(sleep(50_000L, 60_000L)) // another one of the same hours is here
        acc.inspect(sleep(70_000L, 80_000L))

        val report = acc.build(MiFitnessExport.Stats().apply { rows = 4 })
        assertEquals(listOf(1, 1, 2), listOf(report.pendingRecords, report.duplicateRecords, report.incompatibleRecords))
        assertEquals(listOf(MiFitnessImportAudit.CategoryCount(MiFitnessImportAudit.Category.SLEEP, pending = 1, duplicate = 1)), report.categories)
    }

    @Test
    fun `a day is offered each figure it lacks, whatever others it has`() {
        val rows = listOf(
            ExportRecord.Daily(0, steps = 1), ExportRecord.Daily(0, kcal = 1),
            ExportRecord.Daily(0, restingHr = 1), ExportRecord.Daily(0, avgHr = 1), ExportRecord.Daily(0, minHr = 1), ExportRecord.Daily(0, maxHr = 1),
            ExportRecord.Daily(0, avgStress = 1), ExportRecord.Daily(0, minStress = 1), ExportRecord.Daily(0, maxStress = 1),
            ExportRecord.Daily(0, avgSpo2 = 1), ExportRecord.Daily(0, minSpo2 = 1), ExportRecord.Daily(0, maxSpo2 = 1), ExportRecord.Daily(0, standHours = 1),
            ExportRecord.Daily(0, loadDay = 1), ExportRecord.Daily(0, loadWeek = 1), ExportRecord.Daily(0, loadLevel = 1),
            ExportRecord.Daily(0, vitalityTotal = 1), ExportRecord.Daily(0, vitalityLow = 1), ExportRecord.Daily(0, vitalityMedium = 1),
            ExportRecord.Daily(0, vitalityHigh = 1), ExportRecord.Daily(0, vitalitySuggestedType = 1), ExportRecord.Daily(0, vitalitySuggestedMin = 1),
        )
        fun pending(row: ExportRecord.Daily, stored: Int): Boolean {
            val existing = FakeLookup(summaries = mapOf(0L to stored), summaryCounts = mapOf(0L to MiFitnessImportAudit.Counts(steps = 1, kcal = 1)))
            return MiFitnessImportAudit.Accumulator(existing) { 0L }.also { it.inspect(row) }.build(MiFitnessExport.Stats()).hasPending
        }
        val all = DayField.entries.fold(0) { mask, field -> mask or field.bit }
        assertEquals(all, rows.fold(0) { mask, row -> mask or MiFitnessImportAudit.summaryFieldMask(row) }, "a row for each figure")
        for (row in rows) {
            assertFalse(pending(row, all), "$row")
            for (other in rows - row) assertTrue(pending(row, MiFitnessImportAudit.summaryFieldMask(other)), "$row, and the day has $other")
        }
    }

    private fun counts(existing: FakeLookup, vararg records: ExportRecord) =
        MiFitnessImportAudit.Accumulator(existing) { it }.also { records.forEach(it::inspect) }.build(MiFitnessExport.Stats()).categories

    @Test
    fun `of several records of one night one is offered, whatever their order, and none once it is there`() {
        val records = listOf(sleep(2_000, 30_000), sleep(1_000, 30_000), sleep(1_000, 29_000))
        for (order in listOf(records, records.reversed(), records.drop(1) + records.take(1))) {
            assertEquals(listOf(CategoryCount(Category.SLEEP, pending = 1, duplicate = 2)), counts(FakeLookup(), *order.toTypedArray()))
            val best = mapOf(MiFitnessExport.overlapOf(sleep(1_000, 30_000).session) to false)
            assertEquals(listOf(CategoryCount(Category.SLEEP, pending = 0, duplicate = 3)), counts(FakeLookup(sleeps = best), *order.toTypedArray()))
        }
    }

    @Test
    fun `a night that is here without a score gains the one of its record, once`() {
        val here = FakeLookup(sleeps = mapOf(band(1_000, 30_000) to false, band(50_000, 80_000) to true))
        val again = arrayOf(sleep(1_000, 30_000, score = 80), sleep(1_000, 29_000, score = 81), sleep(50_000, 80_000, score = 82))
        assertEquals(listOf(CategoryCount(Category.SLEEP, pending = 1, duplicate = 2)), counts(here, *again))
        val row = ExportRecord.SleepScore(bedtime = 1_000, score = 83)
        assertEquals(listOf(CategoryCount(Category.SLEEP, pending = 1, duplicate = 2), CategoryCount(Category.SLEEP_SCORES, pending = 0, duplicate = 1)), counts(here, row, *again))
    }

    @Test
    fun `a longer record of a night takes over the score of the one in its place`() {
        val here = FakeLookup(sleeps = mapOf(MiFitnessExport.overlapOf(sleep(1_000, 29_000).session) to true))
        assertEquals(
            listOf(CategoryCount(Category.SLEEP, pending = 1, duplicate = 0), CategoryCount(Category.SLEEP_SCORES, pending = 0, duplicate = 1)),
            counts(here, sleep(1_000, 30_000), ExportRecord.SleepScore(bedtime = 1_000, score = 83)),
        )
    }

    @Test
    fun `all-duplicate export reports hasPending false`() {
        val acc = MiFitnessImportAudit.Accumulator(
            FakeLookup(manual = setOf(1_000L to ManualKind.HEART_RATE.ordinal)),
        ) { it }
        acc.recordTableFound()
        acc.inspect(ExportRecord.Manual(1_000L, ManualKind.HEART_RATE, 70))

        val report = acc.build(MiFitnessExport.Stats().apply { rows = 1 })
        assertFalse(report.hasPending)
        assertEquals(0, report.pendingRecords)
        assertEquals(1, report.duplicateRecords)
        assertEquals(1, report.validRecords)
        assertEquals(0, report.incompatibleRecords)
    }
}
