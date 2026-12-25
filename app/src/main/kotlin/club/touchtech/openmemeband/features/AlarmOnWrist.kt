package club.touchtech.openmemeband.features

import android.os.SystemClock
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.PhoneAlarm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What became of one of the phone's alarms on the wrist. */
enum class WristRing {
    /** The band was told, and the alarm ended on the phone before anyone answered on the wrist. */
    TOLD,

    /** It rang there for a whole minute and nobody touched it. */
    UNTOUCHED,

    /** Turned off, or put off, on the wrist, and the phone stopped. */
    OFF,
    SNOOZED,

    /** Answered on the wrist, and the phone went on ringing. */
    WENT_ON,

    /** Put off on the wrist, and on the phone it couldn't be: it has no snooze left, or no button for it. */
    NO_SNOOZE,

    /** The band never said how it ended. */
    NO_REPLY,
    REFUSED,
    OUT_OF_REACH,

    /** The band had an alarm of its own at that time. */
    OWN_ALARM,
}

/** A ring asked for in the app, to see the wrist do it. [end] is null while it rings. */
data class WristTry(val id: Long, val end: WristRing? = null)

/**
 * Rings the phone's alarm on the wrist too, for as long as the phone rings, and presses on the phone what was pressed on the wrist.
 *
 * What the band does is read in its program (firmware 3.2.7) and was not tried on one: it rings for a minute and then says how that
 * ended. After a minute nobody touched, it says "put off" as well, and never rings again by itself: telling the two apart by the
 * time is what keeps someone asleep from losing the alarm.
 */
