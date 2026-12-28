package club.touchtech.openmemeband.health

import android.content.Context
import android.content.ContextWrapper
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ActivityIntensityRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PlannedExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.TrainingPlan
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Workouts, nights, minutes, weighings and what was noted of them come, change and go in any order, also those of long ago, while a sending is refused
 * or the app is closed in the middle of one. The next one that goes through leaves in Health Connect what a phone that never sent anything would put
 * into an empty one: nothing is missing, nothing is there twice, and nothing stays of what is gone here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RandomSentTest {
    private enum class Act(val weight: Int) {
        BAND_WORKOUT(5), CONFIRMED(5), UNCONFIRMED(3), OWN_WORKOUT(3), RATED(4), SETS(3), NO_SETS(2), NIGHT(5), CORRECTED(4), MARKED(4), MINUTES(5), DAY(2),
        WEIGHED(3), UNWEIGHED(2), BREATHED(2), NOT_BREATHED(1), PLANNED(3), UNPLANNED(1), OFF(1), ON(3), FORBIDDEN(3), ALLOWED(4), SENT(10), ALL_SENT(1), REFUSED(5), CLOSED(6),
    }

    /** What is done to the day of [slot], one way or another. */
    private data class Step(val act: Act, val slot: Int, val way: Int) {
        override fun toString() = when (act) {
            Act.SENT, Act.ALL_SENT, Act.OFF, Act.ON, Act.ALLOWED -> act.name
            Act.FORBIDDEN -> "$act to write ${FORBIDDEN[way].simpleName}"
            Act.REFUSED, Act.CLOSED -> "$act at call ${way + 1}"
            else -> "$act $way, ${DAYS[slot]} days ago"
        }
    }

    private val app: Context = RuntimeEnvironment.getApplication()
    private val zone = ZoneOffset.ofHours(-3)

    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun at(slot: Int, time: String): LocalDateTime = LocalDate.now(zone).minusDays(DAYS[slot]).atTime(LocalTime.parse(time))
    private fun second(slot: Int, time: String) = at(slot, time).toEpochSecond(zone)

    /** The app's data, and Health Connect as the app has left it. */
    private inner class World {
        private val store: HealthStore
        private val connect = FakeHealthConnect()
        private lateinit var export: HealthConnectExport
        private var changed = false
        private var allowed: Set<String> = HealthConnectExport.PERMISSIONS
        private var closings = 0

        init {
            app.deleteDatabase("health.db")
            prefs("health_connect").edit().clear().commit()
            StrengthLogStore.sessions(app).forEach { StrengthLogStore.delete(app, it.id) }
            WellbeingStore.breathing(app).forEach { WellbeingStore.deleteBreathing(app, it.start) }
            FeltEffortStore.deleteRange(app, 0, Long.MAX_VALUE)
            SleepAdjustmentsStore.all(app).entries.toList().forEach { (start, it) -> SleepAdjustmentsStore.save(app, start, it.recordedEnd ?: it.end, start, it.recordedEnd ?: it.end) }
            SleepMarksStore.all(app).forEach { SleepMarksStore.set(app, it.start, it.end, null) }
            TrainingPlanStore.sessions(app).forEach { TrainingPlanStore.delete(app, it.id) }
            store = HealthStore(app)
            // The band is worn: it counts from before the first of the workouts until after the last.
            DAYS.indices.forEach { slot ->
                store.putMinutes(-10_800, List(600) { MinuteSample(second(slot, "09:30") + it * 60, steps = 3, heartRate = 70) })
                parsed(second(slot, "19:30"), 0)
            }
            open()
            export.enabled = true
        }

        fun close() = store.close()

        private fun open() {
            export = HealthConnectExport(app, store, connect) { 180 }
        }

        private fun parsed(time: Long, type: Int) = store.markParsed(ActivityFileId(time, -12, type, 0, 0, 0), ok = true, note = null)

        private fun workout(start: Long, minutes: Long, sport: Int, distance: Int?, kcal: Int) = HealthStore.Workout(
            start = start, end = start + minutes * 60, tz = -10_800, sport = sport, fileSubtype = 22, durationS = (minutes * 60).toInt(), distanceM = distance,
            kcal = kcal, avgHr = 141, maxHr = 172, minHr = 91, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null,
        )

        private fun ofDay(slot: Int) = store.workouts().filter { it.start in second(slot, "00:00") until second(slot, "00:00") + 86_400 }

        private fun night(slot: Int) = second(slot, "00:00").let { day -> store.sleeps(day - 6 * 3_600, day + 18 * 3_600) }

        /** What of the app changes with this step. Whether a sending went through, for the others. */
        fun take(step: Step): Boolean {
            val (act, slot, way) = step
            when (act) {
                Act.BAND_WORKOUT -> {
                    val w = workout(second(slot, "18:00"), 30, sport = 1, distance = 5_010 + way, kcal = 301 + way)
                    store.putBandWorkout(w, "band$slot")
                    if (way > 3) store.putSamples(w.start, List(90) { HealthStore.Sample(w.start + it * 20, 110 + way, 2.5 + way / 10.0, 150 + way) })
                    parsed(w.start, 1)
                    store.notifyChanged()
                }
                // One of them shares its time with the band's.
                Act.CONFIRMED -> store.addConfirmedWorkout(workout(second(slot, if (way % 2 == 0) "10:00" else "18:10"), 25, sport = 333, distance = null, kcal = 120))
                Act.UNCONFIRMED -> ofDay(slot).filter { it.confirmed }.let { all ->
                    all.getOrNull(way % all.size.coerceAtLeast(1))?.let { if (store.removeConfirmedWorkout(it.start)) FeltEffortStore.forget(app, it.span) }
                }
                Act.OWN_WORKOUT -> {
                    val runs = way > 3
                    store.putPhoneWorkout(workout(second(slot, if (way % 2 == 0) "14:00" else "17:50"), 45, if (runs) 1 else 308, distance = if (runs) 7_100 + way else null, kcal = 210 + way))
                }
                Act.RATED -> ofDay(slot).let { all -> all.getOrNull(way % all.size.coerceAtLeast(1))?.let { FeltEffortStore.rate(app, it.span, (way + 3).takeIf { r -> r < 9 }) } }
                Act.SETS -> ofDay(slot).let { all ->
                    all.getOrNull(way % all.size.coerceAtLeast(1))?.let { w ->
                        StrengthLogStore.change(app, w.start) { StrengthLog.add(it, "Supino reto", StrengthLog.Entry(8 + way, 60.0, w.start + 300 + way * 60)) }
                    }
                }
                Act.NO_SETS -> ofDay(slot).forEach { StrengthLogStore.delete(app, "${it.start}") }
                Act.NIGHT -> {
                    // The band sends a night again as it goes on, and may move its start.
                    val from = second(slot, "00:00") - 3_600 + way % 3 * 600
                    val to = second(slot, "06:30") + way * 300
                    val s = HealthStore.Sleep(from, to, -10_800, 61, 302, 93, 14, 77, 55, 96, false, source = 8)
                    store.putSleep(s, listOf(HealthStore.Stage(from, to, club.touchtech.openmemeband.protocol.activity.SleepStage.LIGHT)), "night$slot")
                    store.putHrv(HealthStore.Hrv(from, to, -10_800, 41.5 + way, 80, 60 + way), "night$slot")
                    store.putBreathing(HealthStore.Breathing(from, to, -10_800, 14.5 + way, 12.0, 17.0, 80, 60 + way), "night$slot")
                    parsed(from, 8)
                    store.notifyChanged()
                }
                Act.CORRECTED -> night(slot).firstOrNull()?.let {
                    // Every third time the correction is taken back.
                    val by = if (way % 3 == 0) 0 else 900L * way
                    SleepAdjustmentsStore.save(app, it.recordedStart, it.recordedEnd, it.recordedStart + by, it.recordedEnd - by)
                    store.queueDayExport(it.recordedStart)
                    store.notifyChanged()
                }
                Act.MARKED -> SleepMarks.Kind.entries.getOrNull(way % 4).let { kind ->
                    val day = second(slot, "00:00")
                    // A hidden one can be marked again: its page still shows it.
                    val known = night(slot).firstOrNull()?.let { it.recordedStart to it.recordedEnd } ?: SleepMarksStore.all(app).firstOrNull { it.start in day - 21_600..day }?.let { it.start to it.end }
                    known?.let { (from, to) ->
                        SleepMarksStore.set(app, from, to, kind)
                        store.queueDayExport(from)
                        store.notifyChanged()
                    }
                }
                Act.MINUTES -> {
                    val from = second(slot, listOf("09:50", "13:55", "17:55", "23:00")[way % 4])
                    store.putMinutes(-10_800, List(40) { MinuteSample(from + it * 60L, steps = 60 + way * 10, distanceM = 40 + way, activeKcal = 3 + way, heartRate = 90 + way, spo2 = if (it == 5) 95 + way % 3 else null) })
                    parsed(from + 2_400, 0)
                    store.notifyChanged()
                }
                Act.DAY -> {
                    store.putSummary(DailySummary(second(slot, "00:00"), -10_800, steps = 6_000L + way * 100, activeKcal = 300 + way * 10, restingHr = 55 + way), second(slot, "23:50"))
                    parsed(second(slot, "23:50"), 0)
                    store.notifyChanged()
                }
                Act.WEIGHED -> {
                    val reading = BodyReading(at(slot, "07:0$way"), 80.05 + way, fat = 28.1, muscle = 31.9, visceral = 11, bmr = 1_717, bmi = 27.0, number = slot * 10 + way)
                    store.putOmron(listOf(OmronRecord(slot * 10 + way, byteArrayOf(slot.toByte(), way.toByte()), reading)), OmronOwner("5f1c09aa", 0), zone)
                }
                Act.UNWEIGHED -> store.bodyReadings(0, Long.MAX_VALUE).let { all -> all.getOrNull(way % all.size.coerceAtLeast(1))?.let { store.deleteOmron(OmronModel.SCALE, it.id) } }
                Act.BREATHED -> WellbeingStore.save(app, Wellbeing.Breathing(second(slot, "21:00"), 180 + way * 30, "478", null, null, null, null))
                Act.NOT_BREATHED -> WellbeingStore.deleteBreathing(app, second(slot, "21:00"))
                Act.PLANNED -> TrainingPlanStore.save(
                    app,
                    listOf(TrainingPlan.Session("p$slot", at(slot, "18:00").toLocalDate().toEpochDay(), (18 * 60).takeIf { way > 1 }, if (way % 2 == 0) 1 else 308, 30 + way, null)),
                )
                Act.UNPLANNED -> TrainingPlanStore.delete(app, "p$slot")
                Act.OFF, Act.ON -> {
                    export.enabled = act == Act.ON
                    return false
                }
                Act.FORBIDDEN, Act.ALLOWED -> {
                    allowed = if (act == Act.ALLOWED) HealthConnectExport.PERMISSIONS else allowed - HealthPermission.getWritePermission(FORBIDDEN[way])
                    connect.permissions.replaceGrantedPermissions(allowed)
                    return false
                }
                Act.SENT -> return sends()
                Act.ALL_SENT -> return !runBlocking { export.export(full = true) }.startsWith("Failed").also { if (!it) changed = false }
                Act.REFUSED -> {
                    var calls = 0
                    connect.onCall = { if (it.writes && calls++ == way) throw IOException("refused") }
                    // What it wouldn't take back is tried again the next time.
                    return (sends() && calls <= way).also { connect.onCall = {} }
                }
                Act.CLOSED -> {
                    closesAmid(way + closings++ % 3 * 5)
                    return false
                }
            }
            changed = true
            return false
        }

        private fun sends(): Boolean = export.enabled && runBlocking {
            when (export.exportAutomatically(changed)) {
                HealthConnectExport.AutomaticResult.EXPORTED -> true.also { changed = false }
                HealthConnectExport.AutomaticResult.SKIPPED -> !changed
                HealthConnectExport.AutomaticResult.RETRY -> false
            }
        }

        /** Android closes the app at that [call] of a sending: Health Connect does what it asks, and nobody hears of it. */
        private fun closesAmid(call: Int) = runBlocking {
            val job = launch(Dispatchers.Default, start = kotlinx.coroutines.CoroutineStart.LAZY) { if (export.exportAutomatically(changed) == HealthConnectExport.AutomaticResult.EXPORTED) changed = false }
            var calls = 0
            connect.onCall = { if (calls++ == call) job.cancel() }
            job.start()
            job.join()
            connect.onCall = {}
            open()
        }

        /** What differs between what is there and what a phone that never sent anything puts into an empty Health Connect from the same data. */
        fun problem(): String? = runBlocking {
            val there = connect.told(allowed)
            val right = asNew()
            val gone = (right - there.toSet()).map { "missing: $it" }
            val left = (there - right.toSet()).map { "left there: $it" }
            val twice = there.groupingBy { it }.eachCount().filter { it.value > 1 }.keys.map { "twice: $it" }
            (gone + left + twice).takeIf { it.isNotEmpty() }?.joinToString("\n     ")
        }

        private suspend fun asNew(): List<String> {
            val place = File(app.cacheDir, "new").apply { deleteRecursively(); mkdirs() }
            store.writableDatabase.execSQL("VACUUM INTO '${File(place, "health.db")}'")
            prefs("new_health_connect").edit().clear().commit()
            val elsewhere = object : ContextWrapper(app) {
                override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("new_$name", mode)
                override fun getDatabasePath(name: String) = File(place, name)
            }
            val empty = FakeHealthConnect(installation = "new").apply { permissions.replaceGrantedPermissions(allowed) }
            val copy = HealthStore(elsewhere)
            try {
                val said = HealthConnectExport(elsewhere, copy, empty) { 180 }.apply { enabled = true }.exportAll()
                check(!said.startsWith("Failed")) { said }
            } finally {
                copy.close()
            }
            return empty.told(allowed)
        }
    }

    /** What this app has there of what it is [allowed] to write, without what differs from one sending to the next. */
    private suspend fun FakeHealthConnect.told(allowed: Set<String>): List<String> {
        val all = KINDS.filter { HealthPermission.getWritePermission(it) in allowed }.flatMap { type -> if (type == ExerciseSessionRecord::class) workouts() else own(type) }
        val names = all.associate { it.metadata.id to it.metadata.clientRecordId }
        return all.map { record ->
            names.entries.fold(NOISE.replace(record.toString(), "")) { text, (id, name) -> if (id.isEmpty()) text else text.replace(id, "$name") }
        }.sorted()
    }

    private suspend fun <T : Record> FakeHealthConnect.own(type: KClass<T>): List<T> =
        fake.readRecords(ReadRecordsRequest(type, TimeRangeFilter.after(Instant.EPOCH))).records.filter { it.metadata.dataOrigin.packageName == app.packageName }

    /** What went wrong with these [steps], and after how many of them. */
    private fun play(steps: List<Step>): Pair<Int, String>? {
        val world = World()
        try {
            (steps + END).forEachIndexed { i, step ->
                val through = world.take(step)
                if (through) world.problem()?.let { return i to it }
            }
            return null
        } finally {
            world.close()
        }
    }

    /** The fewest of the [steps] that still go wrong. */
    private fun shortest(steps: List<Step>): List<Step> {
        var left = steps
        do {
            val before = left.size
            for (i in left.indices.reversed()) {
                val fewer = left.filterIndexed { k, _ -> k != i }
                if (play(fewer) != null) left = fewer
            }
        } while (left.size < before)
        return left
    }

    /** With [rights] taken away and given back too: then only of days that are sent again once they are back. */
    private fun live(vararg seeds: Int, rights: Boolean) {
        val acts = Act.entries.filter { rights || it != Act.FORBIDDEN && it != Act.ALLOWED }
        val stories = LinkedHashMap<String, Int>()
        for (seed in seeds) {
            val random = Random(seed)
            val steps = List(STEPS) {
                var at = random.nextInt(acts.sumOf { it.weight })
                Step(acts.first { a -> (at < a.weight).also { at -= a.weight } }, random.nextInt(if (rights) DAYS.size - 1 else DAYS.size), random.nextInt(8))
            }
            val (first, _) = play(steps) ?: continue
            val few = shortest(steps.take(first + 1))
            val (at, what) = play(few) ?: error("seed $seed doesn't go wrong every time")
            stories.merge("seed $seed" + (few + END).take(at + 1).joinToString("\n  ", "\n  ") + "\n  => $what", 1, Int::plus)
        }
        if (stories.isNotEmpty()) fail(stories.keys.take(12).joinToString("\n", "${stories.size} of ${seeds.size}\n"))
    }

    // Of 300 lives each, those that noticed most of the errors put into the code on purpose: 103 is the only one that ends in the middle of a sending
    // and then loses what had gone, and 64 the only one where a weighing was refused its way out and nothing else changed.
    @Test
    fun `what comes, changes and goes in any order, as it is refused or cut`() = live(103, 70, 81, 104, 111, 118, 119, 125, 127, 136, rights = false)

    @Test
    fun `so it is with permissions taken away and given back`() = live(64, 92, 15, 18, 24, 83, 123, 136, 138, 246, rights = true)

    private companion object {
        const val STEPS = 25

        /** The last of them is before what a first sending goes back to. */
        val DAYS = listOf(1L, 3L, 9L, 40L)
        val END = listOf(Act.ALLOWED, Act.ON, Act.SENT, Act.SENT).map { Step(it, 0, 0) }
        val FORBIDDEN: List<KClass<out Record>> = listOf(
            ExerciseSessionRecord::class, SleepSessionRecord::class, DistanceRecord::class, WeightRecord::class, HeartRateRecord::class,
            HeartRateVariabilityRmssdRecord::class, MindfulnessSessionRecord::class, PlannedExerciseSessionRecord::class,
        )
        val NOISE = Regex("""\bid='[^']*',? ?|lastModifiedTime=[^,)]*,? ?|clientRecordVersion=\d+,? ?""")
        val KINDS: List<KClass<out Record>> = listOf(
            StepsRecord::class, DistanceRecord::class, ActiveCaloriesBurnedRecord::class, HeartRateRecord::class, RestingHeartRateRecord::class, OxygenSaturationRecord::class,
            SleepSessionRecord::class, ExerciseSessionRecord::class, Vo2MaxRecord::class, HeartRateVariabilityRmssdRecord::class, SpeedRecord::class, StepsCadenceRecord::class,
            CyclingPedalingCadenceRecord::class, ElevationGainedRecord::class, RespiratoryRateRecord::class, ActivityIntensityRecord::class, PlannedExerciseSessionRecord::class,
            MindfulnessSessionRecord::class, WeightRecord::class, BodyFatRecord::class, BasalMetabolicRateRecord::class, BloodPressureRecord::class,
        )
    }
}
