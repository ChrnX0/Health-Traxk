package club.touchtech.openmemeband.omron

import android.Manifest
import android.app.PendingIntent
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
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Looper
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBluetoothAdapter
import org.robolectric.shadows.ShadowBluetoothGatt
import org.robolectric.shadows.ShadowBluetoothLeScanner
import org.robolectric.util.ReflectionHelpers

/**
 * A [device] as the Bluetooth of an Android phone has it: whoever connects to its address gets a link that behaves as a phone's does. What the
 * phone does here was read in Android 15's and 17's own code (`BluetoothGatt`, in the images that the tests run on): it takes one thing at a
 * time and answers it later; when the device refuses something because the two aren't paired, Android pairs, does it again by itself, and only
 * then tells the app; and nobody is told of what was going on when the link ended. How it [mends] a pairing was seen on an emulator with Android
 * 17, and so was where its question opens ([askedInFront]).
 */
internal class OmronInReach(val device: PretendOmron, val scope: CoroutineScope) {
    /** The device as Android gives it to an app. */
    val android: BluetoothDevice = RuntimeEnvironment.getApplication().getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(device.mac)

    /** The phone's half of the bond, by Android's names. Android goes by the address, whichever object it is asked with. */
    var bond: Int
        get() = android.bondState
        set(state) = listOf(android, heardAs).forEach { shadowOf(it).setBondState(state) }

    /** The device has its half of the bond. */
    @Volatile var knowsThePhone = false

    /** What comes of each try to connect, the first being 1: a status of Android's, or null when nothing comes at all. */
    @Volatile var connects: (Int) -> Int? = { BluetoothGatt.GATT_SUCCESS }

    /** What the person says when Android asks whether to pair. Null: nothing, until Android gives up. */
    @Volatile var person: Boolean? = true

    /** How long the person takes to answer. */
    @Volatile var thinks = 4_000L

    /** The device takes what it is told while the pairing goes on beside it, in place of refusing it. */
    @Volatile var pairsBeside = false

    /** It hangs up when the pairing fails. */
    @Volatile var leavesUnpaired = false

    /**
     * Where Android's last question about pairing opened: in front of the app if the phone looked for devices of every kind in the minute before,
     * and otherwise among the notifications, for the person to find. Null while it asked nothing.
     */
    @Volatile var askedInFront: Boolean? = null

    /** How long after it is told to Android begins to look for devices of every kind. Null: it refuses to. */
    @Volatile var looksAfter: Long? = 120L

    /** How many times it did. */
    @Volatile var looked = 0
    private var minute: Job? = null

    /** Android looked for devices of every kind, and it is over. */
    fun phoneLooked() {
        looked++
        minute?.cancel()
        minute = scope.launch { delay(60_000) }
    }

    fun asks() {
        askedInFront = minute?.isActive == true
    }

    /** Android finds by itself that the device lost its half of the bond, as soon as they connect, and pairs again. Android 17 does. */
    @Volatile var mends = false

    /** What each search of its services finds, the first being 1. */
    @Volatile var shows: (Int) -> List<BluetoothGattService> = { services() }

    /** The status with which it refuses something, by the words that are kept in [PretendOmron.asked]. */
    @Volatile var refuses: (String) -> Int? = { null }

    /** What never gets an answer from Android, by the same words. */
    @Volatile var swallows: (String) -> Boolean = { false }

    /** How many times Android says that it is busy before it takes the next thing. */
    @Volatile var busyFor = 0

    /** It speaks by indications, which the phone has to acknowledge, and not by notifications. */
    @Volatile var indicates = false

    /** It takes what it is asked only without an answer to each. */
    @Volatile var takesUnanswered = false

    /** What Android gives to whoever searches: it knows from the call which of the two kinds of address the device has. */
    var heardAs: BluetoothDevice = android
        set(device) {
            shadowOf(device).setBondState(bond)
            field = device
        }

    /** Every link that was opened with it. */
    val links = CopyOnWriteArrayList<ShadowOmronGatt>()

    init {
        // Android keeps one object for each address, and the test may have had another device with this one.
        bond = BluetoothDevice.BOND_NONE
    }

    fun appear() = apply { near[device.mac] = this }

    /** It calls out as the projects say that the real ones do, to whoever is searching. */
    fun call(maker: Int = 0x020E, says: ByteArray = itsState(), name: String? = device.airName) = call(parts(maker, says, name))

