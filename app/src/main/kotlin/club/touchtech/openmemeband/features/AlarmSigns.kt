package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.protocol.rules.Elapsed
import java.util.Locale
import kotlin.math.abs

/** One of the phone's notifications, as far as a ringing alarm can be told from it. */
internal data class AlarmNote(
    val key: String,
    /** On the phone's clock, in milliseconds. */
    val postedAt: Long,
    /** From an app that keeps alarms. */
    val clock: Boolean = false,
    /** It says of itself that it is an alarm. */
    val alarm: Boolean = false,
    /** Comes up by itself over the lock screen. */
    val fullScreen: Boolean = false,
    val buttons: Set<AlarmButton> = emptySet(),
) {
    /** What Android tells a clock to show while its alarm rings. */
    val rings get() = alarm && fullScreen
    val bothButtons get() = buttons.size == AlarmButton.entries.size
}

/**
 * Whether an alarm of the phone's rings now. A clock may say so itself, and then there is nothing to guess. Android tells no other
 * app, so for the rest it is put together from what any may see: the notifications, that something plays as an alarm does, and the
 * time of the next alarm.
 *
 * Each of those alone can be something else. Whoever picks an alarm sound hears it as an alarm, a clock says half an hour ahead which
 * alarm comes next, and other things than alarms have a time too. Ringing on the wrist for one of those wakes someone for nothing.
 *
 * All times are on the phone's clock, in milliseconds.
 */
internal class AlarmSigns {
    private val notes = HashMap<String, AlarmNote>()

    /** Keys of the ones still there after their alarm ended. */
    private val spent = HashSet<String>()

    private var soundOn = false

    /** Null when nobody saw it begin. */
    private var soundAt: Long? = null
    private var soundInUse = false
    private var next: Long? = null

    /** The last alarm whose time came. Android speaks of the one after it before the first sound. */
    private var reached: Long? = null

    private var ringing: PhoneRinging? = null

    /** Since when nothing shows any more that it rings. */
    private var lostAt: Long? = null

    /** The end of the last one, which may come back for having been put off. Null when its clock would say so itself. */
    private var endedAt: Long? = null

    /** When the phone's clock said that an alarm began. Null once it said that it stopped. */
    private var saidAt: Long? = null

    /** When it last said that one stopped. */
    private var closedAt: Long? = null

    /** A notification came, or was written again. */
    fun posted(note: AlarmNote) {
        notes[note.key] = note
        if (!note.rings) spent -= note.key
    }

    fun removed(key: String) {
        notes -= key
        spent -= key
    }

    /**
     * Something plays as an alarm, or nothing does. [at] is null when it was already playing; [inUse]: with the phone unlocked and
     * its screen on. True when that is new.
     */
    fun sound(on: Boolean, at: Long?, inUse: Boolean = false): Boolean {
        if (on == soundOn) return false
        soundOn = on
        soundAt = at
        soundInUse = inUse
        return true
    }

    /** What Android says is the next alarm. True when the time of the one before it came. */
    fun nextAlarm(at: Long?, now: Long): Boolean {
        val came = next?.takeIf { it <= now + EARLY_MS }
        came?.let { reached = it }
        next = at
        return came != null
    }

    /** The phone's clock itself says that an alarm began to ring, or that it stopped. True when that is new. */
    fun clockSays(rings: Boolean, now: Long): Boolean {
        val before = ringing
        if (rings) {
            if (clockRings(now)) return false
            if (before != null && !Elapsed.within(now, before.since * 1_000, LONGEST_MS)) end(now)
            saidAt = now
            return true
        }
        saidAt = null
        closedAt = now
        if (before == null) return false
        end(now)
        endedAt = null
        return true
    }

    /** Whether the clock's word that an alarm rings still holds. Android may close a clock before it says that it stopped. */
    fun clockRings(now: Long) = saidAt?.let { Elapsed.within(now, it, LONGEST_MS) } == true

    fun look(now: Long): PhoneRinging? {
        val one = ringing ?: begin(now) ?: return null
        val said = clockRings(now)
        val heard = one.heard || said || (soundOn && soundAt?.let { it >= one.since * 1_000 - SAME_MS } == true)
        ringing = one.copy(heard = heard)
        // A sound says better than a notification when it ends: some clocks leave theirs behind.
        if (said || if (heard) soundOn else notes.values.any(::shows)) {
            lostAt = null
        } else {
            val lost = lostAt ?: now.also { lostAt = it }
            if (!Elapsed.within(now, lost, GAP_MS)) end(now)
        }
        return ringing
    }