class AlarmOnWrist(
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val phone: StateFlow<PhoneRinging?>,
    /** Presses one of the buttons of the phone's alarm. False when it has none like that. */
    private val press: (AlarmButton) -> Boolean,
    /** Whether an alarm of the band's own rings about now. */
    private val ownAlarmRings: () -> Boolean,
    /** An alarm of the phone's is over: when it began to ring, in seconds, and what became of it on the wrist. */
    private val ended: (since: Long, WristRing) -> Unit,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private enum class Answer { OFF, LATER, UNTOUCHED, REFUSED, NONE, GONE }

    /** What the wrist is to ring for: an alarm of the phone's, or a try. */
    private data class Ring(val id: Long, val tried: Boolean)

    private class Page(val id: Long, val until: Long)

    /** Ours, while the band may still be showing it. */
    private var page: Page? = null
    private val said = Channel<Incoming>(Channel.UNLIMITED)

    private val _tried = MutableStateFlow<WristTry?>(null)

    /** The last ring asked for in the app; null before the first, and when there is nothing to tell of it. */
    val tried: StateFlow<WristTry?> = _tried.asStateFlow()

    fun start(on: Flow<Boolean>) {
        scope.launch {
            combine(on, phone, _tried) { wanted, ringing, tried ->
                ringing?.takeIf { wanted }?.let { Ring(it.since, tried = false) } ?: tried?.takeIf { it.end == null }?.let { Ring(it.id, tried = true) }
            }.distinctUntilChanged().collectLatest { ring ->
                when {
                    ring == null -> stop()
                    ring.tried -> tryOut(ring.id)
                    else -> ring(ring.id)
                }
            }
        }
    }

    fun onBand(event: Incoming) {
        if (event is Incoming.PhoneAlarmAnswer || (event is Incoming.Ack && event.type == 17 && event.subtype == 16)) said.trySend(event)
    }

    /** Rings the wrist for a minute with nothing ringing on the phone, to see it work. [at] is now, in seconds. */
    fun tryNow(at: Long) = _tried.update { last ->
        // Two of them never have the same number: what the band says of one is not taken for the other.
        if (last != null && last.end == null) last else WristTry(maxOf(at, (last?.id ?: 0) + 1))
    }

    fun stopTrying() = _tried.update { last -> last?.takeIf { it.end != null } }

    /** How a try ended has been told. One that still rings goes on. */
    fun forgetTry() = _tried.update { last -> last?.takeIf { it.end == null } }

    /** Cancelled when it is stopped in the app, and when an alarm of the phone's begins: then there is nothing to tell. */
    private suspend fun tryOut(id: Long) {
        if (_tried.value != WristTry(id)) return // asked for while the phone's alarm rang
        var end: WristRing? = null
        try {
            end = if (ownAlarmRings()) {
                WristRing.OWN_ALARM
            } else {
                when (show(id)?.let { answer(it) }) {
                    null, Answer.GONE -> WristRing.OUT_OF_REACH
                    Answer.OFF -> WristRing.OFF
                    Answer.LATER -> WristRing.SNOOZED
                    Answer.UNTOUCHED -> WristRing.UNTOUCHED
                    Answer.REFUSED -> WristRing.REFUSED
                    Answer.NONE -> WristRing.NO_REPLY
                }
            }
            LogBook.i("The phone's alarm, tried on the wrist: ${end.name.lowercase()}")
        } finally {
            _tried.compareAndSet(WristTry(id), end?.let { WristTry(id, it) })
        }
    }

    /** Cancelled when the phone's alarm ends. */
    private suspend fun ring(id: Long) {
        var outcome = WristRing.OUT_OF_REACH
        try {
            var rounds = 0
            while (rounds < if (phone.value?.heard == true) MAX_ROUNDS else MAX_UNHEARD) {
                connection.state.first { it is LinkState.Connected }
                // They share one page there: ours would take the place of the band's own alarm, which would then never be answered.
                if (ownAlarmRings()) {
                    if (rounds == 0) outcome = WristRing.OWN_ALARM
                    delay(LOOK_MS)
                    continue
                }
                val shown = show(id)
                if (shown == null) {
                    delay(RETRY_MS)
                    continue
                }
                if (rounds++ == 0) outcome = WristRing.TOLD
                when (answer(shown)) {
                    Answer.GONE -> Unit
                    Answer.REFUSED -> {
                        outcome = WristRing.REFUSED
                        return
                    }
                    Answer.NONE -> if (outcome == WristRing.TOLD) outcome = WristRing.NO_REPLY
                    Answer.UNTOUCHED -> {
                        outcome = WristRing.UNTOUCHED
                        delay(REST_MS)
                    }
                    Answer.OFF -> {
                        outcome = WristRing.OFF
                        // The phone's alarm stops, and this ends with it.
                        if (press(AlarmButton.OFF)) delay(STOPS_MS)
                        outcome = WristRing.WENT_ON
                        return
                    }
                    // Whoever puts it off counts on being woken later. While the phone rings on nothing else will, so the wrist does too.
                    Answer.LATER -> {
                        val pressed = press(AlarmButton.SNOOZE)
                        outcome = if (pressed) WristRing.SNOOZED else WristRing.NO_SNOOZE
                        delay(STOPS_MS)
                        if (pressed) outcome = WristRing.WENT_ON
                    }
                }
            }
        } finally {
            stopTrying()
            ended(id, outcome)
        }
    }

    /** Rings the wrist for one minute; null when that can't be sent. */
    private fun show(id: Long): Page? {
        while (said.tryReceive().isSuccess) Unit // about another alarm, or another minute of this one
        // Before it is told: on a busy phone the band has begun its minute while this still comes back, and its own "put off" would seem pressed.
        val until = clock() + PAGE_MS
        if (!connection.send(PhoneAlarm.ring(id, at = id), "the phone's alarm")) return null
        return Page(id, until).also { page = it }
    }

    /** What the band says of the alarm it shows; nothing at all, when it takes longer than it rings. */
    private suspend fun answer(shown: Page): Answer {
        val answer = withTimeoutOrNull(ANSWER_MS) {
            merge(
                said.receiveAsFlow().mapNotNull { event ->
                    when {
                        event is Incoming.PhoneAlarmAnswer && event.id == shown.id -> if (event.off) Answer.OFF else Answer.LATER
                        event is Incoming.Ack && (event.status ?: 0) != 0 -> Answer.REFUSED
                        else -> null
                    }
                },
                connection.state.filter { it !is LinkState.Connected }.map { Answer.GONE },
            ).first()
        } ?: Answer.NONE
        if (answer != Answer.GONE) page = null
        return if (answer == Answer.LATER && clock() >= shown.until - LAST_MS) Answer.UNTOUCHED else answer
    }

    /** Nothing rings any more, or no longer for the wrist. The band closes whatever alarm it shows, so it is told only while that is ours. */
    private suspend fun stop() {
        val shown = page ?: return
        while (true) {
            withTimeoutOrNull(shown.until - clock()) { connection.state.first { it is LinkState.Connected } } ?: break
            if (connection.send(PhoneAlarm.over(shown.id), "the phone's alarm is over")) break
            delay(RETRY_MS)
        }
        page = null
    }

    private companion object {
        /** How long the band rings before it closes the page by itself. */
        const val PAGE_MS = 60_000L

        /** In this last part of the minute a "put off" is the band's own. */
        const val LAST_MS = 1_000L

        /** How long it is given to answer. */
        const val ANSWER_MS = 75_000L

        /** It shows for 3 s that the alarm was put off, and closing that would close the next ring too. */
        const val REST_MS = 5_000L

        /** How long the phone is given to stop once its button was pressed. No shorter than [REST_MS]: after "put off" the wrist may ring again. */
        const val STOPS_MS = 5_000L
        const val LOOK_MS = 15_000L
        const val RETRY_MS = 1_000L

        /** Minutes it rings for with nobody touching it. Fewer when only a notification says that the phone rings: one that stays says less than a sound. */
        const val MAX_ROUNDS = 10
        const val MAX_UNHEARD = 3
    }
}