    /** [parts] are the ones of an advertisement: the type of each, and what it says. */
    fun call(parts: List<ByteArray>) {
        val result = result(parts)
        searches().forEach { it.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, result) }
        listener?.hears(result)
    }

    /** What Android tells of its call to whoever searches. */
    fun result(parts: List<ByteArray> = parts(0x020E, itsState(), device.airName)): ScanResult {
        val bytes = parts.fold(byteArrayOf()) { all, part -> all + part.size.toByte() + part }
        val record = ReflectionHelpers.callStaticMethod<ScanRecord>(ScanRecord::class.java, "parseFromBytes", ReflectionHelpers.ClassParameter.from(ByteArray::class.java, bytes))
        return ScanResult(heardAs, 0b11011, BluetoothDevice.PHY_LE_1M, 0, ScanResult.SID_NOT_PRESENT, ScanResult.TX_POWER_NOT_PRESENT, -60, ScanResult.PERIODIC_INTERVAL_NOT_PRESENT, record, 0)
    }

    private fun itsState() = byteArrayOf(1, (1 or (if (device.clockSet) 0 else 4) or (if (device.waitsForApp) 8 else 0)).toByte())

    private fun parts(maker: Int, says: ByteArray, name: String?): List<ByteArray> =
        listOfNotNull(byteArrayOf(1, 6), byteArrayOf(0xFF.toByte(), maker.toByte(), (maker shr 8).toByte()) + says, name?.let { byteArrayOf(9) + it.encodeToByteArray() })

    /** Somebody pressed its button: it calls until a phone comes, as the real ones do. */
    fun callOut() = apply {
        scope.launch {
            while (links.none { it.linked }) {
                call()
                delay(250)
            }
        }
    }

    fun services(): List<BluetoothGattService> = buildList {
        this += service(
            OMRON,
            listOf(characteristic(TX, if (takesUnanswered) BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE else BluetoothGattCharacteristic.PROPERTY_WRITE)) +
                characteristic(LOCK, speaking or BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) + MEMORY.map { characteristic(it, speaking) },
        )
        device.name?.let { this += service(DEVICE_INFORMATION, listOf(characteristic(MODEL_NUMBER, BluetoothGattCharacteristic.PROPERTY_READ))) }
        device.battery?.let { this += service(BATTERY_SERVICE, listOf(characteristic(BATTERY_LEVEL, BluetoothGattCharacteristic.PROPERTY_READ))) }
    }

    private val speaking get() = if (indicates) BluetoothGattCharacteristic.PROPERTY_INDICATE else BluetoothGattCharacteristic.PROPERTY_NOTIFY

    private fun service(uuid: UUID, characteristics: List<BluetoothGattCharacteristic>) =
        BluetoothGattService(uuid, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply { characteristics.forEach { check(addCharacteristic(it)) } }

    private fun characteristic(uuid: UUID, properties: Int) = BluetoothGattCharacteristic(uuid, properties, BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE).apply {
        if (properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) {
            check(addDescriptor(BluetoothGattDescriptor(SWITCH, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE)))
        }
    }

    /** Android tells every app that the device lost its half of the bond. */
    fun tellThatTheKeyIsMissing(of: BluetoothDevice = android) {
        RuntimeEnvironment.getApplication().sendBroadcast(Intent(BluetoothDevice.ACTION_KEY_MISSING).putExtra(BluetoothDevice.EXTRA_DEVICE, of))
        shadowOf(Looper.getMainLooper()).idle()
    }

    companion object {
        val near = ConcurrentHashMap<String, OmronInReach>()

        // Written again on purpose. With the app's own ones a wrong digit there would pass.
        val OMRON: UUID = UUID.fromString("ecbe3980-c9a2-11e1-b1bd-0002a5d5c51b")
        val LOCK: UUID = UUID.fromString("b305b680-aee7-11e1-a730-0002a5d5c51b")
        val TX: UUID = UUID.fromString("db5b55e0-aee7-11e1-965e-0002a5d5c51b")
        val MEMORY: List<UUID> = listOf(
            "49123040-aee8-11e1-a74d-0002a5d5c51b", "4d0bf320-aee8-11e1-a0d9-0002a5d5c51b",
            "5128ce60-aee8-11e1-b84b-0002a5d5c51b", "560f1420-aee8-11e1-8184-0002a5d5c51b",
        ).map(UUID::fromString)
        val DEVICE_INFORMATION: UUID = standard(0x180A)
        val MODEL_NUMBER: UUID = standard(0x2A24)
        val BATTERY_SERVICE: UUID = standard(0x180F)
        val BATTERY_LEVEL: UUID = standard(0x2A19)
        val SWITCH: UUID = standard(0x2902)

        val adapter: BluetoothAdapter get() = RuntimeEnvironment.getApplication().getSystemService(BluetoothManager::class.java).adapter

        /** Who searches with this phone. */
        fun searches(): Set<ScanCallback> = adapter.bluetoothLeScanner?.let { shadowOf(it).scanCallbacks }.orEmpty()

        /** What listens on this phone also while the app is closed. Null with Bluetooth off, when nothing does. */
        val listener: ShadowPhoneListening? get() = adapter.bluetoothLeScanner?.let { Shadow.extract<ShadowPhoneListening>(it) }

        /** The person turns Bluetooth off or on. With it off Android forgets what it was to listen for, and says so to nobody. */
        fun radio(on: Boolean) {
            listener?.searches?.clear()
            shadowOf(adapter).setEnabled(on)
            tellRadio(on)
            shadowOf(Looper.getMainLooper()).idle()
        }

        /** What Android tells every app of it, each step by itself. */
        fun tellRadio(on: Boolean) {
            for (state in if (on) listOf(BluetoothAdapter.STATE_TURNING_ON, BluetoothAdapter.STATE_ON) else listOf(BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF)) {
                RuntimeEnvironment.getApplication().sendBroadcast(Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, state))
            }
        }

        private fun standard(number: Int): UUID = UUID.fromString("%08x-0000-1000-8000-00805f9b34fb".format(number))
    }
}

