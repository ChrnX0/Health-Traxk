package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/**
 * Pure helper for interpreting recorded sessions in either their origin timezone (e.g., while
 * traveling) or the phone's current local timezone (roadmap item 015).
 */
public object TimelineZone {
    public const val MAX_OFFSET_SECONDS: Int = 18 * 3_600

    public enum class Mode {
        ORIGIN,
        CURRENT_LOCAL,
    }

    public data class Context(
        public val originOffsetSeconds: Int?,
        public val currentOffsetSeconds: Int,
    ) {
        public val hasValidOrigin: Boolean
            get() = originOffsetSeconds != null && originOffsetSeconds in -MAX_OFFSET_SECONDS..MAX_OFFSET_SECONDS

        public val differsFromCurrent: Boolean
            get() = hasValidOrigin && originOffsetSeconds != currentOffsetSeconds

        public val originLabel: String
            get() = formatOffset(if (hasValidOrigin) originOffsetSeconds!! else currentOffsetSeconds)

        public val currentLabel: String
            get() = formatOffset(currentOffsetSeconds)

        public fun effectiveOffsetSeconds(mode: Mode): Int =
            if (mode == Mode.ORIGIN && hasValidOrigin) originOffsetSeconds!! else currentOffsetSeconds

        public fun activeLabel(mode: Mode): String = formatOffset(effectiveOffsetSeconds(mode))
    }

    public fun resolve(originOffsetSeconds: Int?, currentOffsetSeconds: Int): Context {
        val validOrigin = originOffsetSeconds?.takeIf { it in -MAX_OFFSET_SECONDS..MAX_OFFSET_SECONDS }
        val safeCurrent = currentOffsetSeconds.coerceIn(-MAX_OFFSET_SECONDS, MAX_OFFSET_SECONDS)
        return Context(originOffsetSeconds = validOrigin, currentOffsetSeconds = safeCurrent)
    }

    /** "UTC+5:30", "UTC−3" with the sign of minus, "UTC". */
    public fun formatOffset(offsetSeconds: Int): String {
        if (offsetSeconds == 0) return "UTC"
        val sign = if (offsetSeconds > 0) "+" else "−"
        val absSec = abs(offsetSeconds)
        val hours = absSec / 3_600
        val mins = (absSec % 3_600) / 60
        return if (mins == 0) {
            "UTC$sign$hours"
        } else {
            "UTC$sign$hours:${mins.toString().padStart(2, '0')}"
        }
    }
}
