package club.touchtech.openmemeband.protocol.mifitness

import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.SleepSession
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
        private val coveredSleeps: List<Pair<Long, Long>> = emptyList(),
        private val sleepScores: Map<Long, Boolean> = emptyMap(),
        private val minuteCounts: Map<Long, MiFitnessImportAudit.Counts> = emptyMap(),
        private val summaryCounts: Map<Long, MiFitnessImportAudit.Counts> = emptyMap(),
    ) : MiFitnessImportAudit.ExistingLookup {
        override fun minuteFieldMask(time: Long): Int = minutes[time] ?: 0
        override fun summaryFieldMask(dayStart: Long): Int = summaries[dayStart] ?: 0
        override fun minuteCounts(time: Long) = minuteCounts[time] ?: MiFitnessImportAudit.Counts()
        override fun summaryCounts(dayStart: Long) = summaryCounts[dayStart] ?: MiFitnessImportAudit.Counts()
        override fun hasManual(time: Long, kindOrdinal: Int): Boolean = (time to kindOrdinal) in manual
        override fun hasVo2Max(time: Long): Boolean = time in vo2
        override fun hasOverlappingWorkout(start: Long, end: Long): Boolean =
            workouts.any { it.first < end && it.second > start }
        override fun hasCoveredSleep(start: Long, end: Long): Boolean =
            coveredSleeps.any { it.first < end && it.second > start }
        override fun sleepScoreState(bedtime: Long): Boolean? = sleepScores[bedtime]
    }

    @Test
    fun `a larger count than the stored one is worth importing`() {
        val steps = MiFitnessImportAudit.MINUTE_STEPS
        val existing = FakeLookup(
            minutes = mapOf(60L to steps, 120L to steps),
            summaries = mapOf(0L to MiFitnessImportAudit.SUMMARY_STEPS),
            minuteCounts = mapOf(60L to MiFitnessImportAudit.Counts(steps = 40), 120L to MiFitnessImportAudit.Counts(steps = 90)),
            summaryCounts = mapOf(0L to MiFitnessImportAudit.Counts(steps = 1_200)),
        )
        val acc = MiFitnessImportAudit.Accumulator(existing) { it }
        acc.inspect(ExportRecord.Minute(time = 60L, steps = 41))
        acc.inspect(ExportRecord.Minute(time = 60L, steps = 41)) // the same again
        acc.inspect(ExportRecord.Minute(time = 120L, steps = 90))
        acc.inspect(ExportRecord.Daily(dayAnchor = 0L, steps = 8_412))
        acc.inspect(ExportRecord.Daily(dayAnchor = 0L, steps = 900))

        val counts = acc.build(MiFitnessExport.Stats()).categories.associate { it.category to (it.pending to it.duplicate) }
        assertEquals(
            mapOf(MiFitnessImportAudit.Category.MINUTES to (1 to 2), MiFitnessImportAudit.Category.DAILY_SUMMARIES to (1 to 1)),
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
            summaries = mapOf(0L to MiFitnessImportAudit.SUMMARY_STEPS),
            manual = setOf(2_000L to ManualKind.SPO2.ordinal),
            vo2 = setOf(3_000L),
            workouts = listOf(5_000L to 5_600L),
            coveredSleeps = listOf(10_000L to 20_000L),
            sleepScores = mapOf(10_000L to true, 30_000L to false),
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
