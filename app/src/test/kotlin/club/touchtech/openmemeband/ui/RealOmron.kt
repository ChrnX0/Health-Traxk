package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.bodyReadings
import club.touchtech.openmemeband.health.pressureReadings
import club.touchtech.openmemeband.omron.OmronEntry
import club.touchtech.openmemeband.omron.OmronInReach
import club.touchtech.openmemeband.omron.OmronReader
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.omron.OmronWake
import club.touchtech.openmemeband.omron.OmronWatch
import club.touchtech.openmemeband.omron.PretendOmron
import club.touchtech.openmemeband.omron.ShadowPhoneListening
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/**
 * The real app in a house that has a scale and a blood pressure monitor of Omron's. Both exist only here, and the app reaches them by the phone's
 * own Bluetooth, from the search to the last byte. All that they measured is made up. It is nine in the morning, so that what was measured at
 * seven is over.
 */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class RealOmron : InTheMorning() {
    /** What the devices and Android do by themselves, one thing after the other. */
    private val air = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    internal val scale = PretendOmron(OmronModel.SCALE)
    internal val monitor = PretendOmron(OmronModel.PRESSURE)
    internal val adapter: BluetoothAdapter get() = app.getSystemService(BluetoothManager::class.java).adapter

    @Before
    fun bringThem() {
        SoftwareKeyStore.install()
        SoftwareKeyStore.broken = false
        shadowOf(adapter).setEnabled(true)
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        listOf(scale, monitor).forEach { OmronInReach(it, air).appear() }
    }

    @After
    fun takeThemAway() {
        SoftwareKeyStore.broken = false
        listOf(scale, monitor).forEach { reader(it).drop() }
        air.cancel()
        OmronInReach.near.clear()
    }

    internal fun reader(of: PretendOmron): OmronReader = app.features.health.omron.getValue(of.model)

    internal fun inReach(device: PretendOmron): OmronInReach = OmronInReach.near.getValue(device.mac)

    protected fun today(time: String): LocalDateTime = LocalDate.now().atTime(LocalTime.parse(time))

    /** The page of [of], [height] dp of it. */
    internal fun page(of: PretendOmron, height: Int = 9_000) {
        open(height = height)
        go(Route.Omron(of.model))
    }

    /** What the app has from the scale, the newest first. */
    protected fun kilos(): List<Double> = store.bodyReadings(0, Long.MAX_VALUE).map { it.reading.kg }

    /** The higher figure of each measurement that the app has from the monitor, the newest first. */
    protected fun pressures(): List<Int> = store.pressureReadings(0, Long.MAX_VALUE).map { it.reading.systolic }

    /** The person took back what the app needs for Bluetooth, or never gave it. */
    protected fun notAllowed() {
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        forgetWhatWasOpened()
    }

    /** Whether Android shows the notifications of the app. */
    protected fun notices(on: Boolean) {
        shadowOf(app).run { if (on) grantPermissions(Manifest.permission.POST_NOTIFICATIONS) else denyPermissions(Manifest.permission.POST_NOTIFICATIONS) }
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(on)
    }

    /** What Android was asked to allow. */
    protected fun asked(): List<String>? = shadowOf(activity).lastRequestedPermission?.requestedPermissions?.toList()

    /** Somebody holds its button until its "P" blinks. */
    internal fun hold(device: PretendOmron) {
        device.waitsForApp = true
        inReach(device).callOut()
    }

    /** Somebody presses its button once, for it to send what it has. */
    internal fun press(device: PretendOmron) {
        device.waitsForApp = false
        inReach(device).callOut()
    }

    /** Waits for something that the app does with no page to do it on. */
    internal fun <T> ended(what: suspend () -> T): T {
        val done = air.async { what() }
        assertTrue("it never ended", await { done.isCompleted })
        return done.getCompleted()
    }

    /** It was paired here before, and [person] is the one of this phone, counted from zero. Null: nobody has said yet whose the measurements are. */
    internal fun paired(device: PretendOmron, person: Int? = 0) {
        hold(device)
        val who = ended { reader(device).pair {} } as OmronEntry.Who
        device.waitsForApp = false
        if (person != null) assertNull(ended { reader(device).choose(who, person) })
    }

    /** The app reads it, with nobody on its page. Returns what stood in the way. */
    internal fun read(device: PretendOmron): OmronTrouble? {
        press(device)
        reader(device).readNow()
        assertTrue("still reading", await { reader(device).state.value.step == null })
        return reader(device).state.value.trouble
    }

    /** What Android listens for with the app closed. */
    internal fun searches(): List<ShadowPhoneListening.Search> = OmronInReach.listener?.searches.orEmpty()

    internal fun assertListens(vararg devices: PretendOmron) = assertComes(devices.map { it.mac }.toSet()) { searches().map { it.filters.single().deviceAddress }.toSet() }

    internal fun watch(device: PretendOmron): OmronWatch.State = app.features.health.omronWatch.getValue(device.model).state.value

    /** The one that makes the phone look after [device] again. */
    internal fun alarm(device: PretendOmron): ShadowAlarmManager.ScheduledAlarm? = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.singleOrNull {
        val news = shadowOf(it.operation).savedIntent
        news.component?.className == OmronWake::class.java.name && OmronWake.model(news) == device.model
    }

    /** The phone lies there asleep until that alarm. */
    internal fun rings(device: PretendOmron) = ring { alarm(device) }

    /** [devices] are paired and from now on read by themselves, and the phone is put away. */
    internal fun alone(vararg devices: PretendOmron) {
        devices.forEach {
            paired(it)
            reader(it).readAlone(true)
        }
        assertListens(*devices)
    }

    /** What came of [now] in the end is what a failure tells of. */
    protected fun <T> assertComes(expected: T, now: () -> T) {
        await { now() == expected }
        assertEquals(expected, now())
    }

    protected fun assertOnSheet(text: String) {
        val there = await { inFront().any { text in words(it) } }
        assertTrue("'$text' is not on the sheet: ${inFront().map(::words).filter { it.isNotEmpty() }.distinct()}", there)
    }

    /** The app searches no longer, and long before the minute that a search lasts if nobody ends it. */
    protected fun assertNoSearch(why: String) {
        val from = DelayClock.now()
        assertTrue(why, await { OmronInReach.searches().isEmpty() } && DelayClock.now() - from < Duration.ofSeconds(20).toNanos())
    }

    /** No sheet is over the page any more. */
    protected fun assertClosed() = assertGone("Alça do painel")

    protected fun pages(): List<Route> = ViewModelProvider(activity)[Navigator::class.java].stack.toList()
}
