package club.touchtech.openmemeband.health

import android.content.Context
import android.net.Uri
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.data.BandWorkout
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.Category
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * What the preview of a Mi Fitness export promises is what the import does, whatever the band, the phone and the user did before: it offers
 * something only when the import changes something, the import says so only then, and afterwards the same file has nothing new.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RandomImportTest {
    private enum class Act(val weight: Int) { WALKS(3), SLEEPS(3), TRAINS(3), PHONE_TRAINS(1), NIGHT_DELETED(2), WORKOUT_DELETED(2), IMPORT(8) }

    private data class Row(val table: String, val key: String, val time: Long, val value: String) {
        override fun toString() = "${table.substringAfter("center_")} $key $value"
    }

    private data class Step(val act: Act, val day: Int, val slot: Int, val way: Int, val rows: List<Row>) {
        override fun toString() = "$act day $day slot $slot way $way" + rows.joinToString("") { "\n      $it" }
    }

    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val first = LocalDate.of(2026, 12, 7)
    private val tz = -3 * 3_600

    private fun midnight(day: Int) = first.plusDays(day.toLong()).atStartOfDay(zone).toEpochSecond()

    private fun json(vararg fields: Pair<String, Any?>): String = fields.filter { it.second != null }.joinToString(",", "{", "}") { (k, v) -> "\"$k\":$v" }

    /** One row of the export: few hours and values, so that they often meet one another and what the band sent. */
    private fun row(random: Random): Row {
        val day = random.nextInt(DAYS)
        val at = midnight(day) + (8 + random.nextInt(3) * 4) * 3_600L + random.nextInt(4) * 60
        val n = random.nextInt(5)
        fun some(value: Any) = value.takeIf { random.nextInt(3) > 0 }
        fun vital(key: String, value: String) = Row("hlth_center_fitness_data", key, at, value)
        // Of a day's midnight here, or in UTC.
        fun daily(key: String, value: String) = Row("hlth_center_aggregated_fitness_data", key, midnight(day) + tz * random.nextInt(2), value)
        val bed = midnight(day) - 3_600 + random.nextInt(3) * 1_800
        return when (random.nextInt(18)) {
            0 -> vital("heart_rate", json("time" to at, "bpm" to 60 + n, "type" to 0))
            1, 2 -> vital("steps", json("time" to at, "steps" to n * 10, "distance" to some(n * 7), "calories" to some(n)))
            3 -> vital("spo2", json("time" to at, "spo2" to 95 + n))
            4 -> vital("stress", json("time" to at, "stress" to 20 + n))
            5 -> vital(listOf("single_heart_rate", "single_heart_rate", "single_spo2").random(random), json("time" to at, "bpm" to 70 + n, "spo2" to 95 + n))
            6 -> vital("resting_heart_rate", json("date_time" to midnight(day), "bpm" to 50 + n))
            7 -> vital("training_load", json("date_time" to midnight(day), "current_day_train_load" to some(n * 10), "wtl_sum" to some(n * 30), "current_train_load_level" to some(n)))
            8 -> vital("vitality", json("date_time" to midnight(day), "latest_accumulated_vitality" to some(n * 10), "daily_low_intensity_vitality" to some(n), "daily_high_intensity_vitality" to some(n), "suggested_activity_type" to some(n), "suggested_activity_duration" to some(n)))
            9 -> vital("vo2_max", json("time" to at, "vo2_max" to 40 + n))
            10, 11, 12 -> {
                val up = bed + (4 + random.nextInt(3)) * 3_600
                val items = listOf(json("start_time" to bed, "end_time" to bed + 3_600, "state" to 3), json("start_time" to bed + 3_600, "end_time" to up, "state" to 2)).toString().takeIf { random.nextBoolean() }
                vital(
                    listOf("sleep", "watch_night_sleep").random(random),
                    json("bedtime" to bed, "wake_up_time" to up, "sleep_deep_duration" to some(80 + n).takeIf { random.nextBoolean() }, "sleep_light_duration" to some(200), "avg_hr" to some(50 + n), "sleep_score" to some(70 + n), "items" to items),
                )
            }
            13 -> daily("steps", json("steps" to some(n * 1_000), "distance" to some(n * 700), "calories" to some(n * 40)))
            14 -> daily("heart_rate", json("avg_hr" to n * 20, "min_hr" to some(45 + n), "max_hr" to some(140 + n), "avg_rhr" to some(50 + n)))
            15 -> daily(listOf("spo2", "stress", "valid_stand").random(random), json("avg_spo2" to 96, "avg_stress" to 30 + n, "min_stress" to some(5), "count" to 6 + n))
            16 -> daily("sleep", json("sleep_score" to 80 + n, "segment_details" to listOf(json("bedtime" to bed, "duration" to 300)).toString()))
            else -> {
                val start = at + random.nextInt(3) * 900
                Row("hlth_center_sport_record", "outdoor_running", start, json("start_time" to start, "end_time" to start + 1_800, "duration" to 1_800, "distance" to some(5_000), "calories" to 300 + n, "sport_type" to 1))
            }
        }
    }

    private inner class World {
        init {
            app.deleteDatabase("health.db")
        }

        val store = HealthStore(app)
        private val ingest = HealthIngest(store)

        private fun take(vararg files: ActivityFile) = files.forEach {
            store.putRaw(it)
            ingest.ingest(it)
        }

        private fun workout(step: Step) = (midnight(step.day) + (8 + step.slot * 4) * 3_600L + step.way * 600).let { start ->
            HealthStore.Workout(
                start, start + 1_500, tz, 1, fileSubtype = 0, durationS = 1_500, distanceM = 4_000, kcal = 250, avgHr = 130, maxHr = 160, minHr = 90, steps = null,
                avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null,
            )
        }

        fun take(step: Step): String? {
            val hour = midnight(step.day) + (8 + step.slot * 4) * 3_600L
            when (step.act) {
                Act.WALKS -> TreeMap<Long, BandMinute>().let { minutes ->
                    repeat(3) { minutes[hour + it * 60] = BandMinute(steps = 20 + step.way * 10, kcal = 1, meters = 15, heartRate = 80 + step.way) }
                    take(BandFiles.details(minutes))
                    take(BandFiles.summary(first.plusDays(step.day.toLong()), minutes, resting = 52, standing = 1 shl 8))
                }
                Act.SLEEPS -> take(BandFiles.sleep(listOf(BandSleep(midnight(step.day) - 3_600L + step.way * 900, listOf(1 to 60, 2 to 60 + step.slot * 60, 3 to 30, 1 to 90))), pulse = 50))
                Act.TRAINS -> workout(step).let { take(*BandFiles.workout(BandWorkout(308, it.start, it.end, List((it.end - it.start).toInt()) { i -> 100 + i % 50 }, 200)).toTypedArray()) }
                Act.PHONE_TRAINS -> store.putPhoneWorkout(workout(step).copy(fromPhone = true, sport = 308))
                Act.NIGHT_DELETED -> store.deleteSleepRange(midnight(step.day) - 6 * 3_600, midnight(step.day) + 6 * 3_600)
                Act.WORKOUT_DELETED -> store.deleteWorkoutsRange(midnight(step.day), midnight(step.day + 1))
                Act.IMPORT -> return imported(step.rows)
            }
            return null
        }

        private fun <T> import(block: MiFitnessImport.() -> Unit, of: (MiFitnessImport.State) -> T?): T = runBlocking {
            val import = MiFitnessImport(app, store, CoroutineScope(SupervisorJob() + Dispatchers.IO))
            import.block()
            withTimeout(30_000) { import.state.first { !it.running && it != MiFitnessImport.State() } }.let { of(it) ?: error("ended as $it") }
        }

        /** What was promised and what was done, when the two differ. */
        private fun imported(rows: List<Row>): String? {
            if (rows.isEmpty()) return null
            val zip = ByteArrayOutputStream().also { out ->
                ZipOutputStream(out).use { zip ->
                    rows.groupBy { it.table }.forEach { (table, of) ->
                        zip.putNextEntry(ZipEntry("x_$table.csv"))
                        val csv = of.joinToString("\n", "Uid,Sid,Tag,Key,Time,Value,UpdateTime\n") { "1,2,daily_report,${it.key},${it.time},\"${it.value.replace("\"", "\"\"")}\",${it.time}" }
                        zip.write(csv.toByteArray())
                        zip.closeEntry()
                    }
                }
            }.toByteArray()
            val files = listOf(Uri.parse("content://test/export"))
            shadowOf(app.contentResolver).registerInputStreamSupplier(files.single()) { ByteArrayInputStream(zip) }
            val before = shown()
            val promised = import({ audit(files, CharArray(0)) }) { it.audit }
            val told = import({ start(files, CharArray(0)) {} }) { it.result }
            val after = shown()
            val left = import({ audit(files, CharArray(0)) }) { it.audit }
            val gained = after != before
            val here = promised.categories.firstOrNull { it.category == Category.WORKOUTS }?.duplicate ?: 0
            fun pending(vararg of: Category) = promised.categories.filter { it.category in of }.sumOf { it.pending }
            fun said(vararg plurals: Int) = plurals.sumOf { plural ->
                val words = app.resources.getQuantityString(plural, 1, 1).substringAfter('\u00A0')
                Regex("(\\d+)\u00A0$words").find(told)?.groupValues?.get(1)?.toInt() ?: 0
            }
            val change = "${(before - after.toSet()).firstOrNull()?.take(500)}\n   became\n      ${(after - before.toSet()).firstOrNull()?.take(500)}"
            return when {
                gained != promised.hasPending -> "the preview said ${promised.categories} and what changed is:\n      $change"
                left.hasPending -> "imported (${promised.categories}, then: $told), and the same file still has something new: ${left.categories}"
                told.startsWith(app.getString(R.string.traxk_import_empty)) == gained -> "it said \"$told\" and what changed is:\n      $change"
                said(R.plurals.traxk_import_nights, R.plurals.traxk_import_scores) != pending(Category.SLEEP, Category.SLEEP_SCORES) ||
                    said(R.plurals.traxk_import_workouts) != pending(Category.WORKOUTS) || said(R.plurals.traxk_import_measurements) != pending(Category.MANUAL) ||
                    said(R.plurals.traxk_import_vo2) != pending(Category.VO2_MAX) || (said(R.plurals.traxk_import_minutes) > 0) != (pending(Category.MINUTES) > 0) ||
                    (said(R.plurals.traxk_import_days) > 0) != (pending(Category.DAILY_SUMMARIES) > 0) -> "the preview promised ${promised.categories}, and it said \"$told\""
                told.contains(app.getString(R.string.traxk_import_duplicates, here)) != (here > 0) -> "$here workouts were here already, and it said \"$told\""
                promised.validRecords + promised.incompatibleRecords != left.validRecords + left.incompatibleRecords -> "$promised became $left"
                else -> null
            }
        }

        /** What the pages are made of. */
        fun shown(): List<String> = buildList {
            store.sleeps(0, Long.MAX_VALUE).forEach { add("sleep $it ${store.stages(it)}") }
            store.workouts().forEach { add("workout $it ${store.workoutFields(it.start)}") }
            store.readableDatabase.rawQuery("SELECT * FROM summaries ORDER BY ts", null).use { c ->
                while (c.moveToNext()) add("summary " + c.columnNames.indices.filterNot(c::isNull).joinToString { "${c.getColumnName(it)} ${c.getString(it)}" })
            }
            store.minutes(0, Long.MAX_VALUE).forEach { add("minute $it") }
            store.manual(0, Long.MAX_VALUE).forEach { add("measured $it") }
            store.vo2s().forEach { add("vo2 $it") }
        }
    }

    private fun play(steps: List<Step>): Pair<Int, String>? = World().run {
        try {
            steps.forEachIndexed { i, step -> take(step)?.let { return i to it } }
        } finally {
            store.close()
        }
        null
    }

    /** The fewest of the [steps], and of the rows of their exports, that still go wrong. */
    private fun shortest(steps: List<Step>): List<Step> {
        var left = steps
        do {
            val before = left
            for (i in left.indices.reversed()) left.filterIndexed { k, _ -> k != i }.let { if (play(it) != null) left = it }
            for (i in left.indices) for (r in left[i].rows.indices.reversed()) {
                val fewer = left.toMutableList().also { it[i] = it[i].copy(rows = it[i].rows.filterIndexed { k, _ -> k != r }) }
                if (play(fewer) != null) left = fewer
            }
        } while (left != before)
        return left
    }

    private fun stepsOf(seed: Int): List<Step> {
        val random = Random(seed)
        return List(STEPS) {
            var at = random.nextInt(Act.entries.sumOf { it.weight })
            val act = Act.entries.first { a -> (at < a.weight).also { at -= a.weight } }
            Step(act, random.nextInt(DAYS), random.nextInt(3), random.nextInt(4), if (act == Act.IMPORT) List(1 + random.nextInt(8)) { row(random) } else emptyList())
        }
    }

    private fun live(vararg seeds: Int) {
        val stories = LinkedHashSet<String>()
        var failed = 0
        for (seed in seeds) {
            val steps = stepsOf(seed)
            val (at, _) = play(steps) ?: continue
            failed++
            if (stories.size >= 5) continue
            val few = shortest(steps.take(at + 1))
            val (last, what) = play(few) ?: error("seed $seed doesn't go wrong every time")
            stories += few.take(last + 1).joinToString("\n  ", "seed $seed\n  ") + "\n  => $what"
        }
        if (failed > 0) fail(stories.joinToString("\n", "$failed of ${seeds.size}\n"))
    }

    // Of 400 lives, those that noticed most of the errors put into the code on purpose: 27 is the only one where the file has a workout deleted here, and
    // 204 the only one with a day that says nothing.
    @Test
    fun `what the preview promises is what the import does`() =
        live(3, 4, 6, 10, 14, 18, 21, 27, 28, 51, 60, 69, 71, 73, 93, 101, 102, 121, 131, 138, 160, 179, 204, 219, 250, 265)

    private companion object {
        const val DAYS = 3
        const val STEPS = 14
    }
}
