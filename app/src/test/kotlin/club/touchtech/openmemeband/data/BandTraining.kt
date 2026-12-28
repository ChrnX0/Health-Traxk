package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.data.SimulatedBand.Telling
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The workout going on at a made-up Band 10, begun on the wrist or by the phone. What it does was read in the program of firmware
 * 3.2.7 (docs/protocol/spec-activity-sleep-workouts.md §7). No real band has been seen doing most of it yet.
 */
class BandTraining(private val band: SimulatedBand) {
    class Exercise(val sport: Int, val telling: Telling, val byPhone: Boolean, internal val from: Counters) {
        private var at = 0L

        /** When it began, on the clock of its seconds. Null while the wrist still counts 3, 2, 1. */
        @Volatile private var began: Long? = null

        /** Whether it goes on, and isn't only counted down to. */
        val counts get() = began != null
        val start get() = at / 1000

        /** Its end, should that be now. The seconds it counts go by faster than those on the wall, and one it has begun is a whole one. */
        val end get() = (at + (DelayClock.now() - (began ?: DelayClock.now())) / 1_000_000) / 1000 + 1

        internal fun begin() {
            at = System.currentTimeMillis()
            began = DelayClock.now()
        }

        /** The pulse of each second that wasn't paused. */
        val pulse = ArrayList<Int>()
        val kcal: Int get() = pulse.size / 8

        @Volatile var paused = false

        /** Whether the phone is told of a pause and of the end. One that wasn't there at the start hears nothing. */
        @Volatile var told = byPhone

        /** The last of each number the phone sent for the wrist (8/49), by its field. Of a workout the phone began, all there is to see. */
        val shown = ConcurrentHashMap<Int, Int>()

        /** The kilometres its screen announced, each with its pace. */
        val kilometres = CopyOnWriteArrayList<Pair<Int, Int>>()
    }

    @Volatile var exercise: Exercise? = null
        private set

    /** The one that has begun: none while the wrist counts 3, 2, 1. */
    private val going get() = exercise?.takeIf { it.counts }

    /** The second in which the last one of the wrist began, on the wall. */
    private var last = 0L

    /** The page that asks for the phone's position: that of a workout or, [before] one, the page it may begin from. A newer one takes its place. */
    private class Question(val sport: Int, val before: Boolean) {
        /** Whether its bars go by the places that the phone sends. Before a workout they only do so while no answer says how good the signal is. */
        @Volatile var byPlaces = !before

        /** Whether the phone has said anything since it was last asked. */
        @Volatile var answered = true
    }

    @Volatile private var question: Question? = null

    /** The bars of the GPS signal on the wrist, one after the other as they were shown: none to five. With none it goes on searching. */
    val bars = CopyOnWriteArrayList(listOf(0))

    /** How often it shook because a signal was found. */
    val finds get() = bars.zipWithNext().count { (before, after) -> before == 0 && after > 0 }

    /** Someone opens the page of [sport] on the wrist, from which it can begin. */
    fun open(sport: Int) {
        bars += 0
        ask(sport, before = true)
    }

    /** And leaves it without beginning. Of the pages of the sports that have no use for a position, none tells the band to stop asking. */
    fun leave() {
        bars += 0
        if (question?.sport in BY_GPS) question = null
    }

    /** Someone opens the page of a sport and begins at once. */
    fun start(sport: Int, telling: Telling) {
        val e = Exercise(sport, telling, byPhone = false, from = band.counters)
        exercise = e
        open(sport)
        band.after(COUNT_DOWN_MS) { begin(e) }
    }

    /**
     * Every page of a workout asks for the phone's position, whatever the sport: the one before the start, and the one of the
     * workout, no matter who began it. It asks as it opens and then every five seconds, whether it hears back or not, as a real band
     * was seen to do. One with a dark screen asks nothing; this one never goes dark.
     */
    private fun ask(sport: Int, before: Boolean) {
        val mine = Question(sport, before).also { question = it }
        fun again() {
            if (question !== mine) return
            // Five seconds without an answer, or nobody to ask.
            if (!mine.answered || !band.linked) mine.byPlaces = true
            mine.answered = false
            if (band.linked) band.send(8, 30) { it.message(10, Fields().message(25, Fields().int(1, sport).int(2, 2).int(3, sport))) }
            band.after(ASK_AGAIN_MS) { again() }
        }
        again()
    }

    /** The phone's answer (8/30). Only a yes with one of the three strengths counts as one. */
    fun answered(reply: Message?) {
        val page = question ?: return
        page.answered = true
        val strength = reply?.int(3)?.takeIf { it in 0..2 && reply.int(1) != REFUSED }
        if (strength != null) shows(page, strength * 2 + 1)
        if (page.before) page.byPlaces = strength == null
    }

    /** A place of the phone (8/48), with how good its signal was there. */
    fun place(place: Message?) {
        val page = question?.takeIf { it.byPlaces } ?: return
        shows(page, when (place?.int(1)) { 0 -> 2; 1 -> 4; 2 -> 5; else -> 0 })
    }

