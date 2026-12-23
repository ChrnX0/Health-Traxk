package club.touchtech.openmemeband.protocol.activity

/**
 * A night from lying down to waking up. [lay], [asleep] and [up] are Unix seconds; [slept] and [awake] are the minutes
 * of sleep and of waking in its stages, null without them.
 */
public data class TimeInBed(val lay: Long, val asleep: Long, val up: Long, val slept: Int?, val awake: Int?) {
    public enum class State { AWAKE, ASLEEP, UNKNOWN }

    /** A stretch of the night in one state. */
    public data class Part(val start: Long, val end: Long, val state: State)

    public val minutes: Int get() = clockMinutes(lay, up)

    /** How long sleep took to come. */
    public val untilAsleep: Int get() = clockMinutes(lay, asleep)

    /** Percent of the time in bed that was sleep. Null when over a tenth of it has no stage: what that was would change the answer. */
    public val efficiency: Int?
        get() {
            val sleep = slept ?: return null
            val unstaged = minutes - untilAsleep - sleep - (awake ?: 0)
            return if (minutes == 0 || unstaged * 10 > minutes) null else (sleep * 100 / minutes).coerceAtMost(100)
        }

    /** The night as it went, beginning with the time before sleep. [stages] tell the rest. */
    public fun parts(stages: List<SleepSegment>): List<Part> = buildList {
        fun put(from: Long, to: Long, state: State) {
            if (to <= from) return
            val last = lastOrNull()
            if (last?.state == state) set(lastIndex, last.copy(end = to)) else add(Part(from, to, state))
        }
        put(lay, asleep, State.AWAKE)
        var at = asleep
        for (stage in boundedSleepStages(asleep, up, stages)) {
            put(at, stage.start, State.UNKNOWN)
            put(stage.start, stage.end, if (stage.stage == SleepStage.AWAKE || stage.stage == SleepStage.OUT_OF_BED) State.AWAKE else State.ASLEEP)
            at = stage.end
        }
        put(at, up, State.UNKNOWN)
    }
}

/** The minutes between two times as a clock shows them, so a length always agrees with the hours beside it: 22:56:50 to 23:10:05 is 14. */
public fun clockMinutes(from: Long, to: Long): Int = (Math.floorDiv(to, 60L) - Math.floorDiv(from, 60L)).toInt().coerceAtLeast(0)
