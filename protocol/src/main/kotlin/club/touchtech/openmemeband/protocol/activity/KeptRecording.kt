package club.touchtech.openmemeband.protocol.activity

/** From waking to when the band closes the recording: 60 minutes, and a few for it to write the file. Seconds. */
private const val CLOSES_AFTER = 65 * 60L
private const val DAY = 86_400L

/**
 * A night recording as the phone has it. The [head] is null when the file was cut before the end of it. [size]: bytes of the file.
 * [keptAt]: when it last came, Unix seconds. [again]: that time it brought not a byte more than the time before.
 */
public data class KeptRecording(
    val id: StudyFileId,
    val band: Int,
    val head: RecordingHead?,
    val size: Long,
    val keptAt: Long,
    val again: Boolean = false,
) {
    val key: String get() = id.key(band)

    /** What the phone does about the band still having it. */
    public enum class Step {
        /** The band may have more of it by now. */
        FETCH,

        /** It is too early for that. */
        WAIT,

        /** There is no more to come. Once told, the band deletes its own. */
        CONFIRM,
    }

    /**
     * The band makes the file twice under one ID: on waking, and when it closes the recording an hour later. The list doesn't say which one
     * it has. Whoever goes back to sleep puts the end off, and one switched off in that hour is closed only when the band restarts: it is
     * fetched less and less often, and is over once a day after waking it brings nothing new.
     */
    public fun next(now: Long): Step {
        if (head?.finished == true) return Step.CONFIRM
        val woke = head?.awake ?: id.timestamp
        // The band can't have known a time to come: its date is wrong, so go by a day.
        val since = if (woke <= keptAt) woke else keptAt - DAY
        val waited = keptAt - since
        if (again && waited >= DAY) return Step.CONFIRM
        val due = since + maxOf(CLOSES_AFTER, waited + minOf(waited, DAY))
        return if (now >= due || now < keptAt) Step.FETCH else Step.WAIT
    }
}
