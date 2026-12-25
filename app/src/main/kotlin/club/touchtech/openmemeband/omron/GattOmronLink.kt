package club.touchtech.openmemeband.omron

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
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
 * The link with a device over the phone's Bluetooth. Android takes one thing at a time and answers it later, from a thread of its own, so
 * whoever asks waits here for the turn and then for the answer. The pairing is Android's too. It begins by itself when the device refuses
 * something for want of it, and here it is only waited for: the device refuses whatever it is asked meanwhile.
 */
@SuppressLint("MissingPermission") // A refusal is caught where Android is asked for something.
internal class GattOmronLink private constructor(private val context: Context, private val device: BluetoothDevice, private val asking: (Boolean) -> Unit) : OmronLink {
    private enum class Kind { SEARCH, SWITCH, WRITE, READ }

    private class Answer(val status: Int, val bytes: ByteArray? = null)

    /** Something that Android was asked for. Its answer is null when the link ended first. */
    private class Asked(val kind: Kind, val of: UUID?) {
        val answer = CompletableDeferred<Answer?>()
    }

    override val heard = Channel<OmronHeard>(Channel.UNLIMITED)

    @Volatile override var up = false
        private set

    private var gatt: BluetoothGatt? = null
    private val turn = Mutex()

    @Volatile private var asked: Asked? = null

    /** Whether it connected. */
    private val connected = CompletableDeferred<Boolean>()

    /** The status that Android gave when the link ended. */
    private val ended = CompletableDeferred<Int>()

    /** Android said that the device no longer knows the pairing. */
    private val keyMissing = CompletableDeferred<Unit>()
    private var listener: BroadcastReceiver? = null

    /** The two were paired before this link. */
    private var pairedBefore = false

    /** Android began to pair with it during this link. */
    @Volatile private var pairing = false

    /** What [asking] was told last. */
    private var asks = false

