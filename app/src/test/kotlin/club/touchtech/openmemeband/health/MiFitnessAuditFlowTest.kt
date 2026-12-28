package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.SleepOverlap
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.DayField
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MiFitnessAuditFlowTest {
    private val now = 1_767_400_000L

    private class MemoryLookup(
        private val minutes: Map<Long, Int> = emptyMap(),
        private val summaries: Map<Long, Int> = emptyMap(),
        private val workouts: List<Pair<Long, Long>> = emptyList(),
    ) : MiFitnessImportAudit.ExistingLookup {
        override fun minuteFieldMask(time: Long): Int = minutes[time] ?: 0
        override fun summaryFieldMask(dayStart: Long): Int = summaries[dayStart] ?: 0
        override fun minuteCounts(time: Long) = MiFitnessImportAudit.Counts()
        override fun summaryCounts(dayStart: Long) = MiFitnessImportAudit.Counts()
        override fun hasManual(time: Long, kindOrdinal: Int): Boolean = false
        override fun hasVo2Max(time: Long): Boolean = false
        override fun hasOverlappingWorkout(start: Long, end: Long): Boolean =
            workouts.any { it.first < end && it.second > start }
        override fun sleeps() = emptyMap<SleepOverlap.Session, Boolean>()
        override fun isDeletedWorkout(start: Long, end: Long): Boolean = false
        override fun isDeletedSleep(start: Long, end: Long): Boolean = false
    }

    @Test
    fun `end-to-end csv audit resolves sleep score before sleep and separates duplicates and incompatible rows`() {
        val dailyCsv = """
            Uid,Sid,Tag,Key,Time,Value,UpdateTime
            100,200,daily_report,steps,1767222000,"{""steps"":8412,""distance"":6050,""calories"":310}",1767308400
            100,200,daily_report,sleep,1767225600,"{""sleep_score"":81,""segment_details"":[{""bedtime"":1767221400,""duration"":430}]}",1767308400
            100,200,daily_mark,steps,1767222000,"{""steps"":1}",1767308400
        """.trimIndent()

        val fitnessCsv = """
            Uid,Sid,Key,Time,Value,UpdateTime
            100,200,heart_rate,1767254400,"{""time"":1767254400,""bpm"":61,""type"":0}",1767258000
            100,200,steps,1767254460,"{""time"":1767254460,""steps"":42,""distance"":30,""calories"":1.5}",1767258000
            100,200,watch_night_sleep,1767221400,"{""bedtime"":1767221400,""wake_up_time"":1767247500,""timezone"":4,""duration"":430,""sleep_deep_duration"":90,""sleep_light_duration"":240,""sleep_rem_duration"":100,""sleep_awake_duration"":5,""avg_hr"":55,""items"":[]}",1767250000
            100,200,heart_rate,1767254760,not json,1767258000
        """.trimIndent()

        val workoutCsv = """
            Uid,Sid,Key,Time,Category,Value,UpdateTime
            100,200,outdoor_running,1767276000,running,"{""time"":1767276000,""timezone"":4,""version"":4,""sport_type"":1,""proto_type"":1,""start_time"":1767276000,""end_time"":1767278100,""duration"":2040,""distance"":5230,""calories"":356,""avg_hrm"":148}",1767278500
            100,200,dumbbell_training,1767283200,dumbbell_training,"{""time"":1767283200,""timezone"":4,""sport_type"":313,""proto_type"":8,""start_time"":1767283200,""end_time"":1767285000,""duration"":1800,""calories"":150,""avg_hrm"":112}",1767285500
        """.trimIndent()

        val existing = MemoryLookup(
            minutes = mapOf(1767254400L to MiFitnessImportAudit.MINUTE_HR),
            summaries = mapOf(1767222000L to (DayField.STEPS.bit or DayField.KCAL.bit)),
            workouts = listOf(1767276000L to 1767278100L),
        )
        val stats = MiFitnessExport.Stats()
        val acc = MiFitnessImportAudit.Accumulator(existing) { it }

        // Read DAILY before FITNESS_DATA to guarantee sleep score matches order-independently.
        acc.recordTableFound()
        MiFitnessExport.read(MiFitnessExport.Table.DAILY, dailyCsv.byteInputStream(), now, stats, acc::inspect)
        acc.recordTableFound()
        MiFitnessExport.read(MiFitnessExport.Table.FITNESS_DATA, fitnessCsv.byteInputStream(), now, stats, acc::inspect)
        acc.recordTableFound()
        MiFitnessExport.read(MiFitnessExport.Table.WORKOUTS, workoutCsv.byteInputStream(), now, stats, acc::inspect)
        acc.recordIgnoredFile()

        val report = acc.build(stats)
        assertEquals(3, report.tablesFound)
        assertEquals(1, report.ignoredFiles)
        assertEquals(9, report.totalRows)
        assertTrue(report.hasPending)

        // Pending: 1 minute (steps@1767254460), 1 sleep, 1 sleep score, 1 workout (dumbbell) = 4
        assertEquals(4, report.pendingRecords)
        // Duplicates: 1 daily summary (steps/kcal already exist), 1 minute (hr@1767254400), 1 workout (running overlaps) = 3
        assertEquals(3, report.duplicateRecords)
        assertEquals(7, report.validRecords)
        // Incompatible: 1 unknown key (daily_mark/steps) + 1 badRow (not json) = 2
        assertEquals(2, report.incompatibleRecords)
        assertEquals(mapOf("daily_mark/steps" to 1), report.unknownKeyCounts)

        val byCat = report.categories.associateBy { it.category }
        assertEquals(1, byCat[MiFitnessImportAudit.Category.SLEEP]?.pending)
        assertEquals(1, byCat[MiFitnessImportAudit.Category.SLEEP_SCORES]?.pending)
        assertEquals(1, byCat[MiFitnessImportAudit.Category.WORKOUTS]?.duplicate)
        assertEquals(1, byCat[MiFitnessImportAudit.Category.WORKOUTS]?.pending)
    }
}
