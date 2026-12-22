package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.protocol.session.BandEvent
import club.touchtech.openmemeband.protocol.wire.ProtoDump
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** A band that takes every command and keeps it. [onSend] lets a test answer like the band would. */
class FakeBandLink : BandLink {
    override val state = MutableStateFlow<LinkState>(LinkState.Connected())
    override var isReady = true
    override val readyAddress: String? get() = "AA:BB:CC:DD:EE:FF".takeIf { isReady }
    override val activity = MutableSharedFlow<BandEvent>(extraBufferCapacity = 256)

    /** What was sent, oldest first. */
    val sent = mutableListOf<ByteArray>()

    /** The same, as the "type/subtype" the protocol specs use. */
    val commands: List<String> get() = sent.map(::commandOf)
    var batteryRequests = 0
    var onSend: (ByteArray) -> Unit = {}

    override fun send(bytes: ByteArray, label: String, quiet: Boolean): Boolean {
        if (!isReady) return false
        sent += bytes
        onSend(bytes)
        return true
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
