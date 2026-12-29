package club.touchtech.openmemeband.airsense

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.Build
import club.touchtech.openmemeband.omron.ShadowOmronGatt
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.util.ReflectionHelpers

/**
 * A [machine] as the Bluetooth of an Android phone has it: whoever connects to its address gets a link that behaves as a phone's does, one thing at a
 * time and each answered later, as `OmronInReach` does for a scale. What the machine does of its own comes from hms-cpap and hass-resmed-airsense:
 * it takes one phone at a time, calls out only while it has none, may say by itself how much fits in one piece, and refuses a piece that doesn't fit.
 */
internal class AirSenseInReach(val machine: PretendAirSense, val scope: CoroutineScope) {
    /** The machine as Android gives it to an app. */
    val android: BluetoothDevice = adapter.getRemoteDevice(machine.mac)

    /** What comes of each try to connect, the first being 1: a status of Android's, or null when nothing comes at all. */
    @Volatile var connects: (Int) -> Int? = { BluetoothGatt.GATT_SUCCESS }

    /** The most that it takes in one packet, of which three bytes aren't for what is said. */
    @Volatile var packet = 247

    /** It says that by itself as soon as they connect. */
    @Volatile var saysPacket = false

    /** What Android answers when the app asks for longer packets: a status, or null when nothing comes at all. */
    @Volatile var agrees: Int? = BluetoothGatt.GATT_SUCCESS

    /** What each search of its services finds, the first being 1. */
    @Volatile var shows: (Int) -> List<BluetoothGattService> = { services() }

    /** The status with which "listen" or "say" is refused. */
    @Volatile var refuses: (String) -> Int? = { null }

    /** What never gets an answer from Android, by the same words. */
    @Volatile var swallows: (String) -> Boolean = { false }

    /** How many times Android says that it is busy before it takes the next thing. */
    @Volatile var busyFor = 0

    /** It is unplugged, or too far for anybody to hear it. */
    @Volatile var away = false

    /** Every link that was opened with it. */
    val links = CopyOnWriteArrayList<ShadowAirSenseGatt>()

    fun appear() = apply { near[machine.mac] = this }

    /** It calls out, to whoever searches for something like it. */
    fun call(name: String? = machine.airName, service: Boolean = true) {
        val parts = listOfNotNull(byteArrayOf(1, 6), if (service) byteArrayOf(3, 0x56, 0xFD.toByte()) else null, name?.let { byteArrayOf(9) + it.encodeToByteArray() })
        val bytes = parts.fold(byteArrayOf()) { all, part -> all + part.size.toByte() + part }
        val record = ReflectionHelpers.callStaticMethod<ScanRecord>(ScanRecord::class.java, "parseFromBytes", ReflectionHelpers.ClassParameter.from(ByteArray::class.java, bytes))
        val result = ScanResult(android, 0b11011, BluetoothDevice.PHY_LE_1M, 0, ScanResult.SID_NOT_PRESENT, ScanResult.TX_POWER_NOT_PRESENT, -60, ScanResult.PERIODIC_INTERVAL_NOT_PRESENT, record, 0)
        for (search in adapter.bluetoothLeScanner?.let { shadowOf(it).activeScans }.orEmpty()) {
            val wanted = search.scanFilters().isEmpty() || search.scanFilters().any { it.matches(result) }
            if (wanted) search.scanCallback()?.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, result)
        }
    }

    /** It calls all the time that no phone has it, [every] so many milliseconds. */
    fun callOut(every: Long = 500) = apply {
        scope.launch {
            while (true) {
                delay(every)
                if (!away && links.none { it.on }) call()
            }
        }
    }

    fun services() = listOf(
        BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            check(addCharacteristic(BluetoothGattCharacteristic(ASKED, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE)))
            val voice = BluetoothGattCharacteristic(SAID, BluetoothGattCharacteristic.PROPERTY_NOTIFY, BluetoothGattCharacteristic.PERMISSION_READ)
            check(voice.addDescriptor(BluetoothGattDescriptor(SWITCH, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE)))
            check(addCharacteristic(voice))
        },
    )

    companion object {
        val near = ConcurrentHashMap<String, AirSenseInReach>()

        // Written again on purpose. With the app's own ones a wrong digit there would pass.
        val SERVICE: UUID = UUID.fromString("0000fd56-0000-1000-8000-00805f9b34fb")
        val ASKED: UUID = UUID.fromString("a6220002-35f1-4b20-afae-cb089d2044aa")
        val SAID: UUID = UUID.fromString("a6220003-35f1-4b20-afae-cb089d2044aa")
        val SWITCH: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        val adapter: BluetoothAdapter get() = RuntimeEnvironment.getApplication().getSystemService(BluetoothManager::class.java).adapter
    }
}