/**
 * Android's own search for devices of every kind. It begins and ends a moment after it is told to, and who tells it to stop before it began
 * isn't heard: then it goes on for 12 seconds. With no [OmronInReach] it is Robolectric's own.
 */
@Implements(BluetoothAdapter::class)
internal class ShadowPhoneSearch : ShadowBluetoothAdapter() {
    @Volatile private var on = false
    private var search: Job? = null
    private val reach get() = OmronInReach.near.values.firstOrNull()

    @Implementation
    override fun startDiscovery(): Boolean {
        val reach = reach ?: return super.startDiscovery()
        needsLeave()
        val after = reach.looksAfter ?: return false
        search = reach.scope.launch {
            delay(after)
            on = true
            delay(12_000)
            over()
        }
        return true
    }

    @Implementation
    override fun cancelDiscovery(): Boolean {
        val reach = reach ?: return super.cancelDiscovery()
        needsLeave()
        if (!on) return true
        search?.cancel()
        search = reach.scope.launch {
            delay(120)
            over()
        }
        return true
    }

    private fun over() {
        on = false
        OmronInReach.near.values.forEach { it.phoneLooked() }
    }

    private fun needsLeave() {
        val allowed = RuntimeEnvironment.getApplication().checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !allowed) throw SecurityException("Need android.permission.BLUETOOTH_SCAN permission")
    }

    @Implementation
    override fun isDiscovering(): Boolean = if (reach == null) super.isDiscovering() else on
}

/**
 * Android's search that goes on with the app closed and tells an intent. What it does was read in Android's own code (`ScanController`, October
 * 2026): it sends the intent for every call that fits, and not only for the first; whoever begins a search with an intent that has one going on is
 * told that all went well, and the old search goes on as it was; and one whose intent nobody takes any more ends by itself. Two intents are the same to
 * it only if they are one, while Robolectric's also are when the same stands in them.
 */
@Implements(BluetoothLeScanner::class)
internal class ShadowPhoneListening : ShadowBluetoothLeScanner() {
    class Search(val filters: List<ScanFilter>, val settings: ScanSettings, val tell: PendingIntent)

    val searches = CopyOnWriteArrayList<Search>()

    /** What Android answers to whoever wants it to begin: 0 is yes, and the rest are its numbers for what is wrong. It may also throw. */
    @Volatile var answers: () -> Int = { 0 }

    /** A search has a number only a moment after it began, and Android doesn't find it before that. Then it goes on. */
    @Volatile var stops = true

    @Implementation(minSdk = 26)
    public override fun startScan(filters: List<ScanFilter>?, settings: ScanSettings?, tell: PendingIntent?): Int {
        val answer = answers()
        if (answer == 0 && searches.none { it.tell === tell }) searches += Search(filters.orEmpty(), settings!!, tell!!)
        return answer
    }

