package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.protocol.features.BandPin
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.OffWristLock
import club.touchtech.openmemeband.protocol.features.SettingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What was done with the band's PIN. The history keeps this name, and never the PIN. */
enum class PinEdit { CREATE, CHANGE, REMOVE }

/** Whether the last PIN given to the band from here is known to be on it. */
val SettingRecords.pinFromHere: Boolean get() = lastChange(BandPins.KEY)?.let { it.outcome == SettingOutcome.CONFIRMED && it.after != PinEdit.REMOVE.name } == true

/**
 * The PIN of a band that locks as it leaves the wrist, made, changed and taken away from the phone. The band answers each with a yes or a no, and
 * tells only whether it has a PIN: one changed for another is done with its yes, and the rest once it tells what was asked for.
 *
 * What was typed goes into the message and is forgotten. No state, record, log or report of the app has it.
 */
class BandPins(private val connection: BandLink, private val scope: CoroutineScope, private val settings: BandSettingsSync, private val memory: SettingMemory) {
    /** The changes that the band hasn't answered yet. An answer doesn't say which one it is for, and they come in order: only the last is about the last. */
    private var unanswered = 0
    private var timer: Job? = null
    private var sent = 0
    private var refused = 0

    /**
     * The band is asking for a PIN, and one from here is on it. Open again it proves that PIN: on the wrist one types it even to change it or to
     * take it away. Only while connected, for a band that starts again may come up open.
     */
    private var asking = false

    /** Whether the band has a PIN, as it last told on this connection. */
    private val has: Boolean? get() = settings.values.value[SettingKind.OFF_WRIST_LOCK]?.let { OffWristLock.read(it).enabled }

    private val last: SettingChange? get() = memory.records.value.lastChange(KEY)

    /** Gives the band this PIN, in place of the one it may have. False when nothing went out. */
    @Synchronized
    fun set(pin: CharSequence): Boolean {
        val message = BandPin.set(pin)
        return send(if (has == true) PinEdit.CHANGE else PinEdit.CREATE, message)
    }

    /** Takes the PIN off the band, which opens if it was locked. False when nothing went out. */
    @Synchronized
    fun remove(): Boolean = send(PinEdit.REMOVE, BandPin.remove())

    private fun send(edit: PinEdit, message: ByteArray): Boolean {
        if (has == null || last?.outcome == SettingOutcome.WAITING) return false
        if (!connection.send(DeviceSettings.write(SettingKind.OFF_WRIST_LOCK, message), "band PIN: ${edit.name.lowercase()}")) return false
        sent++
        unanswered++
        memory.sent(KEY, before = null, after = edit.name)
        wait(edit, ANSWER_MS)
        return true
    }

    /** Gives the band [millis] to say how [edit] ended. Whether it has a PIN can tell that too, so it is asked once more: but not which one it has. */
    private fun wait(edit: PinEdit, millis: Long) {
        timer?.cancel()
        timer = scope.launch {
            delay(millis)
            if (edit != PinEdit.CHANGE) {
                settings.refresh(SettingKind.OFF_WRIST_LOCK)
                delay(READ_MS)
            }
            memory.ended(KEY, SettingOutcome.NO_REPLY)
        }
    }

    @Synchronized
    fun onBand(event: Incoming) {
        when {
            event is Incoming.Ack && SettingKind.forSet(event.type, event.subtype) == SettingKind.OFF_WRIST_LOCK -> onAnswer(yes = event.status == null || event.status == 0)
            event is Incoming.Setting && event.kind == SettingKind.OFF_WRIST_LOCK -> onTold(OffWristLock.read(event.raw))
        }
    }

    private fun onAnswer(yes: Boolean) {
        if (unanswered == 0) return
        if (--unanswered == 0) return settle(yes)
        // A message gets lost now and then. With no other answer after this one, it is that to the last change, and what is still owed never comes.
        timer?.cancel()
        timer = scope.launch {
            delay(NEXT_MS)
            settle(yes)
        }
    }

    /** The band's answer to the last change. */
    @Synchronized
    private fun settle(yes: Boolean) {
        unanswered = 0
        val edit = open() ?: return
        when {
            !yes -> {
                refused++
                end(SettingOutcome.REFUSED)
            }
            edit == PinEdit.CHANGE -> end(SettingOutcome.CONFIRMED)
            // [BandSettingsSync] asks what it has now.
            else -> wait(edit, READ_MS)
        }
    }

    private fun onTold(lock: OffWristLock) {
        val edit = open()?.takeIf { it != PinEdit.CHANGE }
        if (edit != null) {
            if (lock.enabled == (edit != PinEdit.REMOVE)) {
                end(SettingOutcome.CONFIRMED)
            } else if (unanswered == 0) {
                // With an answer still to come, it may have been asked for before the change.
                end(SettingOutcome.KEPT_OTHER)
            }
        }
        if (asking && lock.enabled && !lock.locked) memory.proved(PROOF)
        asking = lock.locked && memory.records.value.pinFromHere
    }

    /** The last change, while nobody knows how it ended: its answer can still come after the wait for it is over. */
    private fun open(): PinEdit? = last?.takeIf { it.outcome == SettingOutcome.WAITING || it.outcome == SettingOutcome.NO_REPLY }?.let { PinEdit.valueOf(it.after) }

    private fun end(outcome: SettingOutcome) {
        timer?.cancel()
        memory.ended(KEY, outcome, late = true)
    }

    @Synchronized
    fun onDisconnected() {
        timer?.cancel()
        unanswered = 0
        asking = false
    }

    @Synchronized
    fun report(): List<String> {
        val state = when (has) {
            null -> "not told"
            true -> "one"
            false -> "none"
        }
        return listOf("Band PIN: $state; changes $sent, refused $refused, no answer yet $unanswered")
    }

    companion object {
        /** In [SettingMemory]: the changes made here. Whether the band has a PIN is under the key of its lock. */
        const val KEY = "band_pin"

        /** That a PIN from here opened a band on the wrist. The band's own yes doesn't show it. */
        const val PROOF = "band_pin_typed"

        /** The band answers in about half a second, but the message waits for its turn behind a face or an app on its way. */
        private const val ANSWER_MS = 8_000L
        private const val READ_MS = 5_000L

        /** Two messages that waited together leave one after the other, and so do their answers. */
        private const val NEXT_MS = 3_000L
    }
}
