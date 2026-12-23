package club.touchtech.openmemeband.protocol.activity

/** A stretch of a night's record in which the wrist moved, or didn't. [start] and [end] are Unix seconds. */
public data class MotionStretch(val start: Long, val end: Long, val moving: Boolean) {
    public val seconds: Int get() = (end - start).toInt()
}

/** The breaths a minute the band counted while the wrist was still, from [start] to [end]. */
public data class BreathingStretch(val start: Long, val end: Long, val rate: Int) {
    /**
     * Whether it lasted long enough for its [rate] to be believed. A breath takes some 4 seconds, so a few seconds hold one or
     * two: over real nights, 18% of the readings of under 10 seconds were within a breath of the night's middle, 75% of those of 1 to
     * 2 minutes and 92% of the longer ones.
     */
    public val counts: Boolean get() = end - start >= MIN_S

    public companion object {
        public const val MIN_S: Int = 60
    }
}

/** The part of these from [start] to [end]. */
public fun List<MotionStretch>.between(start: Long, end: Long): List<MotionStretch> =
    map { it.copy(start = maxOf(it.start, start), end = minOf(it.end, end)) }.filter { it.end > it.start }

/** The longest time without a movement between [start] and [end]. Null when there was none on record. */
public fun List<MotionStretch>.stillest(start: Long, end: Long): MotionStretch? = between(start, end).filterNot { it.moving }.maxByOrNull { it.seconds }

/** What an all-day sleep file says of movement and of breathing, oldest first. A time in neither kind of stretch wasn't recorded. */
public class SleepMotion internal constructor(public val stretches: List<MotionStretch>, public val breathing: List<BreathingStretch>)

/** How much someone moved over one night. */
public data class NightMotion(
    /** The seconds of the night the band kept a record of. */
    val seconds: Int,
    /** Those with movement in them. */
    val moving: Int,
    /** Separate movements: one that begins less than [APART_S] seconds after another is still the same. */
    val moves: Int,
    /** The longest time without any, in seconds. */
    val longestStill: Int,
) {
    public val perHour: Double get() = moves * 3600.0 / seconds

    /** Both together, for a night slept in more than one go. */
    public operator fun plus(other: NightMotion): NightMotion =
        NightMotion(seconds + other.seconds, moving + other.moving, moves + other.moves, maxOf(longestStill, other.longestStill))

    public companion object {
        /** Less than this on record, in seconds, doesn't describe a night. This app's choice. */
        public const val MIN_S: Int = 1_800

        /** This app's choice: between 20 and 60 seconds the count hardly changes. */
        public const val APART_S: Int = 30

        /** How much of a sleep [length] seconds long has a record of movement, when it is [seconds]. */
        public fun quality(seconds: Int, length: Long): MetricQuality =
            MetricQuality.of((seconds * 100L / maxOf(length, 1)).toInt(), seconds, minimum = MIN_S)

        /** The movement between [start] and [end], Unix seconds. Null when nothing is known of that time. */
        public fun compute(stretches: List<MotionStretch>, start: Long, end: Long): NightMotion? {
            val night = stretches.between(start, end)
            if (night.isEmpty()) return null
            val (moving, still) = night.partition { it.moving }
            return NightMotion(
                seconds = night.sumOf { it.seconds },
                moving = moving.sumOf { it.seconds },
                moves = moving.indices.count { i -> i == 0 || moving[i].start - moving[i - 1].end >= APART_S },
                longestStill = still.maxOfOrNull { it.seconds } ?: 0,
            )
        }
    }
}

/** What each packet of these kinds covers: the ten minutes that end at its time. */
private const val PACKET_S = 600

/** Packet times wander: a hole or an overlap of this many seconds is neither. */
private const val WANDER_S = 2

/** Breaths a minute a sleeping person can have. */
private val BREATHING_RATES = 4..40

/**
 * Reads the movement (0x00) and breathing (0x0A) packets of an all-day sleep file, as worked out from a Band 10's own nights
 * (spec-activity-sleep-workouts.md §2.5). The band closes a breathing reading when the wrist moves after a few still seconds, so each
 * is of the still stretch that ends there; one without such a stretch is left out, as nobody can tell how long it was.
 */
internal fun sleepMotion(packets: List<Packet>): SleepMotion {
    val stretches = motionStretches(packets)
    val still = stretches.filterNot { it.moving }.associateBy { it.end }
    val breathing = ArrayList<BreathingStretch>()
    for ((type, ts, payload) in packets) {
        if (type != 0x0A) continue
        val from = firstSecond(ts) ?: continue
        for (i in 0..payload.size - 4 step 4) {
            val rate = Bytes.u8(payload, i + 1)
            if (rate !in BREATHING_RATES) continue
            val at = from + (Bytes.u8(payload, i + 3) shr 4 shl 8 or Bytes.u8(payload, i))
            // Written a second after the movement begins, seldom a second before.
            val stretch = (at - 1..at + 1).mapNotNull(still::get).maxByOrNull { it.seconds } ?: continue
            breathing += BreathingStretch(stretch.start, stretch.end, rate)
        }
    }
    return SleepMotion(stretches, breathing.distinctBy { it.end }.sortedBy { it.end })
}

/** One 2-bit code a second, the first in the high bits: 2 is still, 0 and 1 are movement (what tells them apart isn't known). */
private fun motionStretches(packets: List<Packet>): List<MotionStretch> {
    val windows = packets.filter { (type, _, codes) -> type == 0x00 && codes.size == PACKET_S / 4 }
        .mapNotNull { (_, ts, codes) -> firstSecond(ts)?.let { it to codes } }.sortedBy { it.first }
    val out = ArrayList<MotionStretch>()
    for ((from, codes) in windows) for (i in 0 until PACKET_S) {
        val moving = when (Bytes.u8(codes, i / 4) shr (6 - i % 4 * 2) and 3) {
            2 -> false
            3 -> continue
            else -> true
        }
        val at = from + i
        val last = out.lastOrNull()
        when {
            last == null || at - last.end > WANDER_S -> out += MotionStretch(at, at + 1, moving)
            at < last.end -> Unit // The packet before told of this second.
            last.moving == moving -> out[out.lastIndex] = last.copy(end = at + 1)
            else -> {
                out[out.lastIndex] = last.copy(end = at)
                out += MotionStretch(at, at + 1, moving)
            }
        }
    }
    return out
}

private fun firstSecond(packetTime: Long): Long? = SleepParsers.epochMillis(packetTime)?.let { (it + 500) / 1000 - PACKET_S }
