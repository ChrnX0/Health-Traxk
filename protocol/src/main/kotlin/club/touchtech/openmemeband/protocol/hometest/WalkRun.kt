package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.hometest.SixMinuteWalk.DURATION_MS

/**
 * One [SixMinuteWalk], from the look for the phone's place to the pulse a minute after the end. With a [lengthM] it is a [CourseWalk], and without one the
 * satellites measure it. All moments are milliseconds of the same clock, one that goes on while the phone sleeps.
 */
public class WalkRun(lengthM: Double? = null) {
    public var lengthM: Double? = lengthM
        private set

    public enum class Stage {
        LOOKING,
        COUNTDOWN,
        WALKING,

        /** Standing still for the pulse of a minute after. */
        RECOVERY,
        OVER,
    }

    public data class Now(
        public val stage: Stage,
        /** Until the next stage, when that comes by itself. */
        public val leftMs: Long? = null,
        /** How far off the phone's place may be, by its own word. Null while it has none. */
        public val accuracyM: Double? = null,
        public val mayBegin: Boolean = false,
        /** So far, and never fewer than were told before, unless a tap was taken back. Null while nothing is known, which on a measured course is until its first end. */
        public val metres: Double? = null,
        public val lengths: Int? = null,
        public val resting: Boolean = false,
    )

    public data class Result(
        /** Null when neither satellites nor taps told anything. */
        public val walked: Walked?,
        public val body: WalkBody.Told,
        public val lengths: Int? = null,
    )

    private val meter = WalkMeter()
    private val body = WalkBody()

    /** The places of the last seconds, and whether they are sure enough to begin. */
    private var latest = emptyList<WalkFix>()
    private var known = false
    private var course: CourseWalk? = null
    private var start: Long? = null
    private var skipped = false
    private var shown = 0.0
    private val cues = SixMinuteWalk.Cues()

    public fun place(fix: WalkFix) {
        meter.add(fix)
        val before = latest.filter { it.ms > fix.ms - KNOWN_MS }
        latest = before + fix
        val worst = latest.maxOf { it.place.accuracyM ?: Float.MAX_VALUE }
        // Near the limit it would otherwise be known and lost again with every second, just when somebody is about to press the button.
        known = if (known && before.isNotEmpty()) worst <= STILL_SURE_M else latest.size >= KNOWN && worst <= SURE_M
    }

    public fun told(ms: Long, stats: RealtimeStats): Unit = body.add(ms, stats)

    /** It will be measured in another way, as long as it hasn't begun. What the band told stays. */
    public fun measure(lengthM: Double?) {
        if (start == null) this.lengthM = lengthM
    }

    /** Returns whether the countdown began: not before the phone knows its place, and only once. */
    public fun begin(ms: Long): Boolean {
        if (start != null || !mayBegin(ms)) return false
        start = ms + COUNTDOWN_MS
        course = lengthM?.let { CourseWalk(it, ms + COUNTDOWN_MS) }
        return true
    }

    /** As in [CourseWalk.doubtful]. */
    public val doubtful: Int? get() = course?.doubtful

    /** An end of the measured course was reached. Returns whether it counts. */
    public fun turn(ms: Long): Boolean {
        val start = start ?: return false
        return ms in start..start + DURATION_MS && course?.turn(ms) == true
    }

    public fun takeBack() {
        course?.takeBack()
        // Its metres were never walked.
        shown = 0.0
    }

    /** An end was left out by whoever tapped them, see [CourseWalk.putIn]. */
    public fun putIn() {
        course?.putIn()
    }

    /** None was left out: somebody rested, see [CourseWalk.leaveIt]. */
    public fun leaveIt() {
        course?.leaveIt()
    }

    /** Doesn't wait for the pulse of a minute after. The walk itself can't be cut short: who gets tired rests, and the clock goes on. */
    public fun skip(ms: Long) {
        if (start?.let { ms >= it + DURATION_MS } == true) skipped = true
    }

    public fun at(ms: Long): Now {
        val accuracy = latest.lastOrNull()?.takeIf { ms - it.ms < KNOWN_MS }?.place?.accuracyM?.toDouble()
        val start = start ?: return Now(Stage.LOOKING, null, accuracy, mayBegin(ms))
        val end = start + DURATION_MS
        val stage = when {
            ms < start -> Stage.COUNTDOWN
            ms < end -> Stage.WALKING
            skipped || ms >= end + RECOVERY_MS -> Stage.OVER
            else -> Stage.RECOVERY
        }
        val left = when (stage) {
            Stage.COUNTDOWN -> start - ms
            Stage.WALKING -> end - ms
            Stage.RECOVERY -> end + RECOVERY_MS - ms
            else -> null
        }
        return Now(stage, left, accuracy, false, metres(start, minOf(ms, end)), course?.lengths, stage == Stage.WALKING && restingSince(start) != null)
    }

    /** What has to be said by now, once. */
    public fun cue(ms: Long): SixMinuteWalk.Cue? {
        val start = start?.takeIf { ms >= it } ?: return null
        return cues.at(ms - start, restingSince(start)?.minus(start))
    }

    /** Null before the end of the walk. A few seconds later it is as exact as it gets, but for the pulse of a minute after. */
    public fun result(ms: Long): Result? {
        val start = start ?: return null
        val end = start + DURATION_MS
        if (ms < end) return null
        val course = course
        val walked = if (course == null) meter.walked(start, end) else course.lengths.takeIf { it > 0 }?.let { lengths ->
            val grade = if (course.doubtful == null) MetricQuality.Grade.GOOD else MetricQuality.Grade.FAIR
            Walked(course.metres(end), course.minutes(end), null, null, null, MetricQuality(grade, lengths, 100))
        }
        return Result(walked, body.told(start, end), course?.lengths)
    }

    private fun mayBegin(ms: Long): Boolean = lengthM != null || known && latest.last().ms > ms - KNOWN_MS

    private fun metres(start: Long, now: Long): Double? {
        val course = course
        val metres = if (course != null) course.metres(now).takeIf { course.lengths > 0 } else latest.lastOrNull()?.let { meter.walked(start, minOf(now, it.ms))?.metres }
        shown = maxOf(shown, metres ?: return null)
        return shown
    }

    private fun restingSince(start: Long): Long? = latest.lastOrNull()?.takeIf { lengthM == null }?.let { meter.restingSince(start, it.ms) }

    public companion object {
        /** Time to put the phone away and stand at the start. */
        public const val COUNTDOWN_MS: Long = 10_000

        /** A minute, and what may pass until the band says its next word. */
        public const val RECOVERY_MS: Long = 66_000

        /** The phone knows its place when for five seconds it was never more than fifteen metres off, as in the walks that proved the satellites' measure. */
        public const val SURE_M: Float = 15f
        private const val STILL_SURE_M = 25f
        private const val KNOWN_MS = 5_000L
        private const val KNOWN = 4
    }
}