    @Implementation(minSdk = 26)
    public override fun stopScan(tell: PendingIntent?) {
        answers()
        if (stops) searches.removeIf { it.tell === tell }
    }

    fun hears(result: ScanResult) {
        val called = Intent().putParcelableArrayListExtra(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT, arrayListOf(result)).putExtra(BluetoothLeScanner.EXTRA_CALLBACK_TYPE, ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
        searches.filter { search -> search.filters.isEmpty() || search.filters.any { it.matches(result) } }.forEach { send(it, called) }
    }

    /** Android ends every search by itself. */
    fun fails(code: Int) = searches.toList().forEach {
        searches -= it
        send(it, Intent().putExtra(BluetoothLeScanner.EXTRA_ERROR_CODE, code))
    }

    private fun send(search: Search, what: Intent) {
        try {
            search.tell.send(RuntimeEnvironment.getApplication(), 0, what)
        } catch (_: PendingIntent.CanceledException) {
            searches -= search
        }
    }
}

/**
 * The phone's end of a link with a device that is [OmronInReach]. With none there it is Robolectric's own. Every test has it (robolectric.properties),
 * so they all run in the same sandbox. A class has one shadow only, so the pretend devices of another maker take this one's place and leave to it
 * what isn't theirs.
 */
@Implements(BluetoothGatt::class)
internal open class ShadowOmronGatt : ShadowBluetoothGatt() {
    @RealObject private lateinit var real: BluetoothGatt
    private lateinit var callback: BluetoothGattCallback
    private var reach: OmronInReach? = null

    /** Android has the app on its list of those that use this link. It leaves the list when it closes the link, and when the link ends. */
    private var listed = false

    /** The one that the app asked for. */
    val of: BluetoothDevice get() = real.device

    var linked = false
        private set

    /** The app closed it, as it has to: Android keeps few of them. */
    var closed = false
        private set

    /** Only what is asked in good order is taken. */
    private var busy = false
    private var encrypted = false

    /** Android says that the two are paired, and they still hand each other the keys for the next time. */
    private var handing = false
    private var searches = 0
    private var found = emptyList<BluetoothGattService>()

    /** Whom the phone passes on to the app. The device has its own switch for whether it speaks at all. */
    private val passedOn = mutableSetOf<UUID>()

