package club.touchtech.openmemeband.features

import android.os.SystemClock
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.PhoneAlarm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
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

    /** The band never said how it ended. */
    NO_REPLY,
    REFUSED,
    OUT_OF_REACH,

    /** The band had an alarm of its own at that time. */
    OWN_ALARM,
}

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
    private enum class Answer { OFF, LATER, REFUSED, GONE }

    private class Page(val id: Long, val until: Long)

    /** Ours, while the band may still be showing it. */
    private var page: Page? = null
    private val said = Channel<Incoming>(Channel.UNLIMITED)

    fun start(on: Flow<Boolean>) {
        scope.launch {
            combine(on, phone) { wanted, ringing -> ringing?.since?.takeIf { wanted } }.distinctUntilChanged().collectLatest { id ->
                if (id != null) ring(id) else stop()
            }
        }
    }

    fun onBand(event: Incoming) {
        if (event is Incoming.PhoneAlarmAnswer || (event is Incoming.Ack && event.type == 17 && event.subtype == 16)) said.trySend(event)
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
                while (said.tryReceive().isSuccess) Unit // about another alarm, or another minute of this one
                if (!connection.send(PhoneAlarm.ring(id, at = id), "the phone's alarm")) {
                    delay(RETRY_MS)
                    continue
                }
                val sentAt = clock()
                page = Page(id, until = sentAt + PAGE_MS)
                if (rounds++ == 0) outcome = WristRing.TOLD
                val answer = answer(id)
                if (answer != Answer.GONE) page = null
                when (answer) {
                    Answer.GONE -> Unit
                    Answer.REFUSED -> {
                        outcome = WristRing.REFUSED
                        return
                    }
                    null -> if (outcome == WristRing.TOLD) outcome = WristRing.NO_REPLY
                    Answer.OFF, Answer.LATER -> {
                        val touched = answer == Answer.OFF || clock() - sentAt < UNTOUCHED_MS
                        if (touched) {
                            outcome = if (answer == Answer.OFF) WristRing.OFF else WristRing.SNOOZED
                            // The phone's alarm stops, and this ends with it.
                            if (press(if (answer == Answer.OFF) AlarmButton.OFF else AlarmButton.SNOOZE)) delay(STOPS_MS)
                            outcome = WristRing.WENT_ON
                            return
                        }
                        outcome = WristRing.UNTOUCHED
                        delay(REST_MS)
                    }
                }
            }
        } finally {
            ended(id, outcome)
        }
    }

    /** What the band says of alarm [id]; null when it says nothing for longer than it rings. */
    private suspend fun answer(id: Long): Answer? = withTimeoutOrNull(ANSWER_MS) {
        merge(
            said.receiveAsFlow().mapNotNull { event ->
                when {
                    event is Incoming.PhoneAlarmAnswer && event.id == id -> if (event.off) Answer.OFF else Answer.LATER
                    event is Incoming.Ack && (event.status ?: 0) != 0 -> Answer.REFUSED
                    else -> null
                }
            },
            connection.state.filter { it !is LinkState.Connected }.map { Answer.GONE },
        ).first()
    }

    /** The phone's alarm is over, or no longer for the wrist. The band closes whatever alarm it shows, so it is told only while that is ours. */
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

        /** From here on a "put off" is the band's own. */
        const val UNTOUCHED_MS = 59_000L

        /** How long it is given to answer. */
        const val ANSWER_MS = 75_000L

        /** It shows for 3 s that the alarm was put off, and closing that would close the next ring too. */
        const val REST_MS = 5_000L

        /** How long the phone is given to stop once its button was pressed. */
        const val STOPS_MS = 5_000L
        const val LOOK_MS = 15_000L
        const val RETRY_MS = 1_000L

        /** Minutes it rings for with nobody touching it. Fewer when only a notification says that the phone rings: one that stays says less than a sound. */
        const val MAX_ROUNDS = 10
        const val MAX_UNHEARD = 3
    }
}
