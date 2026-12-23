package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/** How hard the motor turns. The band counts down from strong; a pause carries 0 too. */
public enum class VibrationStrength(internal val code: Int) { STRONG(0), MEDIUM(1), LIGHT(2) }

/** One stretch of a rhythm: the motor on at [strength] for [ms], or still when [strength] is null. */
public data class VibrationSegment(val ms: Int, val strength: VibrationStrength? = VibrationStrength.STRONG)

/** One event type (call, notification, alarm…) and the vibration pattern the band uses for it; 0 is the band's default. */
public data class VibrationAssignment(
    val eventType: Int,
    val patternId: Int,
    /** Field 3: a bit for each of the band's own patterns this event can use; see [builtIns]. */
    val builtInMask: Long? = null,
) {
    /** The ids of the band's own patterns this event can use, in the band's order. */
    val builtIns: List<Int> get() = Vibration.builtInsIn(builtInMask ?: 0)
}

/** A pattern stored on the band (built-in or user-made). The band never sends its on/off segments back. */
public data class StoredVibration(val id: Int, val name: String, val eventType: Int?) {
    val builtIn: Boolean get() = Vibration.isBuiltIn(id)
}

/** The band's answer to 2/46 (System.38). */
public data class VibrationSettings(
    val assignments: List<VibrationAssignment>,
    /** Field 2; treat a missing value as 50. */
    val maxPatterns: Int?,
    val patterns: List<StoredVibration>,
    /** Field 4: which generation of the vibration settings the band has; 2 on a Band 10. */
    val version: Int?,
    /** Field numbers beyond the four the spec knows, for the log. */
    val otherFields: List<Int> = emptyList(),
) {
    val builtInIds: List<Int> get() = patterns.filter { it.builtIn }.map { it.id }
    val customIds: List<Int> get() = patterns.filterNot { it.builtIn }.map { it.id }

    /** Whether a rhythm can have weaker stretches. Mi Fitness offers them only to this version. */
    val hasStrength: Boolean get() = version == 2
}

/**
 * Vibration patterns (System commands, type 2): read (2/46), play now without storing (2/59), stop
 * (2/103), store a pattern (2/58), rename it (2/60), delete it (2/61) and pick the pattern for an
 * event type (2/47). See docs/protocol/spec-vibration.md.
 */
public object Vibration {
    /** 2/46: an empty request; the band answers 2/46 with System.38. */
    public fun request(): ByteArray = ProtoWriter().uint(1, Alerts.TYPE_SYSTEM).uint(2, SUB_LIST).toByteArray()

    /** Durations that alternate motor on, off, on… starting with on, all strong. */
    public fun alternating(durationsMs: List<Int>): List<VibrationSegment> =
        durationsMs.mapIndexed { i, ms -> VibrationSegment(ms, VibrationStrength.STRONG.takeIf { i % 2 == 0 }) }

    /**
     * 2/59: plays [rhythm] on the band now, nothing stored.
     *
     * Only hard limits are enforced (≤ [MAX_SEGMENTS] segments, each 1..[MAX_SEGMENT_MS] ms, ≤
     * [MAX_TOTAL_MS] in all). Mi Fitness records in steps of 100 ms; the band played 80 and 120 ms
     * as they are, so durations are sent as given.
     */
    public fun play(rhythm: List<VibrationSegment>): ByteArray {
        val play = ProtoWriter()
        addSegments(play, F_SEGMENTS, rhythm)
        return command(SUB_PLAY, F_PLAY, play)
    }

    /**
     * 2/59 with field 2: plays the pattern [patternId], which the band already has, as it would for [eventType].
     * The message and the firmware's log ("test vib id type") have room for it, but no band was seen doing it yet.
     */
    public fun playStored(eventType: Int, patternId: Int): ByteArray {
        require(patternId > 0) { "Bad pattern id $patternId" }
        return command(SUB_PLAY, F_PLAY, ProtoWriter().message(F_PLAY_STORED, ProtoWriter().uint(1, eventType).uint(2, patternId)))
    }

    /** 2/103: the band stops vibrating now. */
    public fun stop(): ByteArray = ProtoWriter().uint(1, Alerts.TYPE_SYSTEM).uint(2, SUB_STOP).toByteArray()

    /** 2/47: the band uses stored pattern [patternId] for [eventType]; 0 is its default. */
    public fun assign(eventType: Int, patternId: Int): ByteArray {
        require(patternId >= 0) { "Bad pattern id $patternId" }
        // Both fields are written even when 0.
        return command(SUB_ASSIGN, F_ASSIGN, ProtoWriter().uint(1, eventType).uint(2, patternId))
    }

    /** 2/58: stores [rhythm] under [id], which must be free ([freeId]). */
    public fun create(id: Int, name: String, rhythm: List<VibrationSegment>, eventType: Int): ByteArray {
        requireOwn(id)
        require(name.isNotBlank()) { "No name" }
        val pattern = ProtoWriter().uint(1, id).string(2, name)
        addSegments(pattern, 3, rhythm)
        return command(SUB_CREATE, F_PATTERN, pattern.uint(4, eventType))
    }

    /** 2/60: gives the stored pattern [id] a new [name]; its rhythm stays. */
    public fun rename(id: Int, name: String): ByteArray {
        requireOwn(id)
        require(name.isNotBlank()) { "No name" }
        return command(SUB_RENAME, F_PATTERN, ProtoWriter().uint(1, id).string(2, name))
    }

