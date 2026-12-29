package club.touchtech.openmemeband.airsense

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import club.touchtech.openmemeband.data.PairedDevices
import club.touchtech.openmemeband.diagnostics.LogBook
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The link with a machine over the phone's Bluetooth. Android takes one thing at a time and answers it later, from a thread of its own, so whoever asks
 * waits here for the turn and then for the answer. Android has nothing to pair: the machine knows a phone by its code, and seals what it says.
 */
@SuppressLint("MissingPermission") // A refusal is caught where Android is asked for something.
internal class GattAirSenseLink private constructor(private val context: Context, private val device: BluetoothDevice) : AirSenseLink {
    private enum class Kind { PACKET, SEARCH, SWITCH, WRITE }

    /** Something that Android was asked for. Its answer is a status, or null when the link ended first. */
    private class Asked(val kind: Kind) {
        val answer = CompletableDeferred<Int?>()
    }

    override val heard = Channel<ByteArray>(Channel.UNLIMITED)

    @Volatile override var up = false
        private set

    private var gatt: BluetoothGatt? = null
    private val turn = Mutex()

    @Volatile private var asked: Asked? = null

    /** Whether it connected. */
    private val connected = CompletableDeferred<Boolean>()

    /** The status that Android gave when the link ended. */
    private val ended = CompletableDeferred<Int>()

    /** How many bytes go in one piece. The machine refuses a longer one, which Android would cut by itself in a way that it doesn't take. */
    @Volatile private var fits = LEAST_PACKET - PACKET_HEAD

