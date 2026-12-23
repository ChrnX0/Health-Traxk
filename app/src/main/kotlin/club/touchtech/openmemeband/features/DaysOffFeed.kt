package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.PhoneDay
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.protocol.features.HolidayCalendar
import club.touchtech.openmemeband.protocol.features.HolidayYear
import club.touchtech.openmemeband.protocol.features.Incoming
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the band's calendar of days off as [DaysOffStore] has it, once the user asked for that. The band's alarms for working days and for days off
 * go by it. The band can't be asked what it holds: what it said yes to is remembered in [memory], and the rest is taken for its plain week.
 */
@OptIn(FlowPreview::class)
class DaysOffFeed(
    private val context: Context,
    private val connection: BandLink,
    scope: CoroutineScope,
    private val book: StateFlow<AlarmBook?>,
    private val memory: SettingMemory,
    private val today: StateFlow<LocalDate> = PhoneDay.current,
) {
    enum class State {
        /** Not asked for, and the band is in its plain week. */
        OFF,

        /** The band hasn't said yet whether it has such alarms. */
        UNKNOWN,

        /** It has none. */
        NOT_OFFERED,

        /** On its way, or for when the band is in reach. */
        WAITING,
        ON_BAND,
        REFUSED,
        NO_ANSWER,
    }

    /** The calendars the saved band has said yes to. */
    val held: StateFlow<List<HolidayYear>> = memory.records.map { heldNow() }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, heldNow())

    /** Calendars that didn't get through on this connection, and how often each was tried. */
    private class Failure(val outcome: SettingOutcome, val tries: Int)

    private val failures = MutableStateFlow<Map<String, Failure>>(emptyMap())

    /** The years the band asked for and hasn't been given since. */
    private val asked: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    @Volatile private var answer: CompletableDeferred<Int?>? = null

    /** Whether its alarms can go by a calendar; null until it has sent them once. */
    @Volatile private var offered: Boolean? = null

    val state: StateFlow<State> = merge(book, memory.records, failures, DaysOffStore.changes, WorkWeekStore.changes, today)
        .map { stateNow() }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, State.OFF)

    init {
        scope.launch { merge(book, DaysOffStore.changes, WorkWeekStore.changes, today).collect { wake.trySend(Unit) } }
        // One at a time: the band's answer doesn't say which year it is about.
        scope.launch {
            // Changes made one after the other go out together, and after the new alarm that brought them.
            wake.receiveAsFlow().debounce(QUIET_MS).collect { runCatching { bringUpToDate() }.onFailure { LogBook.w("Days off not sent", it) } }
        }
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.HolidayCalendarRequest -> {
                asked += HolidayCalendar.yearAsked(event.year, today.value)
                wake.trySend(Unit)
            }
            is Incoming.Ack -> if (event.type == 17 && event.subtype == 6) answer?.complete(event.status ?: 0)
            else -> Unit
        }
    }

    fun onDisconnected() {
        answer?.complete(null)
        wake.trySend(Unit)
    }

    /** Tries again what didn't get through. */
    fun retry() {
        failures.value = emptyMap()
        wake.trySend(Unit)
    }

    private suspend fun bringUpToDate() {
        val alarms = book.value
        if (alarms == null) {
            failures.value = emptyMap()
            return
        }
        offered = alarms.calendar
        if (!alarms.calendar) return
        var changed = false
        while (book.value != null) {
            // Read again each time: the user may have changed it meanwhile.
            val wanted = wanted()
            if (!DaysOffStore.onBand(context)) asked.clear()
            val next = wanted.firstOrNull { it.year in asked }
                ?: wanted.firstOrNull { !isHeld(it) && (failures.value[command(it)]?.tries ?: 0) < TRIES }
                ?: break
            changed = changed || !isHeld(next)
            asked -= next.year
            send(next)
        }
        if (!changed) return
        val left = wanted().filterNot(::isHeld).mapNotNull { failures.value[command(it)]?.outcome }
        memory.noted(BandListKeys.DAYS_OFF, if (DaysOffStore.onBand(context)) ListEdit.SAVE else ListEdit.DELETE, left.firstOrNull() ?: SettingOutcome.CONFIRMED)
    }

    private suspend fun send(year: HolidayYear) {
        val bytes = HolidayCalendar.answer(year)
        val hex = bytes.toHexString()
        val reply = CompletableDeferred<Int?>().also { answer = it }
        val status = if (connection.send(bytes, "days off of ${year.year}")) withTimeoutOrNull(ANSWER_MS) { reply.await() } else null
        if (status == 0) {
            memory.read(key(year.year), hex, settles = false)
            failures.value -= hex
        } else {
            val outcome = if (status == null) SettingOutcome.NO_REPLY else SettingOutcome.REFUSED
            // A no is a no; silence may be a request that got lost.
            failures.value += hex to Failure(outcome, if (status == null) (failures.value[hex]?.tries ?: 0) + 1 else TRIES)
        }
    }

    /** What the band should hold. With nothing to follow, only what it was told before is taken back. */
    private fun wanted(): List<HolidayYear> = if (DaysOffStore.onBand(context)) {
        DaysOffStore.calendar(context).years(today.value)
    } else {
        heldNow().filter { it.year >= today.value.year }.map { HolidayYear(it.year, emptyList(), emptyList()) }
    }

    private fun isHeld(year: HolidayYear) = memory.records.value.values[key(year.year)]?.value == command(year)

    private fun command(year: HolidayYear) = HolidayCalendar.answer(year).toHexString()

    private fun heldNow(): List<HolidayYear> = memory.records.value.values.filterKeys { it.startsWith(PREFIX) }
        .mapNotNull { (_, v) -> runCatching { v.value.hexToByteArray() }.getOrNull()?.let(HolidayCalendar::read) }.sortedBy { it.year }

    private fun stateNow(): State {
        (book.value?.calendar ?: offered)?.let { if (!it) return State.NOT_OFFERED }
        val missing = wanted().filterNot(::isHeld)
        val givenUp = missing.mapNotNull { failures.value[command(it)] }.filter { it.tries >= TRIES }
        return when {
            missing.isEmpty() -> if (DaysOffStore.onBand(context)) State.ON_BAND else State.OFF
            book.value == null && offered == null && heldNow().isEmpty() -> State.UNKNOWN
            // One of the years is still on its way, or about to be.
            givenUp.size < missing.size -> State.WAITING
            givenUp.first().outcome == SettingOutcome.REFUSED -> State.REFUSED
            else -> State.NO_ANSWER
        }
    }

    fun report(): List<String> = listOf("Days off: ${state.value}; the band holds ${held.value.joinToString { "${it.year} (${it.off.size} off, ${it.worked.size} worked)" }.ifEmpty { "nothing" }}")

    private companion object {
        const val PREFIX = "days_off_"
        const val QUIET_MS = 1_000L
        const val ANSWER_MS = 4_000L
        const val TRIES = 2

        fun key(year: Int) = PREFIX + year
    }
}
