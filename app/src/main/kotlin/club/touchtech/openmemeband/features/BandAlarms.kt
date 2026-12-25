package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Alarms
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.BandList
import club.touchtech.openmemeband.protocol.features.Incoming
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** The band's alarms as last read, and the edits the user makes to them. [calendar]: it also has alarms for working days and for days off. */
data class AlarmBook(val alarms: List<BandAlarm>, val max: Int, val calendar: Boolean = false)

/** The band was asked for [from], one of the alarms it had then ([held]), to be [to]. Taken, it gets the first free number of the list. */
class AlarmEdit(val held: List<BandAlarm>, val from: BandAlarm, val to: BandAlarm)

class BandAlarms(private val connection: BandLink, private val scope: CoroutineScope) {
    private val _book = MutableStateFlow<AlarmBook?>(null)

    /** Null until the band has answered a list request on this connection. */
    val book: StateFlow<AlarmBook?> = _book.asStateFlow()

    private val _last = MutableStateFlow<AlarmBook?>(null)

    /**
     * [book], kept while the band is out of reach: every screen goes by this one then. A switch it hadn't answered when it
     * left isn't in here, for the band may never have got it.
     */
    val last: StateFlow<AlarmBook?> = _last.asStateFlow()

    private val _reads = MutableStateFlow(0)

    /** Goes up with every list the band sends, also one that says the same as before. */
    val reads: StateFlow<Int> = _reads.asStateFlow()

    private val _told = MutableStateFlow(0)

    /** Goes up with the list that says how a switch ended. One asked for before the switch went out can come as it does, and says nothing of it. */
    val told: StateFlow<Int> = _told.asStateFlow()

    /** A switch was answered, or no answer came, and the list that says how it is now hasn't come yet. */
    private var untold = false

    val answers = ListAnswers()

    private val _edits = Channel<AlarmEdit>(Channel.UNLIMITED)

    /** Every change to an alarm as it goes out, for the one who has to know that alarm again. */
    val edits: Flow<AlarmEdit> = _edits.receiveAsFlow()

    /** The list as the band last sent it, with the switches it has said yes to since: what to go back to when it doesn't take one. */
    private var sentByBand: AlarmBook? = null
    private var unconfirmed: Job? = null

    /** What the band is sure to have: null while a switch is on its way, and from there until a list has told how it ended. */
    internal val confirmed: AlarmBook? get() = synchronized(switches) { sentByBand.takeIf { switches.isEmpty() && !untold } }

    /**
     * Switches on their way, each with its alarm's id, oldest first. An answer doesn't say which one it means and is taken for
     * the oldest one's; the list read after it says how it is. Also the lock for all of this: taps and answers come at the same time.
     */
    private val switches = ArrayDeque<Pair<Int, Boolean>>()

    /** What the clock showed when the band last sent its alarms. One that rings once is off after that, and the band doesn't tell. */
    @Volatile var readAt: LocalDateTime? = null
        private set

    fun refresh(): Boolean {
        answers.asked()
        return connection.send(Alarms.listRequest(), "alarm list request")
    }

    /** Asks once more for the list: the band says nothing when an alarm is changed on the wrist. */
    fun readAgain() {
        if (!answers.worthAsking || synchronized(switches) { switches.isNotEmpty() }) return
        answers.asked(routine = true)
        connection.send(Alarms.listRequest(), "alarm list request", quiet = true)
    }

    fun onDisconnected() = synchronized(switches) {
        unconfirmed?.cancel()
        switches.clear()
        untold = false
        sentByBand?.let { _last.value = it }
        sentByBand = null
        _book.value = null
        answers.onDisconnected()
    }

    fun save(alarm: BandAlarm): Boolean {
        val id = alarm.id ?: return connection.send(Alarms.create(alarm), "new alarm")
        // As it was before the answer, which can come while this is being sent.
        val held = _book.value?.alarms.orEmpty()
        if (!connection.send(Alarms.edit(alarm), "edit alarm $id")) return false
        held.firstOrNull { it.id == id }?.let { _edits.trySend(AlarmEdit(held, it, alarm)) }
        return true
    }

    fun setEnabled(alarm: BandAlarm, enabled: Boolean): Boolean {
        val id = alarm.id ?: return false
        synchronized(switches) {
            if (!connection.send(Alarms.setEnabled(alarm, enabled), "alarm $id ${if (enabled) "on" else "off"}")) return false
            switches += id to enabled
            // Show the change right away; the list is re-read when the band confirms.
            show()
            unconfirmed?.cancel()
            unconfirmed = scope.launch {
                // No answer: ask what the band has, and without that either, show what it last said.
                delay(ANSWER_MS)
                synchronized(switches) {
                    switches.clear()
                    untold = true
                }
                refresh()
                delay(ANSWER_MS)
                synchronized(switches) { show() }
            }
        }
        return true
    }

    /** What the band last said, with the switches on their way already where they go. */
    private fun show() {
        val book = switches.fold(sentByBand ?: return) { book, switch -> book.with(switch) }
        _book.value = book
        _last.value = book
    }

    private fun AlarmBook.with(switch: Pair<Int, Boolean>) = copy(alarms = alarms.map { if (it.id == switch.first) it.copy(enabled = switch.second) else it })

    fun delete(alarm: BandAlarm): Boolean {
        val id = alarm.id ?: return false
        return connection.send(Alarms.delete(listOf(id)), "delete alarm $id")
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.AlarmList -> synchronized(switches) {
                answers.given()
                val book = AlarmBook(event.alarms.sortedWith(compareBy({ it.hour }, { it.minute })), event.max, event.calendar)
                if (!answers.routine || book != sentByBand) LogBook.i("Band has ${event.alarms.size} alarms (max ${event.max})")
                sentByBand = book
                readAt = LocalDateTime.now()
                show()
                // Asked for before the switch that is on its way: it says nothing about that one.
                if (switches.isNotEmpty()) return
                unconfirmed?.cancel()
                _reads.value++
                if (untold) _told.value++
                untold = false
            }
            is Incoming.AlarmsChanged -> synchronized(switches) {
                val switch = if (event.subtype == Alarms.SUB_TOGGLE) switches.removeFirstOrNull() else null
                if (event.subtype == Alarms.SUB_TOGGLE) untold = true
                if (event.status != null && event.status != 0) {
                    LogBook.w("Band answered alarm change 17/${event.subtype} with status ${event.status}")
                    show()
                    answers.refused()
                } else if (switch != null) {
                    sentByBand = sentByBand?.with(switch)
                }
                refresh()
            }
            is Incoming.ListRefused -> if (event.list == BandList.ALARMS) answers.readRefused()
            else -> Unit
        }
    }

    fun report(): List<String> = listOf("Alarms read: ${_book.value?.alarms?.size ?: "not yet"} (max ${_book.value?.max ?: "-"})")

    private companion object {
        const val ANSWER_MS = 4_000L
    }
}
