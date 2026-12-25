package club.touchtech.openmemeband.data

import android.bluetooth.BluetoothSocket
import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.protocol.auth.SessionKeys
import club.touchtech.openmemeband.protocol.transport.DataPayload
import club.touchtech.openmemeband.protocol.transport.FrameType
import club.touchtech.openmemeband.protocol.transport.SppV1
import club.touchtech.openmemeband.protocol.transport.SppV2Frame
import club.touchtech.openmemeband.protocol.transport.SppV2Reader
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowBluetoothDevice
import org.robolectric.util.ReflectionHelpers

/**
 * The phone's Bluetooth socket, with a [SimulatedBand] at the other end once it is [SimulatedBand.turnOn]. A test then runs
 * everything the phone does: the search, the login, the reader and the writer, the keep-alive and the reconnects.
 * Every test has this socket (robolectric.properties), so they all run in the same sandbox.
 */
@Implements(BluetoothSocket::class)
class ShadowBandSocket {
    private var line: BandLine? = null

    @Volatile private var closed = false

    @Implementation
    fun connect() {
        val band = inReach
        // A phone looks for about five seconds before it gives up; a test hasn't got them.
        if (closed || band == null) throw IOException(NOT_FOUND).also { DelayClock.sleep(50) }
        line = band.pickUp()
    }

    @Implementation
    fun isConnected(): Boolean = line?.isOpen == true

    @Implementation
    fun getInputStream(): InputStream = checkNotNull(line).fromBand

    @Implementation
    fun getOutputStream(): OutputStream = checkNotNull(line).toBand

    @Implementation
    fun close() {
        closed = true
        line?.hangUp()
        // Robolectric gives every connection of the process the same socket. A phone gives each its own.
        ReflectionHelpers.setStaticField(ShadowBluetoothDevice::class.java, "bluetoothSocket", null)
    }

    companion object {
        /** The band this phone finds; null while none is in reach. */
        @Volatile var inReach: SimulatedBand? = null

        /** What Android says when the band doesn't answer. */
        private const val NOT_FOUND = "read failed, socket might closed or timeout, read ret: -1"
    }
}

/** One connection, from login to loss: the band's end of it. What the band does here runs on the band's own thread. */
class BandLine(private val band: SimulatedBand, private val key: AuthKey, private val capabilities: Long) {
    private val arrived = LinkedBlockingQueue<ByteArray>()
    private val frames = SppV2Reader()
    private var keys: SessionKeys? = null
    private var sequence = 0

    @Volatile var isOpen = true
        private set

    /** Out of reach: neither end hears the other, and neither has noticed yet. */
    @Volatile var silent = false

    /** Logged in: from here on both sides encrypt. */
    @Volatile var ready = false
        private set

    /** Sent and not acknowledged by the app. */
    val unanswered: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    val fromBand = object : InputStream() {
        private var rest = ByteArray(0)

        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }

        override fun read(into: ByteArray, at: Int, length: Int): Int {
            while (rest.isEmpty()) {
                if (!isOpen) throw IOException("bt socket closed, read return: -1")
                rest = arrived.take()
            }
            val n = minOf(length, rest.size)
            rest.copyInto(into, at, 0, n)
            rest = rest.copyOfRange(n, rest.size)
            return n
        }
    }

    val toBand = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(bytes: ByteArray, at: Int, length: Int) {
            if (!isOpen) throw IOException("Broken pipe")
            val said = bytes.copyOfRange(at, at + length)
            if (!silent) band.onItsThread { if (isOpen) hear(said) }
        }
    }

    fun hangUp() {
        if (isOpen) band.hungUp(this)
        isOpen = false
        // Whoever is reading hears of it.
        arrived += ByteArray(0)
    }

    /** Sends a command, or with [channel] 5 a piece of a file. */
    fun say(body: ByteArray, channel: Int = DataPayload.CHANNEL_COMMAND, hidden: SessionKeys? = keys?.takeIf { ready }) {
        val number = sequence
        sequence = (sequence + 1) and 0xFF
        if (channel == DataPayload.CHANNEL_COMMAND) unanswered += number
        transmit(SppV2Frame(FrameType.DATA, number, DataPayload(channel, hidden != null, hidden?.decryptStream(body) ?: body).encode()).encode())
    }

    private fun transmit(bytes: ByteArray) {
        if (isOpen && !silent) arrived += bytes
    }

    private fun hear(bytes: ByteArray) {
        if (bytes.contentEquals(SppV1.versionRequest())) {
            // Transport version 2.0.0, as any band from the Band 8 on.
            transmit(byteArrayOf(0xBA.toByte(), 0xDC.toByte(), 0xFE.toByte(), 0, 0x80.toByte(), 6, 0, 0, 0, 0, 2, 0, 0, 0xEF.toByte()))
            return
        }
        for (frame in frames.feed(bytes)) when (frame.type) {
            FrameType.SESSION_CONFIG -> transmit(SppV2Frame(FrameType.SESSION_CONFIG, 0, byteArrayOf(2, 1, 3, 0, 1, 0, 0)).encode())
            FrameType.ACK -> unanswered -= frame.sequence
            FrameType.NACK -> Unit
            FrameType.DATA -> {
                transmit(SppV2Frame.ack(frame.sequence).encode())
                val data = DataPayload.decode(frame.payload)
                if (data.channel == DataPayload.CHANNEL_DATA) band.receivePart(data.body)
                if (data.channel != DataPayload.CHANNEL_COMMAND) continue
                if (ready) band.receive(if (data.encrypted) checkNotNull(keys).encryptStream(data.body) else data.body) else if (band.reads(data.body)) logIn(Message(data.body))
            }
        }
    }

    /** docs/protocol/pairing-and-auth.md §1: each side proves that it holds the key. */
    private fun logIn(request: Message) {
        val account = checkNotNull(request.message(3))
        when (request.int(2)) {
            26 -> {
                val phoneNonce = checkNotNull(account.message(30)?.bytes(1))
                val nonce = ByteArray(SessionKeys.NONCE_SIZE) { (it + 1).toByte() }
                val mine = SessionKeys.derive(key, phoneNonce, nonce)
                keys = mine
                val secret = ReflectionHelpers.getField<ByteArray>(mine, "decryptionKey")
                val proof = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }.doFinal(nonce + phoneNonce)
                say(band.says(Fields().int(1, 1).int(2, 26).message(3, Fields().message(31, Fields().bytes(1, nonce).bytes(2, proof))).encode()))
            }
            27 -> {
                val right = account.message(32)?.bytes(1).contentEquals(checkNotNull(keys).appConfirmation())
                val answer = band.says(Fields().int(1, 1).int(2, 27).message(3, Fields().message(33, Fields().bool(1, right).int(2, capabilities.toInt()).int(3, 5))).encode())
                // The phone is connected as soon as it hears this. A workout begun on the wrist right then isn't one begun out of reach.
                ready = right
                say(answer, hidden = null)
                if (right) band.greet()
            }
        }
    }
}
