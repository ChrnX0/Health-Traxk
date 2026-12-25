package club.touchtech.openmemeband.protocol.activity

/** A stretch of a night's record in which the wrist moved, or didn't. [start] and [end] are Unix seconds. */
public data class MotionStretch(val start: Long, val end: Long, val moving: Boolean) {
    public val seconds: Int get() = (end - start).toInt()
}

/** The part of these from [start] to [end]. */
public fun List<MotionStretch>.between(start: Long, end: Long): List<MotionStretch> =
    map { it.copy(start = maxOf(it.start, start), end = minOf(it.end, end)) }.filter { it.end > it.start }

/** The longest time without a movement between [start] and [end]. Null when there was none on record. */
public fun List<MotionStretch>.stillest(start: Long, end: Long): MotionStretch? = between(start, end).filterNot { it.moving }.maxByOrNull { it.seconds }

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

/**
 * Reads the movement (0x00) packets of an all-day sleep file, as worked out from a Band 10's own nights and from the program of firmware 3.2.7
 * (spec-activity-sleep-workouts.md §2.5): one 2-bit code a second, the first in the high bits. 2 is still, 1 is light movement, 0 is strong
 * movement or a wrist that turned.
 */
internal fun motionStretches(packets: List<Packet>): List<MotionStretch> {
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
