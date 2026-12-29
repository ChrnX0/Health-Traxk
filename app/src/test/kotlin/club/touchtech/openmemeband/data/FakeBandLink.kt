package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.protocol.session.BandEvent
import club.touchtech.openmemeband.protocol.wire.ProtoDump
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A band that takes every command and keeps it. [onSend] lets a test answer like the band would. What a Band 10 can't read, and drops
 * without a word, stops the test: see [BandFormats].
 */
class FakeBandLink : BandLink {
    override val state = MutableStateFlow<LinkState>(LinkState.Connected())
    override var isReady = true
    override val readyAddress: String? get() = address.takeIf { isReady }
    override var heardAt: Long? = null

    /** Which band it is, of someone who has two. */
    var address = "AA:BB:CC:DD:EE:FF"
    override val activity = MutableSharedFlow<BandEvent>(extraBufferCapacity = 256)
    override val studies = MutableSharedFlow<BandEvent>(extraBufferCapacity = 256)

    override val bulk = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)

    /** What was sent, oldest first. The sync sends from a thread of its own, also while a test reads this. */
    val sent: MutableList<ByteArray> = CopyOnWriteArrayList()

    /** What the app's log says of each. */
    val labels: MutableList<String> = CopyOnWriteArrayList()

    /** The same, as the "type/subtype" the protocol specs use. */
    val commands: List<String> get() = sent.map(::commandOf)
    var batteryRequests = 0
    var onSend: (ByteArray) -> Unit = {}

    /** Carried away without the phone noticing: what is sent now goes nowhere, and only [onNowhere] sees it. */
    var gone = false
    var onNowhere: (ByteArray) -> Unit = {}
    private val lost = mutableListOf<() -> Unit>()

    override fun send(bytes: ByteArray, label: String, quiet: Boolean, onLost: (() -> Unit)?): Boolean {
        if (!isReady) return false
        labels += label
        if (gone) {
            onLost?.let(lost::add)
            onNowhere(bytes)
            return true
        }
        BandFormats.read(bytes).wrong.let { if (it.isNotEmpty()) throw AssertionError("no Band 10 can read this ${commandOf(bytes)}: $it") }
        sent += bytes
        onSend(bytes)
        return true
    }

    /** The phone notices that the band is out of reach. */
    fun lose() {
        isReady = false
        gone = false
        lost.toList().also { lost.clear() }.forEach { it() }
    }

    override fun refreshBattery() {
        batteryRequests++
    }

    fun count(command: String) = commands.count { it == command }

    companion object {
        /** Type is field 1 of every command and subtype field 2, read by the app's own protobuf reader. */
        fun commandOf(bytes: ByteArray): String {
            val fields = ProtoDump.describe(bytes).lines()
            fun number(field: Int) = fields.first { it.startsWith("$field: ") }.substringAfter(": ")
            return "${number(1)}/${number(2)}"
        }
    }
}
