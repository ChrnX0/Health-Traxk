package club.touchtech.openmemeband.tv

import club.touchtech.openmemeband.protocol.tv.TvException
import club.touchtech.openmemeband.protocol.tv.TvFault
import club.touchtech.openmemeband.protocol.tv.TvKey
import club.touchtech.openmemeband.protocol.tv.TvPress
import club.touchtech.openmemeband.protocol.tv.TvState
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

/** Lets the phone in to a TV after [opensIn], or refuses with [fault], and keeps every key that got there with the moment it did. */
internal class PretendDoor(private val now: () -> Long = { 0 }) : TvDoor {
    var opensIn = 300L

    /** How long the network takes to swallow a key. */
    var takes: (TvKey) -> Long = { 0 }
    var fault: TvFault? = null
    val visits: MutableList<Visit> = CopyOnWriteArrayList()
    val tries: MutableList<Long> = CopyOnWriteArrayList()
    val got: MutableList<Pair<Long, String>> = CopyOnWriteArrayList()
    val keys get() = got.map { it.second }
    val last get() = visits.last()

    override suspend fun open(tv: SavedTv): OpenTv {
        tries += now()
        val why = fault
        delay(opensIn)
        if (why != null) throw TvException(why, "for a test")
        return Visit(tv).also { visits += it }
    }

    inner class Visit(val tv: SavedTv) : OpenTv {
        override var state = TvState(on = true, volume = 18, volumeTop = 25)
        var quiet = 0L
        var broken = false
        var closed = false
        private val over = CompletableDeferred<Unit>()
        private var tell: (TvState) -> Unit = {}

        override fun quietMs() = quiet

        override suspend fun press(key: TvKey, press: TvPress) {
            if (broken || closed) throw IOException("cut")
            delay(takes(key))
            got += now() to (if (press == TvPress.TAP) "$key" else "$key $press")
        }

        override suspend fun listen(onState: (TvState) -> Unit) {
            tell = onState
            over.await()
        }

        override suspend fun close() {
            closed = true
            over.complete(Unit)
        }

        fun hangUp() = over.complete(Unit)

        fun says(state: TvState) {
            this.state = state
            tell(state)
        }
    }
}