    /** 2/61: deletes the stored pattern [id]. The band never sends a rhythm back, so this can't be read first. */
    public fun delete(id: Int): ByteArray {
        requireOwn(id)
        return command(SUB_DELETE, F_DELETE, ProtoWriter().uint(1, id))
    }

    private fun requireOwn(id: Int) = require(id > 0 && !isBuiltIn(id)) { "Pattern id $id is reserved" }

    /** The smallest id no stored pattern or event uses, up to what the band holds, as Mi Fitness picks it; null when the band is full. */
    public fun freeId(settings: VibrationSettings): Int? {
        val max = settings.maxPatterns ?: DEFAULT_MAX_PATTERNS
        if (settings.customIds.size >= max) return null
        val used = settings.patterns.map { it.id }.toSet() + settings.assignments.map { it.patternId }
        return (1..max).firstOrNull { it !in used && !isBuiltIn(it) }
    }

    /** Patterns that live in the band's firmware: they can be picked, never stored, renamed or deleted. */
    public fun isBuiltIn(id: Int): Boolean = id == NO_VIBRATION || id in BUILT_IN_IDS

    /** Bit 0 is id 255, bit 1 is 254… down to 233; bit 31 is [NO_VIBRATION]. */
    internal fun builtInsIn(mask: Long): List<Int> =
        BUILT_IN_IDS.reversed().filter { mask shr (BUILT_IN_IDS.last - it) and 1L == 1L } + listOf(NO_VIBRATION).filter { mask shr 31 and 1L == 1L }

    private fun command(subtype: Int, field: Int, body: ProtoWriter): ByteArray = ProtoWriter()
        .uint(1, Alerts.TYPE_SYSTEM)
        .uint(2, subtype)
        .message(Alerts.F_COMMAND_SYSTEM, ProtoWriter().message(field, body))
        .toByteArray()

    private fun addSegments(to: ProtoWriter, field: Int, rhythm: List<VibrationSegment>) {
        require(rhythm.any { it.strength != null }) { "No vibration" }
        require(rhythm.size <= MAX_SEGMENTS) { "More than $MAX_SEGMENTS segments" }
        require(rhythm.all { it.ms in 1..MAX_SEGMENT_MS }) { "Segment outside 1..$MAX_SEGMENT_MS ms" }
        require(rhythm.sumOf { it.ms } <= MAX_TOTAL_MS) { "Longer than $MAX_TOTAL_MS ms" }
        // Left out when all is strong: that is how the band was seen to play it, and 0 means strong anyway.
        val writeStrength = rhythm.any { it.strength != null && it.strength != VibrationStrength.STRONG }
        rhythm.forEach {
            // The bool is written for pauses too.
            val segment = ProtoWriter().bool(F_SEGMENT_ON, it.strength != null).uint(F_SEGMENT_MS, it.ms)
            if (writeStrength) segment.uint(F_SEGMENT_STRENGTH, (it.strength ?: VibrationStrength.STRONG).code)
            to.message(field, segment)
        }
    }

    /** System.38 from a 2/46 answer, or null when the System message carries none. */
    internal fun parse(system: ProtoMessage?): VibrationSettings? {
        val list = system?.message(F_LIST) ?: return null
        return VibrationSettings(
            assignments = list.messages(F_ASSIGNMENTS).map {
                VibrationAssignment(eventType = it.int(1) ?: 0, patternId = it.int(2) ?: 0, builtInMask = it.uint(3))
            },
            maxPatterns = list.int(F_MAX),
            patterns = list.messages(F_PATTERNS).map {
                StoredVibration(id = it.int(1) ?: 0, name = it.string(2).orEmpty(), eventType = it.int(4))
            },
            version = list.int(F_VERSION),
            otherFields = (list.fieldNumbers - setOf(F_ASSIGNMENTS, F_MAX, F_PATTERNS, F_VERSION)).sorted(),
        )
    }

    /** System.43 field 1: 0 OK, 1 limit reached, 2 id doesn't exist. */
    internal fun ack(system: ProtoMessage?): Int? = system?.message(F_ACK)?.let { it.int(1) ?: 0 }

    /** The band's own patterns. A Band 10 offers 250 to 255; the names are in docs/protocol/spec-vibration.md §4. */
    private val BUILT_IN_IDS = 233..255

    /** The built-in "pattern" that keeps the motor still. */
    public const val NO_VIBRATION: Int = 128

    public const val MAX_SEGMENTS: Int = 50
    public const val MAX_SEGMENT_MS: Int = 5_000
    public const val MAX_TOTAL_MS: Int = 10_000

    private const val DEFAULT_MAX_PATTERNS = 50

    internal const val SUB_LIST = 46
    internal const val SUB_ASSIGN = 47
    internal const val SUB_CREATE = 58
    internal const val SUB_PLAY = 59
    internal const val SUB_RENAME = 60
    internal const val SUB_DELETE = 61
    private const val SUB_STOP = 103
    private const val F_LIST = 38
    private const val F_ASSIGN = 39
    private const val F_PATTERN = 40
    private const val F_PLAY = 41
    private const val F_DELETE = 42
    private const val F_ACK = 43
    private const val F_ASSIGNMENTS = 1
    private const val F_MAX = 2
    private const val F_PATTERNS = 3
    private const val F_VERSION = 4
    private const val F_SEGMENTS = 1
    private const val F_PLAY_STORED = 2
    private const val F_SEGMENT_ON = 1
    private const val F_SEGMENT_MS = 2
    private const val F_SEGMENT_STRENGTH = 3
}
