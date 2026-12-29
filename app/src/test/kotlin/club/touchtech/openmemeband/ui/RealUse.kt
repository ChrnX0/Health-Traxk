package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.bluetooth.BluetoothManager
import android.companion.CompanionDeviceManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Handler
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import club.touchtech.openmemeband.OpenMemeBandApp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandManager
import club.touchtech.openmemeband.data.LastSeenStore
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.OtherApp
import club.touchtech.openmemeband.data.ShadowBandSocket
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.FeatureHub
import club.touchtech.openmemeband.features.WeatherFeed
import club.touchtech.openmemeband.features.WeatherPlace
import club.touchtech.openmemeband.features.WeatherSnapshot
import club.touchtech.openmemeband.health.ActivitySyncer
import club.touchtech.openmemeband.health.WorkoutGps
import club.touchtech.openmemeband.service.BandService
import club.touchtech.openmemeband.update.AppUpdater
import club.touchtech.openmemeband.widget.BatteryWidget
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.SimpleTimeZone
import java.util.TimeZone
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowSystemClock

/** The app in use: the real screens, the real connection service, and a band that the phone has to find over Bluetooth. */
abstract class RealUse : RealApp() {
    protected val band by lazy { SimulatedBand(app) }
    private var service: ServiceController<BandService>? = null
    private var starts = 0
    private var widget = 0
    private val home = TimeZone.getDefault()

