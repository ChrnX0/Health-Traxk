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
 * The band's general settings ([MiscSettings]): asked after login and again with the app open, and updated when the band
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

    /** What the band last said: what to go back to when it doesn't take a change. */
    private var sentByBand = MiscSettings()

    /** A change on its way to the band. */
    private class Write(val group: Int, val change: MiscSettings) {
        var timer: Job? = null
    }

    /** Oldest first: acknowledgements don't say which change they answer. Also the lock for all of this: taps and answers come at the same time. */
    private val inFlight = ArrayDeque<Write>()

    /** Taken or given up on, and asked for again, oldest first; the next reading settles them. */
    private val readingBack = mutableListOf<Write>()

    fun onReady() = read(GROUPS, afterMs = READ_DELAY_MS)

    /**
     * Asks once more for what this band gives. An answer can get lost, and of all that can be changed on the wrist it was
     * only seen telling how it is worn.
     */
    fun readAgain() {
        if (reading?.isActive == true || synchronized(inFlight) { inFlight.isNotEmpty() || readingBack.isNotEmpty() }) return
        val given = sentByBand.byKey().keys + memory?.records?.value?.values.orEmpty().keys
        read(KEYS.filterValues { keys -> keys.any(given::contains) }.keys, quiet = true)
    }

    /** One at a time: the band drops the second of two System requests sent together. */
    private fun read(groups: Collection<Int>, afterMs: Long = 0, quiet: Boolean = false) {
        reading?.cancel()
        reading = scope.launch {
            delay(afterMs)
            groups.forEach {
                read(it, quiet)
                delay(READ_SPACING_MS)
            }
        }
    }

    private fun read(group: Int, quiet: Boolean = false) {
        if (connection.isReady) connection.send(MiscSettings.request(group), "read general setting $group", quiet)
    }

    /** Sends the options for alerts set in [change] and shows them right away. */
    fun writeNotifications(change: MiscSettings): Boolean =
        write(MiscSettings.NOTIFICATIONS, MiscSettings.writeNotifications(change), change)

    fun writeWearingMode(mode: Int): Boolean =
        write(MiscSettings.WEARING_MODE, MiscSettings.writeWearingMode(mode), MiscSettings(wearingMode = mode))

    /** Writes one setting from its key and text, for an undo. */
    fun write(key: String, value: String): Boolean = when (key) {
        WAKE_SCREEN -> writeNotifications(MiscSettings(wakeScreen = value.toBoolean()))
        ONLY_LOCKED -> writeNotifications(MiscSettings(onlyWhenLocked = value.toBoolean()))
        ONLY_WORN -> writeNotifications(MiscSettings(onlyWhenWorn = value.toBoolean()))
        WRIST_DOWN -> writeNotifications(MiscSettings(whenWristDown = value.toBoolean()))
        WEARING -> value.toIntOrNull()?.takeIf { it in MiscSettings.WEARING_MODES }?.let(::writeWearingMode) ?: false
        else -> false
    }

    /** Whether the band's value for [key] on this connection is [value]. */
    fun isNow(key: String, value: String): Boolean = _values.value.byKey()[key] == value

    private fun write(group: Int, command: ByteArray, change: MiscSettings): Boolean = synchronized(inFlight) {
        if (!connection.send(command, "write general setting $group")) return false
        val old = _values.value.byKey()
        val write = Write(group, change)
        inFlight += write
        show()
        change.byKey().forEach { (key, value) -> memory?.sent(key, old[key], value) }
        write.timer = scope.launch {
            delay(ANSWER_MS)
            // No acknowledgement: ask what the band has.
            synchronized(inFlight) { if (inFlight.remove(write)) readBack(write) }
        }
        true
    }

    /** Only the next reading says what the band kept of [write]. */
    private fun readBack(write: Write) {
        readingBack += write
        read(write.group)
        scope.launch {
            delay(ANSWER_MS)
            synchronized(inFlight) { if (readingBack.remove(write)) end(write, SettingOutcome.NO_REPLY) }
        }
    }

    /** The band didn't take [write], or never said. What was changed again since is still open. */
    private fun end(write: Write, outcome: SettingOutcome) {
        show()
        (write.change.byKey().keys - changing()).forEach { memory?.ended(it, outcome) }
    }

    private fun changing(): Set<String> = inFlight.flatMapTo(mutableSetOf()) { it.change.byKey().keys }

    /** What the band last said, with the changes on their way already in it. */
    private fun show() {
        _values.value = (readingBack + inFlight).fold(sentByBand) { all, write -> all.with(write.change) }
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.Misc -> synchronized(inFlight) {
                sentByBand = sentByBand.with(event.settings)
                val said = event.settings.byKey()
                readingBack.removeAll { it.change.byKey().keys.any(said::containsKey) }
                show()
                // Values the user changed since this was asked for stay as the user left them.
                said.filterKeys { it !in changing() }.forEach { (key, value) -> memory?.read(key, value) }
            }
            is Incoming.Ack -> if (event.type == TYPE_SYSTEM && event.subtype == SUB_SET) synchronized(inFlight) {
                val write = inFlight.removeFirstOrNull() ?: return
                write.timer?.cancel()
                if (event.status == null || event.status == 0) return readBack(write)
                LogBook.w("Band refused general setting ${write.group} (status ${event.status})")
                end(write, SettingOutcome.REFUSED)
                read(write.group)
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
            sentByBand = MiscSettings()
            show()
        }
    }

    fun report(): List<String> = listOf("General settings: ${_values.value}")

    companion object {
        const val WAKE_SCREEN = "misc_wake_screen"
        const val ONLY_LOCKED = "misc_only_locked"
        const val ONLY_WORN = "misc_only_worn"
        const val WEARING = "misc_wearing"
        const val WRIST_DOWN = "misc_wrist_down"

        private val GROUPS = listOf(MiscSettings.NOTIFICATIONS, MiscSettings.DND_SYNC, MiscSettings.WEARING_MODE)

        /** What comes with each group that a screen shows. */
        private val KEYS = mapOf(
            MiscSettings.NOTIFICATIONS to listOf(WAKE_SCREEN, ONLY_LOCKED, ONLY_WORN, WRIST_DOWN),
            MiscSettings.WEARING_MODE to listOf(WEARING),
        )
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
        whenWristDown?.let { put(WRIST_DOWN, it.toString()) }
    }
}