    /** When [look] has something new to say even if nothing else happens. */
    fun nextLook(): Long? = lostAt?.plus(GAP_MS) ?: saidAt?.takeIf { ringing != null }?.plus(LONGEST_MS)

    /** The notification whose button answers the alarm that rings. */
    fun withButton(button: AlarmButton): String? {
        val from = (ringing ?: return null).since * 1_000 - SAME_MS
        // A clock that shows a single button and doesn't come up may be speaking of the next alarm, and that one would be turned off.
        return notes.values.filter { button in it.buttons && it.postedAt >= from && (it.fullScreen || (it.clock && it.bothButtons)) }
            .maxWithOrNull(compareBy({ it.rings }, { it.postedAt }))?.key
    }

    private fun begin(now: Long): PhoneRinging? {
        saidAt?.takeIf { clockRings(now) }?.let { return PhoneRinging(it / 1_000, heard = true) }
        val note = notes.values.filter { shows(it) && Elapsed.within(now, it.postedAt, FRESH_MS) }.minByOrNull { it.postedAt }
        if (note != null) return PhoneRinging(note.postedAt / 1_000)
        val sound = soundAt?.takeIf { soundOn && isAnAlarm(it) } ?: return null
        return PhoneRinging(sound / 1_000, heard = true)
    }

    private fun end(now: Long) {
        spent += notes.values.filter(::shows).map { it.key }
        ringing = null
        lostAt = null
        endedAt = now
    }

    /** Whether this notification alone says that an alarm rings. The buttons count for one that only vibrates, where the clock doesn't come up. */
    private fun shows(note: AlarmNote) = note.key !in spent && (note.rings || (note.clock && note.bothButtons && isAlarmTime(note.postedAt)))

    /**
     * Whether a sound that began at [at] is an alarm, and not someone trying one. A clock that says itself when it is over leaves
     * nothing to guess: until its time has passed, no sound is that alarm any more.
     */
    private fun isAnAlarm(at: Long) = closedAt?.let { at - it in -LONGEST_MS until LATE_MS } != true && (
        isAlarmTime(at) ||
            notes.values.any { (it.clock || it.fullScreen) && abs(it.postedAt - at) <= SAME_MS } ||
            (!soundInUse && endedAt?.let { at - it in 0..AGAIN_MS } == true)
        )

    private fun isAlarmTime(at: Long) = listOfNotNull(next, reached).any { at - it in -EARLY_MS..LATE_MS }

    private companion object {
        const val EARLY_MS = 5_000L
        const val LATE_MS = 30_000L

        /** A sound and a notification no farther apart than this are the same thing. */
        const val SAME_MS = 10_000L

        /** For how long a notification found on the phone still speaks of now. */
        const val FRESH_MS = 120_000L

        /** A sound may stop for this long and go on. */
        const val GAP_MS = 2_000L

        /** The longest that Samsung's clock lets an alarm ring for. */
        const val LONGEST_MS = 5 * 60_000L

        /** The longest a clock puts an alarm off for is half an hour. */
        const val AGAIN_MS = 35 * 60_000L
    }
}

/** Which of the two buttons of an alarm has this name; null for any other, and for one that takes the other back ("cancel snooze"). */
internal fun alarmButton(label: CharSequence?): AlarmButton? {
    val name = label?.toString()?.lowercase(Locale.ROOT) ?: return null
    val words = name.split(NOT_A_LETTER)
    val off = "turn off" in name || words.any { word -> word in OFF_WORDS || OFF_BEGINNINGS.any(word::startsWith) }
    val snooze = words.any { word -> SNOOZE_BEGINNINGS.any(word::startsWith) }
    return when {
        off == snooze || words.any { it.startsWith("cancel") } -> null
        off -> AlarmButton.OFF
        else -> AlarmButton.SNOOZE
    }
}

private val NOT_A_LETTER = Regex("[^a-z]+")

/** "para" would stop the alarm too, but it is also the word for "to". */
private val OFF_WORDS = setOf("stop", "parar", "pare")
private val OFF_BEGINNINGS = listOf("dismiss", "dispens", "descart", "desativ", "deslig", "encerr", "interromp", "ignor")
private val SNOOZE_BEGINNINGS = listOf("snooz", "soneca", "adiar", "suspend")
