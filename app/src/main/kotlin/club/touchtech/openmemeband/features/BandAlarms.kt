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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The band's alarms as last read, and the edits the user makes to them. [calendar]: it also has alarms for working days and for days off. */
data class AlarmBook(val alarms: List<BandAlarm>, val max: Int, val calendar: Boolean = false)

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

    val answers = ListAnswers()

    /** The list as the band last sent it: what to go back to when it doesn't take a switch. */
    private var sentByBand: AlarmBook? = null
    private var unconfirmed: Job? = null

    /** A switch went out and the band hasn't said a word about it: a list that comes now was asked for before. */
    @Volatile private var switching = false

    /** What the clock showed when the band last sent its alarms. One that rings once is off after that, and the band doesn't tell. */
    @Volatile var readAt: LocalDateTime? = null
        private set

    fun refresh(): Boolean {
        answers.asked()
        return connection.send(Alarms.listRequest(), "alarm list request")
    }

    /** Asks once more for the list, if the band has given it on this connection: it says nothing when an alarm is changed on the wrist. */
    fun readAgain() {
        if (_book.value == null || switching) return
        answers.asked(routine = true)
        connection.send(Alarms.listRequest(), "alarm list request", quiet = true)
    }

    fun onDisconnected() {
        unconfirmed?.cancel()
        switching = false
        sentByBand?.let { _last.value = it }
        sentByBand = null
        _book.value = null
        answers.clear()
    }

    fun save(alarm: BandAlarm): Boolean =
        connection.send(if (alarm.id == null) Alarms.create(alarm) else Alarms.edit(alarm), if (alarm.id == null) "new alarm" else "edit alarm ${alarm.id}")

    fun setEnabled(alarm: BandAlarm, enabled: Boolean): Boolean {
        if (alarm.id == null) return false
        if (!connection.send(Alarms.setEnabled(alarm, enabled), "alarm ${alarm.id} ${if (enabled) "on" else "off"}")) return false
        // Show the change right away; the list is re-read when the band confirms.
        _book.value?.let { b -> show(b.copy(alarms = b.alarms.map { if (it.id == alarm.id) it.copy(enabled = enabled) else it })) }
        unconfirmed?.cancel()
        switching = true
        unconfirmed = scope.launch {
            // No answer: ask what the band has, and without that either, show what it last said.
            delay(ANSWER_MS)
            switching = false
            refresh()
            delay(ANSWER_MS)
            putBack()
        }
        return true
    }

    private fun putBack() {
        sentByBand?.let(::show)
    }

    private fun show(book: AlarmBook) {
        _book.value = book
        _last.value = book
    }

    fun delete(alarm: BandAlarm): Boolean {
        val id = alarm.id ?: return false
        return connection.send(Alarms.delete(listOf(id)), "delete alarm $id")
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.AlarmList -> {
                if (switching) return
                unconfirmed?.cancel()
                answers.clear()
                val book = AlarmBook(event.alarms.sortedWith(compareBy({ it.hour }, { it.minute })), event.max, event.calendar)
                if (!answers.routine || book != sentByBand) LogBook.i("Band has ${event.alarms.size} alarms (max ${event.max})")
                sentByBand = book
                readAt = LocalDateTime.now()
                show(book)
                _reads.value++
            }
            is Incoming.AlarmsChanged -> {
                switching = false
                if (event.status != null && event.status != 0) {
                    LogBook.w("Band answered alarm change 17/${event.subtype} with status ${event.status}")
                    putBack()
                    answers.refused()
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
