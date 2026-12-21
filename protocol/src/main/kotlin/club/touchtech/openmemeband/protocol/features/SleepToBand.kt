package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * One night as worked out on the phone, for the band to show (8/41, Health.37). Null values are
 * unknown. The layout comes from the official app and hasn't been confirmed on a Band 10; see
 * docs/protocol/spec-activity-sync.md §9.
 */
public data class SleepToBand(
    /** Fell asleep and woke up, epoch seconds. */
    val start: Long,
    val end: Long,
    val zoneOffsetSeconds: Int,
    val asleepMinutes: Int,
    val avgHr: Int? = null,
    val avgSpo2: Int? = null,
    val score: Int? = null,
) {
    public fun encode(): ByteArray {
        require(end > start) { "Sleep ends before it starts" }
        require(asleepMinutes in 1..((end - start + 59) / 60).toInt()) { "Asleep $asleepMinutes min doesn't fit" }
        val detail = ProtoWriter()
            .uint(1, end - start)
            // Time to fall asleep, efficiency and breathing rate: not worked out here; 0 is "no data".
            .uint(2, 0)
            .uint(3, score ?: 0)
            .uint(4, 0)
            .uint(5, 0)
        val night = ProtoWriter()
            .message(1, ProtoWriter().sint(1, zoneOffsetSeconds / QUARTER_SECONDS))
            .uint(2, asleepMinutes * 60)
            .uint(3, start)
            .uint(4, end)
            .uint(5, avgHr ?: 0)
            .uint(6, avgSpo2 ?: 0)
            .message(7, detail)
        return ProtoWriter()
            .uint(1, ActivitySync.TYPE)
            .uint(2, SUB_WRITE)
            .message(ActivitySync.F_HEALTH, ProtoWriter().message(F_NIGHTS, ProtoWriter().message(1, night)))
            .toByteArray()
    }

    internal companion object {
        const val SUB_WRITE = 41
        private const val F_NIGHTS = 37
        private const val QUARTER_SECONDS = 15 * 60
    }
}
