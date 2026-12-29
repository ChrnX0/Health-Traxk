package club.touchtech.openmemeband.ui

import android.Manifest
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.pm.PackageInfo
import club.touchtech.openmemeband.OpenMemeBandApp
import club.touchtech.openmemeband.airsense.AirSenseInReach
import club.touchtech.openmemeband.airsense.AirSenseMemory
import club.touchtech.openmemeband.airsense.AirSenseNear
import club.touchtech.openmemeband.airsense.AirSenseOwner
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.airsense.AirSenseTrouble
import club.touchtech.openmemeband.airsense.PretendAirSense
import club.touchtech.openmemeband.airsense.sleep
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.features
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

/**
 * An AirSense 11 beside the bed of whoever uses the real app. It exists only here, and the app reaches it by the phone's own Bluetooth, from the
 * search to the last byte. All that it measured is made up. Whoever brings one takes it away when the test ends.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class Bedside(private val app: OpenMemeBandApp) {
    /** What the machine and Android do by themselves, one thing after the other. */
    private val air = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    val machine = PretendAirSense(air).apply { clock = Instant::now }
    val reach = AirSenseInReach(machine, air)
    val reader: AirSenseReader get() = app.features.health.airSense

    init {
        SoftwareKeyStore.install()
        SoftwareKeyStore.broken = false
        shadowOf(AirSenseInReach.adapter).setEnabled(true)
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        reach.appear().callOut()
    }

    /** The evening of the night that ended [ago] days ago. */
    fun evening(ago: Int): LocalDate = LocalDate.now().minusDays(ago + 1L)

    /** The mask was on in each of [times] of the night that ended [ago] days ago: from when, and for how many minutes. */
    fun slept(ago: Int, vararg times: Pair<String, Int> = arrayOf("23:00" to 450)) =
        machine.sleep(evening(ago), *times.map { (from, minutes) -> LocalTime.parse(from) to minutes }.toTypedArray(), zone = ZoneId.systemDefault())

    /** Somebody pairs it with this phone, with no page open for it. */
    fun pairing(): Deferred<AirSenseTrouble?> = air.async {
        reader.pair(object : AirSenseOwner {
            override suspend fun which(near: StateFlow<List<AirSenseNear>>) = near.value.first()

            override suspend fun code(): String? {
                delay(5_000)
                return machine.shows
            }

            override suspend fun ready(trouble: AirSenseTrouble) = Unit
        }) {}
    }

    /** So many [minutes] go by without a visit. The real clock can't be moved, so what the app remembers of the last one, and shows, goes back by as much. */
    fun goBy(minutes: Int) {
        fun kept(name: String) = AirSenseReader::class.java.getDeclaredField(name).apply { isAccessible = true }
        synchronized(reader) {
            val memory = kept("memory").get(reader) as AirSenseMemory
            val earlier = memory.copy(triedAt = memory.triedAt?.minus(minutes * 60), readAt = memory.readAt?.minus(minutes * 60)).also { it.keep(app) }
            kept("memory").set(reader, earlier)
            kept("offSince").let { off -> off.set(reader, (off.get(reader) as Long?)?.minus(minutes * 60)) }
            @Suppress("UNCHECKED_CAST")
            (kept("_state").get(reader) as MutableStateFlow<AirSenseReader.State>).update { it.copy(readAt = it.readAt?.minus(minutes * 60)) }
        }
    }

    /** So many [minutes] later, also for whatever waits. */
    fun later(minutes: Int) {
        ShadowSystemClock.advanceBy(Duration.ofMinutes(minutes.toLong()))
        goBy(minutes)
    }

    /** Whoever slept until now is up, as far as the app hears. */
    fun getUp() = app.features.health.run {
        onAsleep(true)
        onAsleep(false)
    }

    /** The myAir app is on this phone. */
    fun withMyAir() = shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = "com.resmed.myair" })

    /** It is, and has the machine, which calls nobody meanwhile. */
    fun heldByMyAir() {
        reach.away = true
        withMyAir()
        val held = AirSenseInReach.adapter.getRemoteDevice(machine.mac).also { shadowOf(it).setName(machine.airName) }
        shadowOf(app.getSystemService(BluetoothManager::class.java)).addDevice(BluetoothProfile.GATT, BluetoothProfile.STATE_CONNECTED, held)
    }

    fun takeAway() {
        SoftwareKeyStore.broken = false
        runBlocking { reader.forget() }
        air.cancel()
        AirSenseInReach.near.clear()
    }
}