/** The phone's end of a link with a machine that is [AirSenseInReach]. With none there it is what the tests of the Omrons have. */
@Implements(BluetoothGatt::class)
internal class ShadowAirSenseGatt : ShadowOmronGatt() {
    @RealObject private lateinit var phone: BluetoothGatt
    private lateinit var told: BluetoothGattCallback
    private var reach: AirSenseInReach? = null

    /** The two are connected. */
    @Volatile var on = false
        private set
    private var packet = LEAST
    private var searches = 0
    private var found = emptyList<BluetoothGattService>()

    /** Only what is asked in good order is taken. */
    private var busy = false

    /** The phone passes on to the app what the machine says. The machine has its own switch for whether it speaks at all. */
    private var passesOn = false
    private var speaks = false

    override fun setGattCallback(callback: BluetoothGattCallback) {
        super.setGattCallback(callback)
        told = callback
        val reach = AirSenseInReach.near[phone.device.address] ?: return
        check(reach.links.none { it.on }) { "two links with one machine" }
        this.reach = reach
        reach.links += this
        val status = reach.connects(reach.links.size) ?: return
        later(400) {
            if (status != BluetoothGatt.GATT_SUCCESS) return@later callback.onConnectionStateChange(phone, status, BluetoothProfile.STATE_DISCONNECTED)
            on = true
            reach.machine.speak = ::pass
            reach.machine.hangUp = { ended(BY_THE_DEVICE) }
            reach.machine.pieceSize = LEAST - 3
            reach.machine.connected()
            callback.onConnectionStateChange(phone, status, BluetoothProfile.STATE_CONNECTED)
            if (reach.saysPacket) later(100) { agree(reach.packet) }
        }
    }

    private fun later(millis: Long, what: suspend () -> Unit) {
        reach!!.scope.launch {
            delay(millis)
            if (!closed) what()
        }
    }

    private fun agree(size: Int) {
        if (!on) return
        packet = size
        reach!!.machine.pieceSize = size - 3
        told.onMtuChanged(phone, size, BluetoothGatt.GATT_SUCCESS)
    }

    override fun ended(status: Int) {
        if (reach == null) return super.ended(status)
        if (!on) return
        on = false
        busy = false
        reach!!.machine.left()
        told.onConnectionStateChange(phone, status, BluetoothProfile.STATE_DISCONNECTED)
    }

    @Implementation
    override fun disconnect() {
        if (reach == null) return super.disconnect()
        leave()
    }

    @Implementation
    override fun close() {
        super.close()
        if (reach != null) leave()
    }

    /** For the phone it is over at once. The machine notices when it is done with what it was doing. */
    private fun leave() {
        if (!on) return
        on = false
        reach!!.let { it.scope.launch { it.machine.left() } }
    }

    // --- what the app asks for ---