    private fun shows(page: Question, level: Int) {
        if (page.sport in BY_GPS) bars += level
    }

    private fun begin(e: Exercise) {
        if (exercise !== e) return
        // Its file is named by that second, and here the whole of the one before can go by within a single one.
        while (System.currentTimeMillis() / 1000 == last) Thread.sleep(10)
        e.begin()
        last = e.start
        e.told = band.linked
        say(e, 0)
        ask(e.sport, before = false)
        train(e)
    }

    /** 8/26: 0 it began, 1 it stands still, 2 it goes on, 3 it is over. The band says each once and never again. */
    private fun say(e: Exercise, status: Int) {
        if (!e.told) return
        band.send(8, 26) { it.message(10, Fields().message(20, Fields().int(1, now()).message(2, Fields().int(1, zone())).int(3, e.sport).int(4, status))) }
    }

    /** A second of the workout goes by. Whether a real band goes on counting aloud while it is paused isn't known; this one is silent. */
    private fun train(e: Exercise) {
        if (exercise !== e) return
        if (!e.paused) {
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

    /**
     * How long after the end the band lists the files of a workout. A real one had none yet after 5 s, and had them when it was asked again
     * 6 min later (2026-12-22). How long it takes in between isn't known.
     */
    @Volatile var filesAfterMs = 7_000L

    /**
     * Ended on the wrist. The band says so at once, but not which files it makes of it. It keeps none of one the phone began, nor of one
     * [tooShort], whose end it says all the same.
     */
    fun finish(tooShort: Boolean = false): BandWorkout {
        val e = checkNotNull(going)
        over()
        val done = BandWorkout(e.sport, e.start, e.end, e.pulse.toList(), e.kcal)
        say(e, 3)
        if (!e.byPhone && !tooShort) band.after(filesAfterMs) { band.memory.finish(done) }
        return done
    }

    private fun over() {
        exercise = null
        question = null
        bars += 0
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
                // The phone's needs no counting down.
                it.begin()
                exercise = it
                train(it)
                // Its page opens a moment after the answer.
                band.after(200) { if (exercise === it) ask(sport, before = false) }
            }
            e == null -> return 2
            what == 3 -> over()
            else -> e.paused = what == 1
        }
        return 0
    }

    fun answer(code: Int) = Fields().message(21, Fields().int(1, code).message(3, status()).int(5, 2))

    /** What is going on, as 8/29 tells it. A page that is only open is nothing yet. */
    fun status() = Fields().int(1, going?.sport ?: 0).int(2, now()).apply {
        going?.let { bool(5, it.paused).bool(6, it.sport !in BY_GPS) }
    }.int(7, 2).apply { going?.let { bool(8, it.byPhone) } }

    /** 8/49. What is left out stays as it was, except the pace of the moment. A kilometre is announced once it comes with its time and its pace. */
    fun show(numbers: Message?) {
        val e = exercise?.takeIf { it.byPhone } ?: return
        val said = numbers?.fields.orEmpty().mapNotNull { (field, value) -> (value as? Long)?.let { field to it.toInt() } }.toMap()
        e.shown += said
        if (PACE !in said) e.shown[PACE] = 0
        if (said.getOrDefault(12, 0) > 0 && said.getOrDefault(13, 0) > 0) said[DISTANCE]?.let { e.kilometres += it / 1_000 to said.getValue(13) }
    }

    /** The phone went out of reach, and its signal with it: one that it began ends right there. */
    fun lost() {
        bars += 0
        if (exercise?.byPhone == true) over()
    }

    /** The phone is back. For its position the band says once more that a workout outdoors begins, as if it were now. */
    fun found() {
        val e = going?.takeIf { !it.byPhone && it.sport in BY_GPS } ?: return
        e.told = true
        say(e, 0)
    }

    private fun now() = (System.currentTimeMillis() / 1000).toInt()

    /** Its time zone in quarters of an hour, as a number that may be negative goes in a message. */
    private fun zone() = (ZonedDateTime.now().offset.totalSeconds / 900).let { (it shl 1) xor (it shr 31) }

    companion object {
        /** Fields of 8/49. */
        const val SECONDS = 1
        const val PULSE = 2
        const val KCAL = 3
        const val DISTANCE = 4
        const val PACE = 5

        /** From the touch that begins one on the wrist to its start: no touch goes past it. */
        const val COUNT_DOWN_MS = 3_000L

        /** What the phone answers when it may not say where it is. */
        private const val REFUSED = 3
        const val ASK_AGAIN_MS = 5_000L

        /** The sports it can be told to begin. */
        val SPORTS = setOf(399, 499) + (1..9) + (11..16) + (100..115) + (200..207) + (300..333) + (400..412) + (500..511) + (600..627) +
            (700..710) + (800..812) + (900..904) + (10_000..10_002)

        /** Those it wants the phone's position for. */
        val BY_GPS = setOf(1, 2, 4, 5, 6, 10, 15, 17)
    }
}
