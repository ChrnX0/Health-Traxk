package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt

/**
 * The record of a workout the phone started. The band keeps no file of one, and counts from nought again at every
 * order to start, so the phone adds up what it says message by message. Outdoors the distance is the phone's own.
 *
 * Not thread safe. The times called `at` are milliseconds of a clock that goes on while the phone sleeps.
 */
public class PhoneRecord(
    /** Where it goes on from. A new one has only a sport and a beginning. */
    from: Saved,
    private val measures: Measures,
    /** Where each heart-rate zone starts, as in [LiveSession]. */
    limits: List<Int>?,
) {
    /** What the sport lets us measure: distance by steps [onFoot], distance [byGps] outdoors. */
    public data class Measures(val onFoot: Boolean, val byGps: Boolean)

    /** A number the band counts up: the [total] of the workout and what the band said [last]. */
    public data class Count(val total: Int, val last: Int) {
        /** Less than last time means that the band has begun again from nought. */
        internal fun next(now: Int, counts: Boolean) = Count(if (counts) total + (if (now < last) now else now - last) else total, now)
    }

    /** What [save] writes down. [beganAt] is [start] (seconds since 1970) on the steady clock. */
    public data class Saved(
        val sport: Int,
        val start: Long,
        val beganAt: Long,
        /** When it would have begun without its pauses. */
        val startedAt: Long = beganAt,
        val pausedAt: Long? = null,
        /** The last sign of it. */
        val seen: Long = beganAt,
        val metres: Double? = null,
        /** Where the phone was by then. */
        val place: PhoneFix? = null,
        val calories: Count? = null,
        val steps: Count? = null,
        val walked: Count? = null,
        val minHeartRate: Int? = null,
        val session: LiveSession.Saved? = null,
    )

    /** One second of it. [speed] is in metres a second, [cadence] in steps a minute, [time] in seconds since 1970. */
    public data class Reading(val time: Long, val heartRate: Int?, val speed: Double?, val cadence: Int?)

    public data class Totals(
        /** Without the pauses. */
        val seconds: Int,
        val end: Long,
        val distanceM: Int?,
        val calories: Int?,
        val averageHeartRate: Int?,
        val maxHeartRate: Int?,
        val minHeartRate: Int?,
        val steps: Int?,
        val paceSeconds: Int?,
        val cadence: Int?,
    )

    private class Point(val at: Long, val metres: Double?, val steps: Int?)

    public val sport: Int = from.sport
    public val start: Long = from.start
    private val beganAt = from.beganAt

    /** When it would have begun without its pauses. */
    public var startedAt: Long = from.startedAt
        private set
    public var pausedAt: Long? = from.pausedAt
        private set

    /** The last sign of it: a message of the band, a press here, or a step of the way. */
    public var seen: Long = from.seen
        private set

    private val live = LiveSession(limits, from.session)
    private val meter = RouteMeter(if (measures.onFoot) FASTEST_ON_FOOT else FASTEST, from.metres ?: 0.0, from.place)

    private var calories = from.calories
    private var steps = from.steps

    /** Metres by the band's steps, since the phone last knew where it was. */
    private var walked = from.walked
    private var placedAt: Long? = null

    /** What the steps added where the phone didn't know its place. */
    private var unplaced = 0.0
    private var metres = from.metres

    private var heartRate: Int? = null
    private var pulseAt = 0L
    private var minHeartRate = from.minHeartRate
    private var heardAt: Long? = null

    /** The last few seconds, for the speed of the moment. */
    private val window = ArrayDeque<Point>()
    private val readings = mutableListOf<Reading>()
    private var readAt: Long? = null

    /** Kilometres finished, how many of them the wrist was told of, and when the last one ended. */
    private var kilometres = live.snapshot().splits.size
    private var told = kilometres
    private var kilometreAt = 0L

    public val paused: Boolean get() = pausedAt != null

    /** Seconds at it, without the pauses. */
    public fun seconds(at: Long): Int = ((minOf(at, pausedAt ?: at) - startedAt) / 1000).toInt()

    /** The band's message of this second. */
    public fun heard(at: Long, stats: WorkoutMessage.Stats) {
        seen = at
        heardAt = at
        stats.heartRate?.let { beats(at, it) }
        calories = calories.next(stats.calories)
        if (measures.onFoot) {
            steps = steps.next(stats.steps)
            walked = walked.next(stats.distanceM)
        }
        if (paused) return
        note(at, WorkoutMessage.Stats(stats.heartRate, null, steps?.total, null, stats.raw))
    }

    /** A pulse from elsewhere, for as long as the band sends no message of this workout. It is no sign that it goes on. */
    public fun pulse(at: Long, heartRate: Int) {
        beats(at, heartRate)
        if (!paused) note(at, WorkoutMessage.Stats(heartRate, null, steps?.total, null))
    }

    /** The band says that it runs. */
    public fun alive(at: Long) {
        seen = at
    }

    /** Where the phone is. Returns whether the route goes through here. */
    public fun fix(at: Long, fix: PhoneFix): Boolean {
        if (!measures.byGps || paused) return false
        val known = meter.last
        val before = meter.metres
        val step = meter.add(fix)
        if (meter.last === known) return false
        // Out of sight it went the straight line, or further if the steps say so.
        if (lost(at)) unplaced += maxOf(0.0, metresWalked() - (meter.metres - before))
        walked = walked?.copy(total = 0)
        placedAt = at
        if (step) seen = at
        measure(at)
        // Out of the band's reach the phone's own readings are all there is.
        if (heardAt.let { it == null || at - it > SILENT_MS }) note(at, WorkoutMessage.Stats(null, null, null, null))
        return step
    }

    public fun pause(at: Long) {
        if (paused) return
        if (lost(at)) unplaced += metresWalked()
        walked = walked?.copy(total = 0)
        placedAt = null
        meter.interrupt()
        pausedAt = at
        live.pause()
        window.clear()
    }

    public fun resume(at: Long) {
        startedAt += at - (pausedAt ?: return)
        seen = at
        pausedAt = null
        live.resume()
    }

    /** What the wrist is to show now. A kilometre just finished is told once. */
    public fun numbers(at: Long): PhoneNumbers {
        val now = live.snapshot()
        val seconds = seconds(at)
        val way = metres?.toInt()
        val news = kilometres > told && at - kilometreAt <= NEWS_MS
        told = kilometres
        return PhoneNumbers(
            seconds = seconds,
            heartRate = heartRate?.takeIf { at - pulseAt <= PULSE_OLD_MS },
            calories = calories?.total,
            distanceM = way,
            paceSeconds = now.paceSeconds,
            averagePaceSeconds = way?.takeIf { it >= FIRST_METRES }?.let { (seconds * 1000L / it).toInt() },
            steps = steps?.total,
            strideCm = stride(now),
            cadence = now.cadence,
            kilometreSeconds = if (news) now.splits.last().seconds else null,
        )
    }

    /** The readings since the last call. */
    public fun readings(): List<Reading> = readings.toList().also { readings.clear() }

    /** Average, zones, effort, pace and splits so far. */
    public fun snapshot(): LiveSession.Snapshot = live.snapshot()

    /** All of it, had it ended [at] that moment. */
    public fun totals(at: Long): Totals {
        val now = live.snapshot()
        val seconds = seconds(at)
        val way = metres?.toInt()
        return Totals(
            seconds = seconds,
            end = wall(at),
            distanceM = way,
            calories = calories?.total,
            averageHeartRate = now.averageHeartRate,
            maxHeartRate = now.maxHeartRate,
            minHeartRate = minHeartRate,
            steps = steps?.total,
            paceSeconds = way?.takeIf { measures.onFoot && it > 0 }?.let { (seconds * 1000L / it).toInt() },
            cadence = steps?.takeIf { seconds > 0 }?.let { (it.total * 60L / seconds).toInt() },
        )
    }

    /** Shorter than this Mi Fitness and the band throw a workout away. */
    public fun worthKeeping(at: Long): Boolean = seconds(at) >= 60 || (metres ?: 0.0) >= 100

    /** What it takes for another record to go on from here. */
    public fun save(): Saved = Saved(
        sport, start, beganAt, startedAt, pausedAt, seen, metres, meter.last, calories, steps, walked?.copy(total = 0), minHeartRate, live.save(),
    )

    private fun beats(at: Long, bpm: Int) {
        heartRate = bpm
        pulseAt = at
        if (!paused) minHeartRate = minOf(minHeartRate ?: bpm, bpm)
    }

    private fun wall(at: Long) = start + (at - beganAt) / 1000

    private fun Count?.next(now: Int?) = if (now == null) this else (this ?: Count(0, 0)).next(now, counts = !paused)

    private fun metresWalked() = (walked?.total ?: 0).toDouble()

    private fun lost(at: Long) = placedAt.let { it == null || at - it > LOST_MS }

    private fun measure(at: Long) {
        if (metres == null && placedAt == null && walked == null) return
        metres = meter.metres + unplaced + if (lost(at)) metresWalked() else 0.0
    }

    /** Takes down how it stands this second. */
    private fun note(at: Long, stats: WorkoutMessage.Stats) {
        measure(at)
        live.add(at, stats.copy(distanceM = metres?.toInt()))
        val finished = live.snapshot().splits.size
        if (finished > kilometres) {
            kilometres = finished
            kilometreAt = at
        }
        window.addLast(Point(at, metres, stats.steps))
        while (at - window.first().at > WINDOW_MS) window.removeFirst()
        val time = wall(at)
        if (time == readAt) return
        readAt = time
        readings += Reading(time, stats.heartRate, perSecond { it.metres }, perSecond { it.steps?.toDouble() }?.let { (it * 60).roundToInt() })
    }

    private fun perSecond(of: (Point) -> Double?): Double? {
        val first = window.first()
        val last = window.last()
        val millis = last.at - first.at
        if (millis < MIN_WINDOW_MS) return null
        return ((of(last) ?: return null) - (of(first) ?: return null)) * 1000 / millis
    }

    private fun stride(now: LiveSession.Snapshot): Int? {
        val pace = now.paceSeconds ?: return null
        val cadence = now.cadence?.takeIf { it > 0 } ?: return null
        return (1000.0 / pace * 60 / cadence * 100).roundToInt()
    }

    private companion object {
        /** Metres a second. Sprinters reach 12; downhill on a bike or on skis it is more. */
        const val FASTEST_ON_FOOT = 12.0
        const val FASTEST = 35.0

        /** The band speaks and the phone looks for its place once a second. */
        const val SILENT_MS = 5_000L
        const val LOST_MS = 5_000L

        const val WINDOW_MS = 10_000L
        const val MIN_WINDOW_MS = 3_000L

        /** A pulse older than this is not the one of now. */
        const val PULSE_OLD_MS = 20_000L
        const val NEWS_MS = 10_000L

        /** Over fewer metres an average pace says nothing. */
        const val FIRST_METRES = 50
    }
}