    /** Since Android 14 it asks for the longest there is, whatever the app says. */
    @Implementation
    override fun requestMtu(size: Int): Boolean {
        val reach = reach ?: return super.requestMtu(size)
        if (!on) return false
        val status = reach.agrees ?: return true
        val longest = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) 517 else size
        later(60) { if (status == BluetoothGatt.GATT_SUCCESS) agree(minOf(longest, reach.packet)) else if (on) told.onMtuChanged(phone, packet, status) }
        return true
    }

    @Implementation
    override fun discoverServices(): Boolean {
        val reach = reach ?: return super.discoverServices()
        if (!on) return false
        later(300) {
            found = reach.shows(++searches)
            if (on) told.onServicesDiscovered(phone, BluetoothGatt.GATT_SUCCESS)
        }
        return true
    }

    @Implementation
    override fun getServices(): List<BluetoothGattService> = if (reach == null) super.getServices() else found

    @Implementation
    override fun getService(uuid: UUID): BluetoothGattService? = if (reach == null) super.getService(uuid) else found.firstOrNull { it.uuid == uuid }

    @Implementation
    override fun setCharacteristicNotification(characteristic: BluetoothGattCharacteristic, enable: Boolean): Boolean {
        if (reach == null) return super.setCharacteristicNotification(characteristic, enable)
        if (characteristic.uuid == AirSenseInReach.SAID) passesOn = enable
        return on
    }

    /** What the machine says. */
    private fun pass(bytes: ByteArray) {
        check(bytes.size <= packet - 3) { "${bytes.size} bytes in a packet of $packet" }
        if (!on || !passesOn || !speaks) return
        val voice = found.first { it.uuid == AirSenseInReach.SERVICE }.getCharacteristic(AirSenseInReach.SAID)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            told.onCharacteristicChanged(phone, voice, bytes)
        } else {
            @Suppress("DEPRECATION")
            voice.value = bytes
            @Suppress("DEPRECATION")
            told.onCharacteristicChanged(phone, voice)
        }
    }

    /** Takes one thing, called [word], and answers it later with the status that [what] gives. Gives what `BluetoothGatt` gives at once. */
    private fun takes(word: String, what: () -> Int, answer: (Int) -> Unit): Int {
        val reach = reach!!
        if (!on) return BluetoothStatusCodes.ERROR_PROFILE_SERVICE_NOT_BOUND
        if (busy) return BUSY
        if (reach.busyFor > 0) {
            reach.busyFor--
            return BUSY
        }
        busy = true
        later(15) {
            if (!on || reach.swallows(word)) return@later
            val status = reach.refuses(word) ?: what()
            if (!on) return@later
            busy = false
            answer(status)
        }
        return BluetoothStatusCodes.SUCCESS
    }

    @Implementation(minSdk = Build.VERSION_CODES.TIRAMISU)
    override fun writeDescriptor(descriptor: BluetoothGattDescriptor, value: ByteArray): Int {
        if (reach == null) return super.writeDescriptor(descriptor, value)
        return takes("listen", {
            speaks = value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            BluetoothGatt.GATT_SUCCESS
        }) { told.onDescriptorWrite(phone, descriptor, it) }
    }

    @Suppress("DEPRECATION")
    @Implementation
    override fun writeDescriptor(descriptor: BluetoothGattDescriptor): Boolean =
        if (reach == null) super.writeDescriptor(descriptor) else writeDescriptor(descriptor, descriptor.value) == BluetoothStatusCodes.SUCCESS

    @Implementation(minSdk = Build.VERSION_CODES.TIRAMISU)
    override fun writeCharacteristic(characteristic: BluetoothGattCharacteristic, value: ByteArray, writeType: Int): Int {
        val reach = reach ?: return super.writeCharacteristic(characteristic, value, writeType)
        return takes("say", {
            // Android cuts what doesn't fit in one packet, and the machine refuses whatever comes cut that way. It answers to each piece, or takes none.
            if (value.size > packet - 3 || writeType != BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) {
                BluetoothGatt.GATT_WRITE_NOT_PERMITTED
            } else {
                reach.machine.hear(value)
                BluetoothGatt.GATT_SUCCESS
            }
        }) { told.onCharacteristicWrite(phone, characteristic, it) }
    }

    @Suppress("DEPRECATION")
    @Implementation
    override fun writeCharacteristic(characteristic: BluetoothGattCharacteristic): Boolean =
        if (reach == null) super.writeCharacteristic(characteristic) else writeCharacteristic(characteristic, characteristic.value, characteristic.writeType) == BluetoothStatusCodes.SUCCESS

    private companion object {
        /** What two devices use until they agree on more. */
        const val LEAST = 23

        /** `ERROR_GATT_WRITE_REQUEST_BUSY`, which Android 13 brought. */
        const val BUSY = 201

        /** A status that has no name in Android's documents. */
        const val BY_THE_DEVICE = 19
    }
}
