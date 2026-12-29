package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.BandMotion
import club.touchtech.openmemeband.data.BandOccurrence
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.data.BandWorkout
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.ManualSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import kotlin.random.Random
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Days, nights and workouts of two bands, of a Mi Fitness export and of the phone come, are deleted and lose their files in any order. Reading the
 * bands' files again now and then, as the app offers, changes nothing of what any page shows: each life goes once with it and once without.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class RandomStoreTest {
    private enum class Act(val weight: Int) {
        WALKS(8), LIES(2), STARTS_OVER(1), READ(10), SLEEPS(4), SLEEPS_ON(3), NAPS(2), TRAINS(4), ALERTED(2), MEASURED(2),
        IMPORTED(3), IMPORTED_NIGHT(2), IMPORTED_SCORE(1), IMPORTED_WORKOUT(2), CONFIRMS(2), PHONE_TRAINS(2), FROM_FILE(2),
        NIGHT_DELETED(1), WORKOUT_DELETED(1), FILES_GONE(1),
    }

    private data class Step(val act: Act, val day: Int, val slot: Int, val band: Int, val way: Int, val again: Boolean, val feet: Boolean) {
        override fun toString() = "$act day $day slot $slot band $band way $way" + (if (feet) ", hours on one's feet too" else "") + if (again) ", and all files read again" else ""
    }

    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val first = LocalDate.of(2026, 12, 7)

    private inner class World {
        init {
            app.deleteDatabase("health.db")
        }

        val store = HealthStore(app)
        private val ingest = HealthIngest(store)
        private val bands = List(2) { Band(it + 1) }

        private fun midnight(day: Int) = first.plusDays(day.toLong()).atStartOfDay(zone).toEpochSecond()
        private val tz = zone.rules.getOffset(first.atStartOfDay()).totalSeconds

        private inner class Band(val number: Int) {
            val minutes = TreeMap<Long, BandMinute>()
            var sent = 0L
            val files = mutableListOf<ActivityFile>()
            val nights = TreeMap<Int, BandSleep>()
            val alerts = HashMap<Pair<Int, Int>, List<BandOccurrence>>()

            /** As a sync does: the summaries of the days that went on, the minutes since the last time, and what else there is. */
            fun read() {
                val new = minutes.tailMap(sent).toMap()
                for (day in 0 until DAYS) {
                    val from = midnight(day)
                    val of = minutes.subMap(from, midnight(day + 1))
                    // An hour counts as one on one's feet if there were steps in it.
                    val feet = of.filterValues { it.steps > 0 }.keys.fold(0) { hours, at -> hours or (1 shl ((at - from) / 3_600).toInt()) }
                    if (new.keys.any { it in of }) take(BandFiles.summary(first.plusDays(day.toLong()), of, resting = 50 + number + day, standing = feet))
                }
                if (new.isNotEmpty()) {
                    take(BandFiles.details(new))
                    sent = minutes.lastKey() + 60
                }
                files.forEach(::take)
                files.clear()
            }

            private fun take(file: ActivityFile) = ActivityFile(file.id, file.raw, number).let {
                store.putRaw(it)
                ingest.ingest(it)
                // No two files come over the air within a thousandth of a second.
                val came = System.currentTimeMillis()
                while (System.currentTimeMillis() == came) Thread.onSpinWait()
            }

            /** The night of [day] as far as it is known [now], one of two with its beats and turns in bed. A later file only knows more of it. */
            fun sleeps(day: Int, now: BandSleep, way: Int) {
                nights[day] = now
                val whole = (day + number) % 2 == 0
                val turns = BandMotion(List(5) { (now.start + it * 3_000).let { at -> at..at + 20 } }).takeIf { whole }
                files += BandFiles.sleep(listOf(now), pulse = 50 + way, turns, breaths = if (whole) { _ -> 14.0 } else null)
            }
        }

        private fun workout(step: Step, sport: Int = 1) = (midnight(step.day) + (7 + step.slot * 2) * 3_600L + step.way * 300L).let { start ->
            HealthStore.Workout(
                start, start + 1_800 + step.way * 60, tz, sport, fileSubtype = 0, durationS = 1_800 + step.way * 60, distanceM = 5_000, kcal = 300 + step.way, avgHr = 130,
                maxHr = 160, minHr = 90, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null,
            )
        }

        private fun samples(w: HealthStore.Workout) = List(20) { HealthStore.Sample(w.start + it * 60, 120 + it, null, null) }

        private fun night(step: Step, shift: Int = 0): BandSleep {
            val start = midnight(step.day) - 3_600L + step.way * 600L + shift
            return BandSleep(start, listOf(1 to 60, 2 to 60 + step.way * 5, 3 to 30, 1 to 90, 0 to 5, 1 to 60, 3 to 40))
        }

        fun take(step: Step) {
            val (act, day, slot, number, way) = step
            val band = bands[number - 1]
            val hour = midnight(day) + (8 + slot * 2) * 3_600L
            when (act) {
                Act.WALKS -> repeat(15 + way * 5) {
                    val at = hour + (way * 7 + it) * 60L
                    if (at >= band.sent) band.minutes[at] = BandMinute(steps = 40 + way * 10, kcal = 2 + way / 2, meters = 30 + way * 7, heartRate = 80 + way * 5 + it % 7)
                }
                Act.LIES -> for (at in hour until hour + 3_600 step 60) if (at >= band.sent) band.minutes[at] = BandMinute()
                Act.STARTS_OVER -> band.minutes.clear()
                Act.READ -> band.read()
                Act.SLEEPS -> if (day !in band.nights) band.sleeps(day, night(step), way)
                Act.SLEEPS_ON -> band.nights.entries.toList().let { it.getOrNull(slot % it.size.coerceAtLeast(1)) }?.let { (which, n) ->
                    // It goes on, or began before the band had thought.
                    band.sleeps(which, if (way % 2 == 0) n.copy(stages = n.stages + (1 to 20 + way)) else n.copy(start = n.start - 600, stages = listOf(1 to 10) + n.stages), way)
                }
                Act.NAPS -> band.files += BandFiles.sleep(listOf(BandSleep(hour, listOf(1 to 20 + way * 4, 2 to 15))))
                Act.TRAINS -> band.files += workout(step).let { w -> BandFiles.workout(BandWorkout(308, w.start, w.end, List((w.end - w.start).toInt()) { 100 + it % 50 }, 200 + way)) }
                Act.ALERTED -> {
                    val kind = 1 + way % 4
                    val all = band.alerts[day to kind].orEmpty() + BandOccurrence(kind, hour + way * 60, hour + way * 60 + 300, limit = 120, readings = List(5) { 121 + it })
                    band.alerts[day to kind] = all.sortedBy { it.start }
                    band.files += BandFiles.occurrences(first.plusDays(day.toLong()), all.sortedBy { it.start })
                }
                Act.MEASURED -> store.putManual(listOf(ManualSample(hour + way * 60, ManualKind.entries[way % 3], 60 + way)))
                Act.IMPORTED_SCORE -> store.sleeps(0, Long.MAX_VALUE).let { all ->
                    if (all.isNotEmpty()) store.importBatch { w -> w.sleepScore(all[slot % all.size].start, 80 + way) }
                }
                Act.IMPORTED -> store.importBatch { w ->
                    w.manual(hour + way * 60, ManualKind.HEART_RATE, 70 + way)
                    repeat(30) { w.minute(hour + it * 60L, tz, 50 + way * 10, 40, 3, 90 + way, null, 30 + way) }
                    // Steps, calories, resting pulse, average, lowest and highest pulse, three of stress, three of oxygen, how many hours on one's feet.
                    val feet = if (step.feet) (1 shl (1 + way)) - 1 else null
                    w.day(midnight(day), tz, listOf(1_000 + way * 500, 60 + way * 20, 48 + way, 77, 45, 150, 30, 5, 80, 96, 91, 99, feet))
                }
                Act.IMPORTED_NIGHT -> store.importBatch { w ->
                    night(step, shift = 120).let { n ->
                        val end = n.start + n.stages.sumOf { it.second } * 60L
                        w.sleep(HealthStore.Sleep(n.start, end, tz, 60, 200, 70, 5, 80 + way, null, null, nap = false, source = MiFitnessExport.SLEEP_SOURCE, imported = true), listOf(HealthStore.Stage(n.start, end, SleepStage.LIGHT)))
                    }
                }
                Act.IMPORTED_WORKOUT -> store.importBatch { w -> w.workout(workout(step).copy(imported = true)) }
                Act.CONFIRMS -> store.addConfirmedWorkout(workout(step).copy(confirmed = true))
                Act.PHONE_TRAINS -> workout(step, sport = 308).copy(fromPhone = true).let {
                    store.putPhoneWorkout(it)
                    store.putSamples(it.start, samples(it))
                }
                Act.FROM_FILE -> workout(step).copy(fromFile = true).let {
                    store.addFileWorkout(it, samples(it), emptyList())
                    goneWorkouts -= it.start // brought back by hand
                }
                Act.NIGHT_DELETED -> (midnight(day) - 6 * 3_600..midnight(day) + 12 * 3_600).let { range ->
                    val (gone, stay) = nights().partition { it.first.start in range }
                    store.deleteSleepRange(range.first, range.last)
                    goneNights += gone.map { it.first.start..it.first.end }
                    if (nights() != stay) wrong = "deleting the nights of $day left ${nights()} of $stay"
                }
                Act.WORKOUT_DELETED -> (midnight(day)..midnight(day + 1)).let { range ->
                    val (gone, stay) = store.workouts().partition { it.start in range }
                    store.deleteWorkoutsRange(range.first, range.last)
                    goneWorkouts += gone.map { it.start }
                    if (store.workouts() != stay) wrong = "deleting the workouts of $day left ${store.workouts()} of $stay"
                }
                Act.FILES_GONE -> store.deleteSpentRawFiles(midnight(day))
            }
            store.notifyChanged()
            nights().firstOrNull { (n) -> goneNights.any { it.first < n.end && it.last > n.start } }?.let { wrong = wrong ?: "a deleted night is back: ${it.first}" }
            store.workouts().firstOrNull { it.start in goneWorkouts }?.let { wrong = wrong ?: "a deleted workout is back: $it" }
        }

        /** What went wrong that has nothing to do with reading again. */
        var wrong: String? = null
        private val goneNights = mutableListOf<LongRange>()
        private val goneWorkouts = HashSet<Long>()

        private fun nights() = store.sleeps(0, Long.MAX_VALUE).map { listOf(store.stages(it), store.hrvFor(it.start, it.end), store.breathingFor(it.start, it.end)).let { of -> it to of } }

        fun readAgain() {
            store.rebuild(ingest::ingest)
            store.notifyChanged()
        }

        /** What the pages are made of. */
        fun shown(): List<String> = buildList {
            store.daysShown(zone, today = first.plusDays(DAYS + 1L)).forEach { add("day $it") }
            val sleeps = store.sleeps(0, Long.MAX_VALUE)
            sleeps.forEach { add("sleep $it ${store.stages(it)} ${store.hrvFor(it.start, it.end)} ${store.breathingFor(it.start, it.end)}") }
            store.workouts().forEach { add("workout $it ${store.samples(it.start).size} readings ${store.workoutFields(it.start)}") }
            store.summaries(0, Long.MAX_VALUE).forEach { add("summary $it") }
            store.minutes(0, Long.MAX_VALUE).forEach { add("minute $it") }
            store.hrv(0, Long.MAX_VALUE).forEach { add("hrv $it") }
            store.breathing(0, Long.MAX_VALUE).forEach { add("breathing $it") }
            store.motion(0, Long.MAX_VALUE).forEach { add("motion $it") }
            store.alerts(0, midnight(DAYS + 1)).forEach { add("alert $it") }
            store.manual(0, Long.MAX_VALUE).forEach { add("measured $it") }
            store.vo2s().forEach { add("vo2 $it") }
        }
    }

    private fun play(steps: List<Step>): Pair<Int, String>? {
        val alone = World().run {
            try {
                steps.mapIndexed { i, step ->
                    take(step)
                    wrong?.let { return i to it }
                    shown()
                }
            } finally {
                store.close()
            }
        }
        World().run {
            try {
                steps.forEachIndexed { i, step ->
                    take(step)
                    wrong?.let { return i to it }
                    if (step.again) readAgain()
                    val now = shown()
                    if (now != alone[i]) return i to difference(alone[i], now)
                }
            } finally {
                store.close()
            }
        }
        return null
    }

    private fun difference(alone: List<String>, now: List<String>): String {
        val lost = alone - now.toSet()
        val new = now - alone.toSet()
        return "${lost.size} lines are others:\n      ${lost.firstOrNull()?.take(700)}\n   became\n      ${new.firstOrNull()?.take(700)}"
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

    private fun stepsOf(seed: Int): List<Step> {
        val random = Random(seed)
        // With two bands on one day the hours of an import, of which only the number is known, can't be told from theirs.
        val bands = 1 + seed % 2
        return List(STEPS) {
            var at = random.nextInt(Act.entries.sumOf { it.weight })
            val act = Act.entries.first { a -> (at < a.weight).also { at -= a.weight } }
            Step(act, random.nextInt(DAYS), random.nextInt(6), (random.nextInt(4) / 3 + 1).coerceAtMost(bands), random.nextInt(8), again = random.nextInt(4) == 0, feet = bands == 1 && random.nextBoolean())
        }
    }

    private fun live(vararg seeds: Int) {
        val stories = LinkedHashSet<String>()
        var failed = 0
        for (seed in seeds) {
            val steps = stepsOf(seed)
            val (at, _) = play(steps) ?: continue
            failed++
            if (stories.size >= 6) continue
            val few = shortest(steps.take(at + 1))
            val (last, what) = play(few) ?: error("seed $seed doesn't go wrong every time")
            stories += few.take(last + 1).joinToString("\n  ", "seed $seed\n  ") + "\n  => $what"
        }
        if (failed > 0) fail(stories.joinToString("\n", "$failed of ${seeds.size}\n"))
    }

    // Of 200 lives, those that noticed most of the errors put into the code on purpose: 150 and 169 are the only ones where a day's total goes back and
    // the counter then loses what it was built from, and 81 the only one where two bands share a day that is worked out anew.
    @Test
    fun `reading the files again changes nothing, whatever came before`() =
        live(3, 10, 12, 17, 24, 26, 37, 39, 41, 58, 66, 74, 81, 85, 97, 103, 147, 150, 169, 172)

    private companion object {
        const val DAYS = 4
        const val STEPS = 30
    }
}