    // --- what Android tells ---

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                up = true
                connected.complete(true)
            } else if (newState != BluetoothProfile.STATE_CONNECTING) {
                end(status)
            }
        }

        /** Also when nobody asked: the machine may say by itself how long its packets are. */
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) fits = (mtu - PACKET_HEAD).coerceIn(LEAST_PACKET - PACKET_HEAD, MOST_PIECE)
            answer(Kind.PACKET, status)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = answer(Kind.SEARCH, status)

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) = answer(Kind.SWITCH, status)

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) = answer(Kind.WRITE, status)

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) = hear(characteristic, value)

        // Until Android 12 it calls this one, and the value is in the characteristic.
        @Suppress("DEPRECATION")
        @Deprecated("Replaced on Android 13")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) = hear(characteristic, characteristic.value)
    }

    private fun answer(kind: Kind, status: Int) {
        asked?.takeIf { it.kind == kind }?.answer?.complete(status)
    }

    private fun hear(from: BluetoothGattCharacteristic, bytes: ByteArray) {
        if (from.uuid == SAID) heard.trySend(bytes)
    }

    private fun end(status: Int) {
        up = false
        ended.complete(status)
        connected.complete(false)
        asked?.answer?.complete(null)
        heard.close()
    }

    // --- one thing at a time ---

    /** Asks Android for something once its turn comes, and waits for the status that it answers with. */
    private suspend fun ask(kind: Kind, start: BluetoothGatt.() -> Int): Int = turn.withLock {
        // Whoever asked for the one before may have left without its answer.
        asked?.let { before -> withTimeoutOrNull(LEFT_MS) { before.answer.join() } }
        val mine = Asked(kind)
        asked = mine
        begin(start)
        withTimeoutOrNull(ANSWER_MS) { mine.answer.join() } ?: throw over("no answer")
        mine.answer.await() ?: throw over("the link ended")
    }

    private suspend fun begin(start: BluetoothGatt.() -> Int) {
        repeat(BUSY_TRIES) {
            if (!up) throw over("the link ended")
            when (val code = allowed { gatt!!.start() }) {
                TAKEN -> return
                BUSY -> delay(BUSY_MS)
                else -> throw if (code == NOT_ALLOWED) refused() else over("Android didn't take it, code $code")
            }
        }
        throw over("Android is busy with something that never ends")
    }

    private inline fun <T> allowed(what: () -> T): T = try {
        what()
    } catch (_: SecurityException) {
        throw refused()
    }

    private fun refused() = AirSenseError(AirSenseTrouble.NOT_ALLOWED, "Android doesn't let the app use Bluetooth")

    /** What came to an end here and why, as far as Android tells. */
    private suspend fun over(what: String): AirSenseError {
        val status = if (ended.isCompleted) ended.await() else null
        return AirSenseError(if (PairedDevices.isBluetoothOn(context)) AirSenseTrouble.LOST else AirSenseTrouble.BLUETOOTH_OFF, "$what (status $status)")
    }

    // --- connecting ---

    private suspend fun open() {
        @Suppress("DEPRECATION") // The one that takes its place is from Android 17 on, and this one goes through it there.
        gatt = allowed { device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE) } ?: throw over("Android has no Bluetooth to connect with")
        if (withTimeoutOrNull(CONNECT_MS) { connected.await() } != true) throw over("not connected")
        // The machine may have something to say about its packets first.
        withTimeoutOrNull(SETTLE_MS) { ended.join() }
        askForLongPackets()
        val voice = voice()
        // A night is thousands of packets.
        allowed { gatt!!.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
        listen(voice)
    }

    /** Without them the visit takes longer, and goes the same. */
    private suspend fun askForLongPackets() {
        try {
            ask(Kind.PACKET) { if (requestMtu(LONGEST_PACKET)) TAKEN else BUSY }
        } catch (e: AirSenseError) {
            if (e.trouble != AirSenseTrouble.LOST || !up) throw e
        }
    }

    private suspend fun voice(): BluetoothGattCharacteristic {
        repeat(2) { attempt ->
            if (attempt > 0) delay(SEARCH_AGAIN_MS)
            ask(Kind.SEARCH) { if (discoverServices()) TAKEN else BUSY }
            place(SAID)?.let { return it }
        }
        throw other()
    }

    private fun place(uuid: UUID): BluetoothGattCharacteristic? = gatt?.getService(AIRSENSE)?.getCharacteristic(uuid)

    private fun other() = AirSenseError(AirSenseTrouble.OTHER_MODEL, "it has nothing of what an AirSense 11 has")

    private suspend fun listen(voice: BluetoothGattCharacteristic) {
        val switch = voice.getDescriptor(SWITCH) ?: throw other()
        val status = ask(Kind.SWITCH) {
            // This one is for Android to pass on what comes, and the switch for the machine to say it.
            setCharacteristicNotification(voice, true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                writeDescriptor(switch, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                switch.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                if (writeDescriptor(switch)) TAKEN else BUSY
            }
        }
        if (status != BluetoothGatt.GATT_SUCCESS) throw AirSenseError(AirSenseTrouble.SILENT, "it refuses to speak, status $status")
    }

    override suspend fun say(message: ByteArray) {
        if (!up) throw over("the link ended")
        val place = place(ASKED) ?: throw other()
        var from = 0
        while (from < message.size) {
            val piece = message.copyOfRange(from, minOf(from + fits, message.size))
            val status = ask(Kind.WRITE) { write(place, piece) }
            if (status != BluetoothGatt.GATT_SUCCESS) throw AirSenseError(AirSenseTrouble.SILENT, "it refuses a message, status $status")
            from += piece.size
        }
    }

    private fun BluetoothGatt.write(place: BluetoothGattCharacteristic, bytes: ByteArray): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return writeCharacteristic(place, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        place.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        @Suppress("DEPRECATION")
        place.value = bytes
        @Suppress("DEPRECATION")
        return if (writeCharacteristic(place)) TAKEN else BUSY
    }

    @Synchronized
    override fun close() {
        end(BluetoothGatt.GATT_SUCCESS)
        val gatt = gatt ?: return
        this.gatt = null
        try {
            gatt.disconnect()
            gatt.close()
        } catch (_: SecurityException) {
            // Without the permission the link is gone too.
        }
    }

    companion object {
        /** Throws an [AirSenseError] when the [device] can't be reached. */
        suspend fun to(device: BluetoothDevice, context: Context): AirSenseLink {
            if (!PairedDevices.isBluetoothOn(context)) throw AirSenseError(AirSenseTrouble.BLUETOOTH_OFF, "Bluetooth is off")
            repeat(CONNECT_TRIES) { attempt ->
                if (attempt > 0) delay(CONNECT_AGAIN_MS)
                val link = GattAirSenseLink(context.applicationContext ?: context, device)
                try {
                    link.open()
                    return link
                } catch (e: Throwable) {
                    link.close()
                    // The first try fails often, and a later one of the same machine works.
                    if (e !is AirSenseError || e.trouble != AirSenseTrouble.LOST || attempt == CONNECT_TRIES - 1) throw e
                    LogBook.i("AirSense link: try ${attempt + 1}, ${e.message}")
                }
            }
            error("the last try either gives the link or throws")
        }

        /** What the machine calls out, and where it is spoken to. */
        val AIRSENSE: UUID = UUID.fromString("0000fd56-0000-1000-8000-00805f9b34fb")
        private val ASKED = UUID.fromString("a6220002-35f1-4b20-afae-cb089d2044aa")
        private val SAID = UUID.fromString("a6220003-35f1-4b20-afae-cb089d2044aa")

        /** Whether it speaks. Every Bluetooth device has it for what it says. */
        private val SWITCH = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        /** What two devices use until they agree on more, the most there is, and what of it isn't for the piece. */
        private const val LEAST_PACKET = 23
        private const val LONGEST_PACKET = 517
        private const val PACKET_HEAD = 3
        private const val MOST_PIECE = 512

        // What Android says when it is asked for something: numbers of BluetoothStatusCodes, which exist since Android 13.
        private const val TAKEN = 0
        private const val NOT_ALLOWED = 6
        private const val BUSY = 201

        private const val CONNECT_TRIES = 3
        private const val CONNECT_MS = 15_000L
        private const val CONNECT_AGAIN_MS = 1_000L
        private const val SETTLE_MS = 600L
        private const val SEARCH_AGAIN_MS = 500L

        private const val BUSY_TRIES = 20
        private const val BUSY_MS = 50L
        private const val LEFT_MS = 2_000L
        private const val ANSWER_MS = 8_000L
    }
}