    /** Makes it [hour] o'clock and something, or that hour and [minute], where the phone is: the real clock can't be moved, the place can. */
    protected fun atHour(hour: Int, minute: Int? = null) {
        val now = Instant.now().atZone(ZoneOffset.UTC)
        val ahead = Math.floorMod((hour - now.hour) * 60 + (minute?.minus(now.minute) ?: 0) + 11 * 60, 24 * 60) - 11 * 60
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofTotalSeconds(ahead * 60)))
        app.features.onClockChanged()
    }

    /** A tile of Hoje or a row of Controle: its name and what it says are one text. */
    protected fun row(name: String) = texts().firstOrNull { it.startsWith("$name ") }.orEmpty()

    protected fun assertRow(name: String, says: String) {
        val there = await { says in row(name) }
        assertTrue("$name should say $says: ${row(name)}", there)
    }

    /** The clock on the wall goes on by [minutes], and with it the date. Nobody tells the app, as at any midnight. */
    protected fun later(minutes: Int) {
        TimeZone.setDefault(ahead(minutes * 60))
    }

    /** Midnight comes in a moment, in the middle of what the test does next. Nobody tells the app, as at any midnight. */
    protected fun almostMidnight() {
        // A place is whole seconds away: the rest is waited for.
        Thread.sleep(Math.floorMod(900 - System.currentTimeMillis(), 1_000L))
        TimeZone.setDefault(ahead(Duration.between(LocalTime.now(), LocalTime.MAX).seconds.toInt()))
    }

    /** A place where it is [seconds] later than here. Asked for one with seconds in its name, the TimeZone of Java 17 gives Greenwich. */
    private fun ahead(seconds: Int): TimeZone {
        val offset = ZoneOffset.ofTotalSeconds(TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000 + seconds)
        return SimpleTimeZone(offset.totalSeconds * 1000, "GMT" + offset.id.removePrefix("Z"))
    }

    /**
     * The phone lies untouched for [hours] and [minutes]. Its clocks go on, but whatever waits with delay() stands still. The real clock
     * can't be moved, so the marks the app made with it go back by as much.
     */
    protected fun asleep(hours: Long, minutes: Long = 0) {
        val away = Duration.ofHours(hours).plusMinutes(minutes)
        ShadowSystemClock.simulateDeepSleep(away)
        val syncer = app.features.health.syncer
        val back = away.toMillis()
        ActivitySyncer::class.java.getDeclaredField("lastAuto").apply { isAccessible = true }.let { it.setLong(syncer, it.getLong(syncer) - back) }
        @Suppress("UNCHECKED_CAST")
        val status = ActivitySyncer::class.java.getDeclaredField("_status").apply { isAccessible = true }.get(syncer) as MutableStateFlow<ActivitySyncer.Status>
        status.update { it.copy(lastSyncMillis = it.lastSyncMillis?.minus(back)) }
        @Suppress("UNCHECKED_CAST")
        val weather = WeatherFeed::class.java.getDeclaredField("_snapshots").apply { isAccessible = true }.get(app.features.weather) as MutableStateFlow<Map<WeatherPlace, WeatherSnapshot>>
        weather.update { all -> all.mapValues { (_, it) -> it.copy(fetchedAt = it.fetchedAt.minusMillis(back)) } }
    }

    /**
     * An alarm goes off with its [ring]. How often had the wrist been told to buzz when its receiver was done? Up to then, and no longer,
     * Android keeps the phone awake.
     */
    protected fun buzzesOnceDone(ring: Intent): Int {
        val buzzes = CompletableFuture<Int>()
        val done = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // The band hears one thing after the other, on a thread of its own: this comes after all that had left the phone by now.
                band.onItsThread { buzzes.complete(band.commands.count { it == "7/0" }) }
            }
        }
        app.sendOrderedBroadcast(ring, null, done, null, 0, null, null)
        assertTrue("its receiver never ended", await { buzzes.isDone })
        return buzzes.get()
    }

    /** Free once the other one, who has the database for itself, is told to go. */
    private var goes = CountDownLatch(0)
    private var other: Thread? = null

    /** Someone else has the database for so long that nothing can be read, as after an update that changes it. */
    protected fun busyDatabase() {
        val database = app.features.health.store.writableDatabase
        val has = CountDownLatch(1)
        goes = CountDownLatch(1)
        other = thread {
            database.beginTransaction()
            has.countDown()
            goes.await()
            database.endTransaction()
        }
        has.await()
    }

    protected fun freeDatabase() {
        goes.countDown()
        other?.join()
    }

    /** The GPS finds the phone, [metres] north of the first place, a moment after the last time. */
    protected fun fix(metres: Int = 0, accuracy: Float = 5f) {
        app.found(metres, accuracy)
        settle(1)
    }

    /** The band is registered with Android, as by "Reconectar automaticamente": only then does Android let the app open a page from the background. */
    protected fun registered() = shadowOf(app.getSystemService(CompanionDeviceManager::class.java)).addAssociation(SimulatedBand.ADDRESS)

    /** Opens the app of someone who paired the band long ago and keeps it connected. */
    protected fun use() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        band.turnOn()
        runBlocking { app.bandManager.settings.setKeepConnected(true) }
        widget = shadowOf(AppWidgetManager.getInstance(app)).createWidget(BatteryWidget::class.java, R.layout.home_widget)
        open()
        connected()
    }

    /** The app in use, once it has told the band all that it tells one that has just come. */
    protected fun useAtRest() {
        use()
        assertTrue("the band wasn't told the profile", await { "8/0" in band.commands })
        settle(1_500)
    }

    /** The band is carried away, [meanwhile] happens before the phone notices it and has [sent] sent to nobody, and the band comes back. */
    protected fun asItLeaves(sent: String, meanwhile: () -> Unit) {
        // Its lines can't be counted: old ones, some of the tests before, leave the log as new ones come.
        val leaving = "The band is carried away"
        LogBook.i(leaving)
        band.carryAway(noticedAfterMs = 4_000)
        meanwhile()
        fun since() = app.bandManager.log.value.takeLastWhile { !it.endsWith(leaving) }
        assertTrue("nothing was sent to the band that wasn't there", await { since().any { it.endsWith("Sent $sent") } })
        assertTrue("the phone was told of it before", app.bandManager.link.value is LinkState.Connected)
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
        band.turnOn()
        connected()
    }

    /**
     * Android closes the app to have its memory back, as it also does to install an update, and starts it again [away] seconds
     * later. Nobody is told: what was only in memory is gone, and the band finds the link cut. The files and the settings stay, but for
     * what is done to them [meanwhile], with nothing of the app running.
     */
    protected fun closedByAndroid(away: Long = 20, meanwhile: () -> Unit = {}) {
        leave()
        app.features.scope.cancel()
        assertTrue("part of the old app still runs", await { app.features.scope.coroutineContext.job.isCompleted })
        forgetWhatWaits(app.features)
        service?.destroy()
        service = null
        dropScreen()
        val locations = app.getSystemService(LocationManager::class.java)
        shadowOf(locations).requestLocationUpdateListeners.forEach(locations::removeUpdates)
        WorkoutGps.users.value = emptySet()
        // Nothing of it hears the phone any more. What the manifest names stays: Android starts the app for that.
        val named = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_RECEIVERS).receivers.orEmpty().map { it.name }
        shadowOf(app).registeredReceivers.map { it.broadcastReceiver }.distinct()
            .filter { it !is OtherApp && it.javaClass.name.startsWith("club.touchtech") && it.javaClass.name !in named }
            .forEach(app::unregisterReceiver)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(away))
        meanwhile()
        // The same Application object stands for the new process, with nothing in it.
        for (name in listOf("manager", "features", "lastSeen", "updater")) {
            val field = OpenMemeBandApp::class.java.getDeclaredField("$name\$delegate").apply { isAccessible = true }
            field.set(app, lazy { fresh(name) })
        }
        app.onCreate()
    }

    /** What the parts of [hub] had put off on the main thread, a minute or two from then: on a phone it ends with the app. */
    private fun forgetWhatWaits(hub: FeatureHub) {
        val parts = FeatureHub::class.java.declaredFields.mapNotNull { it.apply { isAccessible = true }.get(hub) }
        for (part in parts) {
            part.javaClass.declaredFields.filter { it.type == Handler::class.java }
                .forEach { (it.apply { isAccessible = true }.get(part) as Handler).removeCallbacksAndMessages(null) }
        }
    }

    private fun fresh(name: String): Any = when (name) {
        "manager" -> BandManager(app)
        "features" -> FeatureHub(app, app.manager)
        "lastSeen" -> LastSeenStore(app, app.manager.link, app.manager.connection.batteryReadAt) { app.manager.connection.readyAddress }
        else -> AppUpdater(app)
    }

    /** Android's part: starts the service when the app asks for it. */
    protected fun runServices() {
        while (true) {
            val asked = shadowOf(app).nextStartedService ?: return
            if (asked.component?.className != BandService::class.java.name) continue
            val running = service ?: Robolectric.buildService(BandService::class.java).create().also { service = it }
            running.withIntent(asked).startCommand(0, ++starts)
        }
    }

    protected fun connected() = assertTrue(
        "not connected: ${app.bandManager.link.value}, ${app.bandManager.log.value.takeLast(12)}, band ${band.failure?.stackTraceToString()}",
        await { runServices(); app.bandManager.link.value is LinkState.Connected },
    )

    /** When the app looks for the band again by itself, on the clock on the wall; null while it isn't waiting for that. */
    protected val nextTry get() = (app.bandManager.link.value as? LinkState.Waiting)?.retryAtMillis

    /** The time of the next try comes, and the band isn't back. */
    protected fun looksInVain() {
        assertTrue("${app.bandManager.link.value}", await { nextTry != null })
        val due = nextTry!!
        ShadowSystemClock.advanceBy(Duration.ofMillis((due - System.currentTimeMillis()).coerceAtLeast(0)))
        assertTrue("${app.bandManager.link.value}", await { nextTry.let { it != null && it != due } })
    }

    /** The app is closed and the band left behind for so long that the phone looks for it only every five minutes. */
    protected fun leaveBehind() {
        leave()
        band.carryAway()
        repeat(5) { looksInVain() }
        val wait = nextTry!! - System.currentTimeMillis()
        assertTrue("$wait ms", wait > 200_000)
    }

    /** Much sooner than the app would have looked again by itself. */
    protected fun connectedSoonAfter(event: () -> Unit) {
        val since = SystemClock.elapsedRealtime()
        event()
        connected()
        val took = SystemClock.elapsedRealtime() - since
        assertTrue("$took ms", took < 20_000)
    }

    /** Title and text of every notification in the shade, as they read once pulled open. */
    protected fun shade(): List<String> = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.map { n ->
        val said = if (n.extras.containsKey(Notification.EXTRA_BIG_TEXT)) Notification.EXTRA_BIG_TEXT else Notification.EXTRA_TEXT
        listOf(Notification.EXTRA_TITLE, said, Notification.EXTRA_SUB_TEXT).mapNotNull { n.extras.getCharSequence(it) }.joinToString(" | ").replace('\u00a0', ' ')
    }

    /** What the battery widget on the home screen says. */
    protected fun widget(): String = said(shadowOf(AppWidgetManager.getInstance(app)).getViewFor(widget)).joinToString(" | ")

    private fun said(view: View): List<String> = when (view) {
        is TextView -> listOf(view.text.toString().replace('\u00a0', ' '))
        is ViewGroup -> (0 until view.childCount).flatMap { said(view.getChildAt(it)) }
        else -> emptyList()
    }

    /** Ends the connection as the switch does: a band still talking would leave the next test's screen blank. */
    @After
    fun turnOff() {
        freeDatabase()
        runBlocking { app.bandManager.settings.setKeepConnected(false) }
        val ended = await { app.bandManager.link.value is LinkState.Idle || service == null }
        ShadowBandSocket.inReach = null
        service?.destroy()
        TimeZone.setDefault(home)
        band.failure?.let { throw AssertionError("the simulated band broke", it) }
        assertTrue("still ${app.bandManager.link.value}: a test that connects a band by hand also ends that connection", ended)
    }
}
