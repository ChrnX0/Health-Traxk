package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.MiscSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The band's general settings ([MiscSettings]): asked once after login, and updated when the band
 * reports a change. Screens offer only the values the band has sent on this connection.
 * Do-not-disturb sync is read for the diagnostics report but not offered: how the band and the
 * phone then exchange the do-not-disturb state isn't known (spec-notifications-calls-find.md §5.2).
 */
class MiscSettingsFeed(
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val memory: SettingMemory? = null,
) {
    private val _values = MutableStateFlow(MiscSettings())
    val values: StateFlow<MiscSettings> = _values.asStateFlow()

    private var reading: Job? = null

    /** A change on its way to the band, and the values it replaced. */
    private class Write(val group: Int, val change: MiscSettings, val before: MiscSettings) {
        var timer: Job? = null
    }

    /** Oldest first: acknowledgements don't say which change they answer. */
    private val inFlight = ArrayDeque<Write>()

    /** Answered or given up on, and asked for again; the next reading settles them. */
    private val readingBack = mutableSetOf<Write>()

    fun onReady() {
        reading?.cancel()
        reading = scope.launch {
            delay(READ_DELAY_MS)
            // One at a time: the band drops the second of two System requests sent together.
            GROUPS.forEach {
                read(it)
                delay(READ_SPACING_MS)
            }
        }
    }

    private fun read(group: Int) {
        if (connection.isReady) connection.send(MiscSettings.request(group), "read general setting $group")
    }

    /** Sends the screen options set in [change] and shows them right away. */
    fun writeNotifications(change: MiscSettings): Boolean =
        write(MiscSettings.NOTIFICATIONS, MiscSettings.writeNotifications(change), change)

    fun writeWearingMode(mode: Int): Boolean =
        write(MiscSettings.WEARING_MODE, MiscSettings.writeWearingMode(mode), MiscSettings(wearingMode = mode))

    /**
     * EM TESTE / INFERRED. Sets the wrist-raise gesture. It lives in the notifications group, so
     * the read-back asks that group again and the band's own value replaces the optimistic one —
     * the caller can see whether the (inferred) write actually took. [SettingMemory] says how it
     * ended, like for any other setting.
     */
    fun writeWristGesture(mode: Int): Boolean =
        write(MiscSettings.NOTIFICATIONS, MiscSettings.writeWristGesture(mode), MiscSettings(wristGesture = mode))

    /** Writes one setting from its key and text, for an undo. */
    fun write(key: String, value: String): Boolean = when (key) {
        WAKE_SCREEN -> writeNotifications(MiscSettings(wakeScreen = value.toBoolean()))
        ONLY_LOCKED -> writeNotifications(MiscSettings(onlyWhenLocked = value.toBoolean()))
        ONLY_WORN -> writeNotifications(MiscSettings(onlyWhenWorn = value.toBoolean()))
        WRIST_GESTURE -> value.toIntOrNull()?.takeIf { it in MiscSettings.WRIST_GESTURES }?.let(::writeWristGesture) ?: false
        WEARING -> value.toIntOrNull()?.takeIf { it in MiscSettings.WEARING_MODES }?.let(::writeWearingMode) ?: false
        else -> false
    }

    /** Whether the band's value for [key] on this connection is [value]. */
    fun isNow(key: String, value: String): Boolean = _values.value.byKey()[key] == value

    private fun write(group: Int, command: ByteArray, change: MiscSettings): Boolean {
        val before = _values.value
        if (!connection.send(command, "write general setting $group")) return false
        val write = Write(group, change, before)
        synchronized(inFlight) { inFlight.addLast(write) }
        _values.value = before.with(change)
        val old = before.byKey()
        change.byKey().forEach { (key, value) -> memory?.sent(key, old[key], value) }
        write.timer = scope.launch {
            delay(ANSWER_MS)
            // No acknowledgement: ask what the band has.
            if (!synchronized(inFlight) { inFlight.remove(write) }) return@launch
            readBack(write)
        }
        return true
    }

    private fun readBack(write: Write) {
        synchronized(inFlight) { readingBack += write }
        read(write.group)
        scope.launch {
            delay(ANSWER_MS)
            if (!synchronized(inFlight) { readingBack.remove(write) } || isWaiting(write)) return@launch
            // Nobody answered: show what the band last said, not what was asked of it.
            _values.value = _values.value.with(write.before.only(write.change))
            write.change.byKey().keys.forEach { memory?.ended(it, SettingOutcome.NO_REPLY) }
        }
    }

    /** Whether a newer change to the same settings is on its way. */
    private fun isWaiting(write: Write) = synchronized(inFlight) { inFlight.any { it.group == write.group } }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.Misc -> {
                val waiting = synchronized(inFlight) { inFlight.fold(MiscSettings()) { all, w -> all.with(w.change) } }
                // Values the user changed since this was asked for stay as the user left them.
                _values.value = _values.value.with(event.settings).with(waiting)
                val changing = waiting.byKey().keys
                val read = event.settings.byKey().keys
                synchronized(inFlight) { readingBack.removeAll { it.change.byKey().keys.any(read::contains) } }
                event.settings.byKey().filterKeys { it !in changing }.forEach { (key, value) -> memory?.read(key, value) }
            }
            // Read back what the band actually kept.
            is Incoming.Ack -> if (event.type == TYPE_SYSTEM && event.subtype == SUB_SET) {
                val write = synchronized(inFlight) { inFlight.removeFirstOrNull() } ?: return
                write.timer?.cancel()
                if (event.status != null && event.status != 0) {
                    LogBook.w("Band refused general setting ${write.group} (status ${event.status})")
                    _values.value = _values.value.with(write.before.only(write.change))
                    write.change.byKey().keys.forEach { memory?.ended(it, SettingOutcome.REFUSED) }
                }
                readBack(write)
            }
            else -> Unit
        }
    }

    fun onDisconnected() {
        reading?.cancel()
        synchronized(inFlight) {
            inFlight.forEach { it.timer?.cancel() }
            inFlight.clear()
            readingBack.clear()
        }
        _values.value = MiscSettings()
    }

    fun report(): List<String> = listOf("General settings: ${_values.value}")

    companion object {
        const val WAKE_SCREEN = "misc_wake_screen"
        const val ONLY_LOCKED = "misc_only_locked"
        const val ONLY_WORN = "misc_only_worn"
        const val WEARING = "misc_wearing"
        const val WRIST_GESTURE = "misc_wrist_gesture"

        private val GROUPS = listOf(MiscSettings.NOTIFICATIONS, MiscSettings.DND_SYNC, MiscSettings.WEARING_MODE)
        private const val READ_DELAY_MS = 2_000L
        private const val READ_SPACING_MS = 400L
        private const val ANSWER_MS = 5_000L
        private const val TYPE_SYSTEM = 2
        private const val SUB_SET = 15
    }

    /** The values that are known, as [SettingMemory] keeps them. */
    private fun MiscSettings.byKey(): Map<String, String> = buildMap {
        wakeScreen?.let { put(WAKE_SCREEN, it.toString()) }
        onlyWhenLocked?.let { put(ONLY_LOCKED, it.toString()) }
        onlyWhenWorn?.let { put(ONLY_WORN, it.toString()) }
        wearingMode?.let { put(WEARING, it.toString()) }
        wristGesture?.let { put(WRIST_GESTURE, it.toString()) }
    }

    /** These values, only where [change] sets one. */
    private fun MiscSettings.only(change: MiscSettings) = MiscSettings(
        wakeScreen = wakeScreen.takeIf { change.wakeScreen != null },
        onlyWhenLocked = onlyWhenLocked.takeIf { change.onlyWhenLocked != null },
        onlyWhenWorn = onlyWhenWorn.takeIf { change.onlyWhenWorn != null },
        wearingMode = wearingMode.takeIf { change.wearingMode != null },
        wristGesture = wristGesture.takeIf { change.wristGesture != null },
    )
}