    override fun setGattCallback(callback: BluetoothGattCallback) {
        super.setGattCallback(callback)
        this.callback = callback
        val reach = OmronInReach.near[real.device.address] ?: return
        check(reach.links.none { it.linked }) { "two links with one device" }
        // Android's documents say not to: the phone has one radio, and that search takes nearly all of it.
        check(!OmronInReach.adapter.isDiscovering) { "a link while Android still looks for devices" }
        this.reach = reach
        reach.links += this
        listed = true
        val status = reach.connects(reach.links.size) ?: return
        later(400) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                linked = true
                reach.device.speak = ::pass
                reach.device.hangUp = { ended(BY_THE_DEVICE) }
                reach.device.hangUpLater = { later(3_000) { ended(BY_THE_DEVICE) } }
                reach.device.connected()
                callback.onConnectionStateChange(real, status, BluetoothProfile.STATE_CONNECTED)
                if (reach.mends && reach.bond == BluetoothDevice.BOND_BONDED && !reach.knowsThePhone) later(250) { mend(reach) }
            } else {
                listed = false
                callback.onConnectionStateChange(real, status, BluetoothProfile.STATE_DISCONNECTED)
            }
        }
    }

    private fun later(millis: Long, what: suspend () -> Unit) {
        reach!!.scope.launch {
            delay(millis)
            if (!closed) what()
        }
    }

    /** The link ends, and not because the app wanted it. */
    open fun ended(status: Int) {
        if (!linked) return
        linked = false
        listed = false
        busy = false
        callback.onConnectionStateChange(real, status, BluetoothProfile.STATE_DISCONNECTED)
    }

    @Implementation
    override fun disconnect() {
        if (reach == null) return super.disconnect()
        if (linked) hungUp()
    }

    @Implementation
    override fun close() {
        super.close()
        closed = true
        listed = false
        if (linked) hungUp()
    }

    /** By the phone. */
    private fun hungUp() {
        linked = false
        reach!!.device.left()
    }

    // --- what the app asks for ---

    @Implementation
    override fun discoverServices(): Boolean {
        val reach = reach ?: return super.discoverServices()
        if (!listed) return false
        later(300) {
            found = reach.shows(++searches)
            if (linked) callback.onServicesDiscovered(real, BluetoothGatt.GATT_SUCCESS)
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
        if (!listed) return false
        if (enable) passedOn += characteristic.uuid else passedOn -= characteristic.uuid
        return true
    }

    /** What the device says. */
    private fun pass(ear: OmronEar, bytes: ByteArray) {
        val uuid = if (ear == OmronEar.LOCK) OmronInReach.LOCK else OmronInReach.MEMORY[ear.ordinal]
        if (!linked || uuid !in passedOn) return
        val characteristic = found.first { it.uuid == OmronInReach.OMRON }.getCharacteristic(uuid)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            callback.onCharacteristicChanged(real, characteristic, bytes)
        } else {
            @Suppress("DEPRECATION")
            characteristic.value = bytes
            @Suppress("DEPRECATION")
            callback.onCharacteristicChanged(real, characteristic)
        }
    }

    /**
     * Takes one thing, called [word], and answers it later. [what] is what the device does with it. Gives what `BluetoothGatt` gives at once: a
     * number of `BluetoothStatusCodes`.
     */
    private fun takes(word: String, secure: Boolean, what: () -> Int, answer: (Int) -> Unit): Int {
        val reach = reach!!
        if (!listed) return BluetoothStatusCodes.ERROR_PROFILE_SERVICE_NOT_BOUND
        if (busy) return BUSY
        if (reach.busyFor > 0) {
            reach.busyFor--
            return BUSY
        }
        check(reach.bond != BluetoothDevice.BOND_BONDING) { "$word, in the middle of the pairing" }
        check(!handing) { "$word, before the pairing was all done" }
        busy = true
        later(15) {
            val refusal = reach.refuses(word) ?: if (secure) encrypt(reach) else BluetoothGatt.GATT_SUCCESS
            if (!linked || reach.swallows(word)) return@later
            val status = if (refusal == BluetoothGatt.GATT_SUCCESS) what() else refusal
            if (!linked) return@later
            busy = false
            answer(status)
        }
        return BluetoothStatusCodes.SUCCESS
    }

    /** Gives the status that the app hears when the link can't be made secure. */
    private suspend fun encrypt(reach: OmronInReach): Int = when {
        encrypted -> BluetoothGatt.GATT_SUCCESS
        reach.bond == BluetoothDevice.BOND_BONDED && reach.knowsThePhone -> {
            delay(200)
            encrypted = true
            BluetoothGatt.GATT_SUCCESS
        }
        reach.bond == BluetoothDevice.BOND_BONDED -> keyMissing(reach)
        reach.pairsBeside -> {
            later(5) {
                pair(reach)
                handing = true
                delay(300)
                handing = false
            }
            BluetoothGatt.GATT_SUCCESS
        }
        else -> pair(reach)
    }

    private suspend fun pair(reach: OmronInReach): Int {
        reach.bond = BluetoothDevice.BOND_BONDING
        reach.asks()
        delay(if (reach.person == null) 30_000 else reach.thinks)
        if (linked && reach.person == true) {
            reach.bond = BluetoothDevice.BOND_BONDED
            reach.knowsThePhone = true
            encrypted = true
            return BluetoothGatt.GATT_SUCCESS
        }
        reach.bond = BluetoothDevice.BOND_NONE
        if (reach.leavesUnpaired) ended(BY_THE_DEVICE)
        return BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION
    }

    /** Once the person agrees, Android takes its old half apart, and for a moment there is none. Without a yes it keeps it, ends the link and tells the apps. */
    private suspend fun mend(reach: OmronInReach) {
        reach.bond = BluetoothDevice.BOND_BONDING
        reach.asks()
        delay(if (reach.person == null) 30_000 else reach.thinks)
        if (!linked) return
        if (reach.person != true) {
            reach.bond = BluetoothDevice.BOND_BONDED
            ended(BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION)
            later(500) { reach.tellThatTheKeyIsMissing() }
            return
        }
        reach.bond = BluetoothDevice.BOND_NONE
        delay(700)
        reach.bond = BluetoothDevice.BOND_BONDING
        delay(300)
        reach.bond = BluetoothDevice.BOND_BONDED
        reach.knowsThePhone = true
        encrypted = true
    }

    /** Android 16 and later end the link, keep their half and tell the apps. The ones before keep the link and forget their half. */
    private fun keyMissing(reach: OmronInReach): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            ended(BY_THE_PHONE)
            later(100) { reach.tellThatTheKeyIsMissing() }
        } else {
            reach.bond = BluetoothDevice.BOND_NONE
        }
        return NO_ENCRYPTION
    }

    @Implementation(minSdk = Build.VERSION_CODES.TIRAMISU)
    override fun writeDescriptor(descriptor: BluetoothGattDescriptor, value: ByteArray): Int {
        val reach = reach ?: return super.writeDescriptor(descriptor, value)
        val uuid = descriptor.characteristic.uuid
        val ear = if (uuid == OmronInReach.LOCK) OmronEar.LOCK else OmronEar.entries[OmronInReach.MEMORY.indexOf(uuid)]
        val on = !value.contentEquals(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE)
        val turnsOn = if (reach.indicates) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return takes((if (on) "listen " else "leave ") + ear.name.lowercase(), secure = true, {
            if (on && !value.contentEquals(turnsOn)) {
                WRONG_SWITCH
            } else {
                reach.device.listen(ear, on)
                BluetoothGatt.GATT_SUCCESS
            }
        }) { callback.onDescriptorWrite(real, descriptor, it) }
    }

    @Suppress("DEPRECATION")
    @Implementation
    override fun writeDescriptor(descriptor: BluetoothGattDescriptor): Boolean =
        if (reach == null) super.writeDescriptor(descriptor) else writeDescriptor(descriptor, descriptor.value) == BluetoothStatusCodes.SUCCESS

    @Implementation(minSdk = Build.VERSION_CODES.TIRAMISU)
    override fun writeCharacteristic(characteristic: BluetoothGattCharacteristic, value: ByteArray, writeType: Int): Int {
        val reach = reach ?: return super.writeCharacteristic(characteristic, value, writeType)
        val confirmed = writeType == BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val taken = if (confirmed) BluetoothGattCharacteristic.PROPERTY_WRITE else BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        val word = if (characteristic.uuid == OmronInReach.LOCK) "knock" else "ask"
        return takes(word, secure = true, {
            when {
                characteristic.properties and taken == 0 -> return@takes BluetoothGatt.GATT_WRITE_NOT_PERMITTED
                characteristic.uuid == OmronInReach.LOCK -> reach.device.knock(value, confirmed)
                else -> reach.device.ask(value)
            }
            BluetoothGatt.GATT_SUCCESS
        }) { callback.onCharacteristicWrite(real, characteristic, it) }
    }

    @Suppress("DEPRECATION")
    @Implementation
    override fun writeCharacteristic(characteristic: BluetoothGattCharacteristic): Boolean =
        if (reach == null) super.writeCharacteristic(characteristic) else writeCharacteristic(characteristic, characteristic.value, characteristic.writeType) == BluetoothStatusCodes.SUCCESS

    @Implementation
    override fun readCharacteristic(characteristic: BluetoothGattCharacteristic): Boolean {
        val reach = reach ?: return super.readCharacteristic(characteristic)
        val word = if (characteristic.uuid == OmronInReach.MODEL_NUMBER) "model" else "battery"
        // A refusal may come with a byte too, which isn't the device's.
        var bytes = byteArrayOf(0)
        return takes(word, secure = false, {
            if (reach.device.mishap(word) == Mishap.GONE) ended(BY_THE_DEVICE)
            reach.device.asked += word
            bytes = if (word == "model") reach.device.name!!.encodeToByteArray() else byteArrayOf(reach.device.battery!!.toByte())
            BluetoothGatt.GATT_SUCCESS
        }) { status ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                callback.onCharacteristicRead(real, characteristic, bytes, status)
            } else {
                @Suppress("DEPRECATION")
                characteristic.value = bytes
                @Suppress("DEPRECATION")
                callback.onCharacteristicRead(real, characteristic, status)
            }
        } == BluetoothStatusCodes.SUCCESS
    }

    private companion object {
        /** `ERROR_GATT_WRITE_REQUEST_BUSY`, which Android 13 brought. */
        const val BUSY = 201

        /** Statuses that have no name in Android's documents. */
        const val BY_THE_DEVICE = 19
        const val BY_THE_PHONE = 22
        const val NO_ENCRYPTION = 137
        const val WRONG_SWITCH = 0xFD
    }
}