    /** The device took something that it takes only from a phone that is paired. */
    @Volatile private var trusted = false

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

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = answer(Kind.SEARCH, null, Answer(status))

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
            answer(Kind.SWITCH, descriptor.characteristic.uuid, Answer(status))

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) =
            answer(Kind.WRITE, characteristic.uuid, Answer(status))

        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) =
            answer(Kind.READ, characteristic.uuid, Answer(status, value))

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) = hear(characteristic.uuid, value)

        // Until Android 12 it calls these two, and the value is in the characteristic.
        @Suppress("DEPRECATION")
        @Deprecated("Replaced on Android 13")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) =
            answer(Kind.READ, characteristic.uuid, Answer(status, characteristic.value))

        @Suppress("DEPRECATION")
        @Deprecated("Replaced on Android 13")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) = hear(characteristic.uuid, characteristic.value)
    }

    private fun answer(kind: Kind, of: UUID?, answer: Answer) {
        asked?.takeIf { it.kind == kind && it.of == of }?.answer?.complete(answer)
    }

    private fun hear(uuid: UUID, bytes: ByteArray) {
        val ear = EARS.entries.firstOrNull { it.value == uuid }?.key ?: return
        heard.trySend(OmronHeard(ear, bytes))
    }

    private fun end(status: Int) {
        up = false
        ended.complete(status)
        connected.complete(false)
        asked?.answer?.complete(null)
        heard.close()
    }

    // --- one thing at a time ---

    /** Asks Android for something once its turn comes, and waits for the answer. */
    private suspend fun ask(kind: Kind, of: UUID?, start: BluetoothGatt.() -> Int): Answer = turn.withLock {
        // Whoever asked for the one before may have left without its answer.
        asked?.let { before -> withTimeoutOrNull(LEFT_MS) { before.answer.join() } }
        untilPaired()
        val mine = Asked(kind, of)
        asked = mine
        begin(start)
        wait(mine)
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

    private suspend fun wait(mine: Asked): Answer {
        var silent = 0L
        var paired = 0L
        while (silent < ANSWER_MS && paired < PAIRING_MS) {
            withTimeoutOrNull(LOOK_MS) { mine.answer.join() }
            if (mine.answer.isCompleted) return mine.answer.await() ?: throw over("the link ended")
            if (isPairing()) paired += LOOK_MS else silent += LOOK_MS
        }
        throw over("no answer")
    }

    private fun bond(): Int = allowed { device.bondState }

    /** Android asks the person as soon as it begins to pair. */
    private fun isPairing(): Boolean = (bond() == BluetoothDevice.BOND_BONDING).also {
        if (it) pairing = true
        if (it != asks) {
            asks = it
            asking(it)
        }
    }

    private suspend fun untilPaired() {
        if (!isPairing()) return
        withTimeoutOrNull(PAIRING_MS) {
            while (up && isPairing()) {
                delay(LOOK_MS)
                // An Android that mends an old bond takes it apart first, and for a moment there is none. That isn't the end of the pairing.
                if (pairedBefore) withTimeoutOrNull(MENDING_MS) { while (up && bond() == BluetoothDevice.BOND_NONE) delay(LOOK_MS) }
            }
        }
        if (bond() != BluetoothDevice.BOND_BONDED) throw over("not paired")
        delay(AFTER_PAIRING_MS)
    }

    private inline fun <T> allowed(what: () -> T): T = try {
        what()
    } catch (_: SecurityException) {
        throw refused()
    }

    private fun refused() = OmronError(OmronTrouble.NOT_ALLOWED, "Android doesn't let the app use Bluetooth")

    /** Something that the device takes only from a phone that is paired. It is asked again when the refusal was from before the pairing. */
    private suspend fun ask(what: String, kind: Kind, of: UUID, start: BluetoothGatt.() -> Int) {
        repeat(PAIRED_TRIES) {
            val status = ask(kind, of, start).status
            if (status == BluetoothGatt.GATT_SUCCESS) {
                trusted = true
                return
            }
            if (status !in UNPAIRED) throw OmronError(OmronTrouble.SILENT, "it refuses $what, status $status")
            if (bond() == BluetoothDevice.BOND_NONE) throw over("it refuses $what, status $status")
            delay(AGAIN_MS)
        }
        throw if (pairedBefore) OmronError(OmronTrouble.BOND_LOST, "it refuses $what and is paired") else over("it refuses $what and was just paired")
    }

    /** What came to an end here and why, as far as Android tells. */
    private suspend fun over(what: String): OmronError {
        val status = if (ended.isCompleted) ended.await() else null
        // Android tells it a moment after it ends the link.
        if (listener != null && status != null && !trusted) withTimeoutOrNull(KEY_MISSING_MS) { keyMissing.join() }
        val bond = bond()
        val trouble = when {
            !PairedDevices.isBluetoothOn(context) -> OmronTrouble.BLUETOOTH_OFF
            pairedBefore && (bond == BluetoothDevice.BOND_NONE || keyMissing.isCompleted || status in KEY_REFUSED) -> OmronTrouble.BOND_LOST
            bond != BluetoothDevice.BOND_BONDED && pairing -> OmronTrouble.NOT_PAIRED
            else -> OmronTrouble.LOST
        }
        return OmronError(trouble, "$what (status $status, bond $bond)")
    }

    // --- connecting ---

    private suspend fun open() {
        pairedBefore = bond() == BluetoothDevice.BOND_BONDED
        if (pairedBefore && Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) listenForLostPairings()
        @Suppress("DEPRECATION") // The one that takes its place is from Android 17 on, and this one goes through it there.
        gatt = allowed { device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE) } ?: throw over("Android has no Bluetooth to connect with")
        if (withTimeoutOrNull(CONNECT_MS) { connected.await() } != true) throw over("not connected")
        // A device that is asked for something in its first moments may hang up.
        withTimeoutOrNull(SETTLE_MS) { ended.join() }
        repeat(2) { attempt ->
            if (attempt > 0) delay(SEARCH_AGAIN_MS)
            ask(Kind.SEARCH, null) { if (discoverServices()) TAKEN else BUSY }
            if (gatt!!.getService(OMRON) != null) return
        }
        throw OmronError(OmronTrouble.OTHER_MODEL, "it has nothing of what an Omron has")
    }

    private fun listenForLostPairings() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val of = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                if (of?.address == device.address) keyMissing.complete(Unit)
            }
        }
        // The one who tells is Android's Bluetooth, which is another app to this one.
        ContextCompat.registerReceiver(context, receiver, IntentFilter(BluetoothDevice.ACTION_KEY_MISSING), ContextCompat.RECEIVER_EXPORTED)
        listener = receiver
    }

    @Synchronized
    override fun close() {
        end(BluetoothGatt.GATT_SUCCESS)
        listener?.let(context::unregisterReceiver)
        listener = null
        val gatt = gatt ?: return
        this.gatt = null
        try {
            gatt.disconnect()
            gatt.close()
        } catch (_: SecurityException) {
            // Without the permission the link is gone too.
        }
    }

    // --- what the visit needs ---

    private fun place(service: UUID, uuid: UUID): BluetoothGattCharacteristic? = gatt?.getService(service)?.getCharacteristic(uuid)

    private suspend fun ours(uuid: UUID): BluetoothGattCharacteristic {
        if (!up) throw over("the link ended")
        return place(OMRON, uuid) ?: throw OmronError(OmronTrouble.OTHER_MODEL, "it lacks a part of what an Omron has")
    }

    override suspend fun listen(ear: OmronEar, on: Boolean) {
        val place = ours(EARS.getValue(ear))
        val switch = place.getDescriptor(SWITCH) ?: throw OmronError(OmronTrouble.OTHER_MODEL, "it has nothing to turn its voice on with")
        val value = when {
            !on -> BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            place.has(BluetoothGattCharacteristic.PROPERTY_NOTIFY) -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        ask(if (on) "to speak" else "to stop speaking", Kind.SWITCH, place.uuid) {
            // The first is for Android to pass on what comes, and the second for the device to say it.
            setCharacteristicNotification(place, on)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                writeDescriptor(switch, value)
            } else {
                @Suppress("DEPRECATION")
                switch.value = value
                @Suppress("DEPRECATION")
                if (writeDescriptor(switch)) TAKEN else BUSY
            }
        }
    }

    override suspend fun knock(letter: ByteArray, confirmed: Boolean) = write("the letter to its lock", ours(LOCK), letter, confirmed)

    override suspend fun ask(message: ByteArray) {
        val place = ours(QUESTIONS)
        write("a question", place, message, confirmed = place.has(BluetoothGattCharacteristic.PROPERTY_WRITE))
    }

    private suspend fun write(what: String, place: BluetoothGattCharacteristic, bytes: ByteArray, confirmed: Boolean) {
        val type = if (confirmed) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        ask(what, Kind.WRITE, place.uuid) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                writeCharacteristic(place, bytes, type)
            } else {
                place.writeType = type
                @Suppress("DEPRECATION")
                place.value = bytes
                @Suppress("DEPRECATION")
                if (writeCharacteristic(place)) TAKEN else BUSY
            }
        }
    }

    override suspend fun model(): String? = read(INFORMATION, MODEL)?.decodeToString()?.trim { it <= ' ' }?.ifEmpty { null }

    override suspend fun battery(): Int? = read(BATTERY, BATTERY_LEVEL)?.firstOrNull()?.toInt()?.takeIf { it in 0..100 }

    private suspend fun read(service: UUID, uuid: UUID): ByteArray? {
        val place = place(service, uuid)?.takeIf { it.has(BluetoothGattCharacteristic.PROPERTY_READ) } ?: return null
        val answer = ask(Kind.READ, uuid) { if (readCharacteristic(place)) TAKEN else BUSY }
        return answer.bytes.takeIf { answer.status == BluetoothGatt.GATT_SUCCESS }
    }

    private fun BluetoothGattCharacteristic.has(property: Int) = properties and property != 0

    companion object {
        /** Throws an [OmronError] when the [device] can't be reached. [asking] is told when Android begins to ask the person whether to pair, and when that is over. */
        suspend fun to(device: BluetoothDevice, context: Context, asking: (Boolean) -> Unit = {}): OmronLink {
            if (!PairedDevices.isBluetoothOn(context)) throw OmronError(OmronTrouble.BLUETOOTH_OFF, "Bluetooth is off")
            repeat(CONNECT_TRIES) { attempt ->
                if (attempt > 0) delay(CONNECT_AGAIN_MS)
                val link = GattOmronLink(context.applicationContext ?: context, device, asking)
                try {
                    link.open()
                    return link
                } catch (e: Throwable) {
                    link.close()
                    // The first try fails often, and a later one of the same device works.
                    if (e !is OmronError || e.trouble != OmronTrouble.LOST || attempt == CONNECT_TRIES - 1) throw e
                    LogBook.i("Omron link: try ${attempt + 1}, ${e.message}")
                }
            }
            error("the last try either gives the link or throws")
        }

        private val OMRON = UUID.fromString("ecbe3980-c9a2-11e1-b1bd-0002a5d5c51b")
        private val LOCK = UUID.fromString("b305b680-aee7-11e1-a730-0002a5d5c51b")
        private val QUESTIONS = UUID.fromString("db5b55e0-aee7-11e1-965e-0002a5d5c51b")
        private val EARS = mapOf(
            OmronEar.FIRST to UUID.fromString("49123040-aee8-11e1-a74d-0002a5d5c51b"),
            OmronEar.SECOND to UUID.fromString("4d0bf320-aee8-11e1-a0d9-0002a5d5c51b"),
            OmronEar.THIRD to UUID.fromString("5128ce60-aee8-11e1-b84b-0002a5d5c51b"),
            OmronEar.FOURTH to UUID.fromString("560f1420-aee8-11e1-8184-0002a5d5c51b"),
            OmronEar.LOCK to LOCK,
        )

        // The ones that every Bluetooth device has in common.
        private val INFORMATION = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
        private val MODEL = UUID.fromString("00002a24-0000-1000-8000-00805f9b34fb")
        private val BATTERY = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
        private val BATTERY_LEVEL = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")

        /** Of each characteristic that speaks: whether it does. */
        private val SWITCH = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        // What Android says when it is asked for something: numbers of BluetoothStatusCodes, which exist since Android 13.
        private const val TAKEN = 0
        private const val NOT_ALLOWED = 6
        private const val BUSY = 201

        /** Statuses of a refusal for want of a pairing: too little authentication, too little encryption, and a pairing that failed. */
        private val UNPAIRED = setOf(BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION, BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION, 137)

        /** Statuses of a link that ended because the two don't share a key: it was refused, it is missing, and it doesn't open what comes. */
        private val KEY_REFUSED = setOf(5, 6, 61)

        private const val CONNECT_TRIES = 3
        private const val CONNECT_MS = 10_000L
        private const val CONNECT_AGAIN_MS = 1_000L

        /** As hass-omron does it (MIT, see NOTICE). */
        private const val SETTLE_MS = 1_500L
        private const val SEARCH_AGAIN_MS = 500L

        private const val BUSY_TRIES = 20
        private const val BUSY_MS = 50L
        private const val LEFT_MS = 2_000L
        private const val ANSWER_MS = 8_000L

        /** Android gives up on a pairing after half a minute. */
        private const val PAIRING_MS = 40_000L

        /** The two may still be handing each other their keys when Android says that they are paired. Cut then, the pairing is no good. */
        private const val AFTER_PAIRING_MS = 500L
        private const val LOOK_MS = 250L

        /** Far more than Android 17 took on an emulator, which was under half a second. */
        private const val MENDING_MS = 3_000L

        private const val PAIRED_TRIES = 3
        private const val AGAIN_MS = 1_000L
        private const val KEY_MISSING_MS = 1_000L
    }
}
