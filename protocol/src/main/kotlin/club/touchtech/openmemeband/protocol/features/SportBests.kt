package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * The longest and the furthest workout of some sports, for the band to tell of a new record in the middle of one (8/52, Health.44). Of each number it
 * keeps the larger of what it has and what comes, so one that it took can't be lowered or taken back, and it answers nothing. See
 * docs/protocol/spec-band-settings-extra.md, section 13.
 */
public data class SportBests(val of: List<Best>) {
    /** A number that nobody knows is 0, which is never larger than what the band has. */
    public data class Best(val sport: Int, val seconds: Int, val metres: Int)

    public fun encode(): ByteArray {
        require(of.isNotEmpty()) { "Nothing to tell" }
        require(of.map { it.sport }.distinct().size == of.size) { "A sport comes twice" }
        val entries = ProtoWriter()
        of.forEach { best ->
            require(best.sport in SPORTS) { "The band tells of no record in the sport ${best.sport}" }
            require(best.seconds >= 0 && best.metres >= 0) { "Less than nothing" }
            entries.message(1, ProtoWriter().uint(1, best.sport).uint(2, best.seconds).uint(3, best.metres))
        }
        return ProtoWriter()
            .uint(1, ActivitySync.TYPE)
            .uint(2, SUB_WRITE)
            .message(ActivitySync.F_HEALTH, ProtoWriter().message(F_BESTS, entries))
            .toByteArray()
    }

    public companion object {
        /** Outdoor run, outdoor walk, treadmill and outdoor ride: in no other does the band tell of a new record. */
        public val SPORTS: List<Int> = listOf(1, 2, 3, 6)

        internal const val SUB_WRITE = 52
        private const val F_BESTS = 44
    }
}
