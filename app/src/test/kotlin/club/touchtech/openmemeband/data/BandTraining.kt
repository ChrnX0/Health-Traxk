package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.data.SimulatedBand.Telling
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The workout going on at a made-up Band 10, begun on the wrist or by the phone. What it does was read in the program of firmware
 * 3.2.7 (docs/protocol/spec-activity-sleep-workouts.md §7). No real band has been seen doing most of it yet.
 */
class BandTraining(private val band: SimulatedBand) {
    class Exercise(val sport: Int, val telling: Telling, val byPhone: Boolean, internal val from: Counters) {
        private val at = System.currentTimeMillis()
        private val began = DelayClock.now()
        val start = at / 1000

        /** Its end, should that be now. The seconds it counts go by faster than those on the wall, and one it has begun is a whole one. */
        val end get() = (at + (DelayClock.now() - began) / 1_000_000) / 1000 + 1

        /** The pulse of each second that wasn't paused. */
        val pulse = ArrayList<Int>()
        val kcal: Int get() = pulse.size / 8

        @Volatile var paused = false

        /** The phone was asked for its position and has not answered. The band waits with the start. */
        @Volatile var asking = !byPhone

        /** Whether the phone is told of a pause and of the end. One that wasn't there at the start hears nothing. */
        @Volatile var told = byPhone

        /** The last of each number the phone sent for the wrist (8/49), by its field. Of a workout the phone began, all there is to see. */
        val shown = ConcurrentHashMap<Int, Int>()

        /** The kilometres its screen announced, each with its pace. */
        val kilometres = CopyOnWriteArrayList<Pair<Int, Int>>()
    }

    @Volatile var exercise: Exercise? = null
        private set

    /** The second in which the last one of the wrist began, on the wall. */
    private var last = 0L

    /** Someone begins one on the wrist. The band then asks for the phone's position, whatever the sport, until it hears back. */
    fun start(sport: Int, telling: Telling) {
        // Its file is named by that second, and here the whole of the one before can go by within a single one.
        while (System.currentTimeMillis() / 1000 == last) Thread.sleep(10)
        val e = Exercise(sport, telling, byPhone = false, from = band.counters)
        last = e.start
        exercise = e
        ask(e)
        train(e)
    }

    private fun ask(e: Exercise) {
        if (exercise !== e || !e.asking) return
        if (!band.onLine) return begin(e)
        band.send(8, 30) { it.message(10, Fields().message(25, Fields().int(1, e.sport).int(2, 1).int(2, 2).int(3, e.sport))) }
        band.after(1_000) { ask(e) }
    }

    /** The phone answered the question for its position. */
    fun located() {
        exercise?.takeIf { it.asking }?.let(::begin)
    }

    private fun begin(e: Exercise) {
        e.asking = false
        e.told = band.linked
        say(e, 0)
    }

    /** 8/26: 0 it began, 1 it stands still, 2 it goes on, 3 it is over. The band says each once and never again. */
    private fun say(e: Exercise, status: Int, files: List<ActivityFile> = emptyList()) {
        if (!e.told) return
        band.send(8, 26) { out ->
            val body = Fields().int(1, now()).int(3, e.sport).int(4, status)
            if (files.isNotEmpty()) body.bytes(5, files.fold(ByteArray(0)) { all, file -> all + file.id.toBytes() })
            out.message(10, Fields().message(20, body))
        }
    }

    /** A second of the workout goes by. Whether a real band goes on counting aloud while it is paused isn't known; this one is silent. */
    private fun train(e: Exercise) {
        if (exercise !== e) return
        if (!e.asking && !e.paused) {
            val counters = band.counters
            e.pulse += counters.heartRate
            if (e.byPhone) {
                val steps = counters.steps - e.from.steps
                band.send(8, 50) { it.message(10, Fields().message(42, Fields().int(1, counters.heartRate).int(2, e.kcal).int(3, steps).int(4, steps * 7 / 10))) }
            } else if (e.telling != Telling.NOTHING) {
                band.send(8, 50) { it.message(10, Fields().message(42, Fields().int(1, if (e.telling == Telling.NUMBERS) counters.heartRate else 0).int(2, e.kcal))) }
            }
        }
        band.after(1_000) { train(e) }
    }

    fun pause() = checkNotNull(exercise).let { it.paused = true; say(it, 1) }

    fun resume() = checkNotNull(exercise).let { it.paused = false; say(it, 2) }

    /** Ended on the wrist. The band writes the files down at once and says which they are; it keeps none of one the phone began. */
    fun finish(): BandWorkout {
        val e = checkNotNull(exercise)
        exercise = null
        val done = BandWorkout(e.sport, e.start, e.end, e.pulse.toList(), e.kcal)
        say(e, 3, if (e.byPhone) emptyList() else band.memory.finish(done))
        return done
    }

    /** An order of the phone (8/26): 0 begin, 1 pause, 2 go on, 3 end. Returns the code of the answer. What it changes isn't told apart from that. */
    fun obey(order: Message?): Int {
        val sport = order?.int(3) ?: 0
        val what = order?.int(4) ?: 0
        val e = exercise
        when {
            sport !in SPORTS -> return 4
            e != null && !e.byPhone -> return 1
            // With one of the phone's going it says yes, and that one goes on.
            what == 0 -> if (e == null) Exercise(sport, Telling.NUMBERS, byPhone = true, from = band.counters).let {
                exercise = it
                train(it)
            }
            e == null -> return 2
            what == 3 -> exercise = null
            else -> e.paused = what == 1
        }
        return 0
    }

    fun answer(code: Int) = Fields().message(21, Fields().int(1, code).message(3, status()).int(5, 2))

    /** What is going on, as 8/29 tells it. */
    fun status() = Fields().int(1, exercise?.sport ?: 0).int(2, now()).apply {
        exercise?.let { bool(5, it.paused).bool(6, it.sport !in BY_GPS) }
    }.int(7, 2).apply { exercise?.let { bool(8, it.byPhone) } }

    /** 8/49. What is left out stays as it was, except the pace of the moment. A kilometre is announced once it comes with its time and its pace. */
    fun show(numbers: Message?) {
        val e = exercise?.takeIf { it.byPhone } ?: return
        val said = numbers?.fields.orEmpty().mapNotNull { (field, value) -> (value as? Long)?.let { field to it.toInt() } }.toMap()
        e.shown += said
        if (PACE !in said) e.shown[PACE] = 0
        if (said.getOrDefault(12, 0) > 0 && said.getOrDefault(13, 0) > 0) said[DISTANCE]?.let { e.kilometres += it / 1_000 to said.getValue(13) }
    }

    /** The phone went out of reach: one that it began ends right there. */
    fun lost() {
        if (exercise?.byPhone == true) exercise = null
    }

    /** The phone is back. For its position the band says once more that a workout outdoors begins, as if it were now. */
    fun found() {
        val e = exercise?.takeIf { !it.byPhone && !it.asking && it.sport in BY_GPS } ?: return
        e.told = true
        say(e, 0)
    }

    private fun now() = (System.currentTimeMillis() / 1000).toInt()

    companion object {
        /** Fields of 8/49. */
        const val SECONDS = 1
        const val PULSE = 2
        const val KCAL = 3
        const val DISTANCE = 4
        const val PACE = 5

        /** The sports it can be told to begin. */
        val SPORTS = setOf(399, 499) + (1..9) + (11..16) + (100..115) + (200..207) + (300..333) + (400..412) + (500..511) + (600..627) +
            (700..710) + (800..812) + (900..904) + (10_000..10_002)

        /** Those it wants the phone's position for. */
        val BY_GPS = setOf(1, 2, 4, 5, 6, 10, 15, 17)
    }
}
