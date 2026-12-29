package club.touchtech.openmemeband.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.BaseBundle
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.Parcelable
import android.os.SystemClock
import android.provider.Settings
import android.util.SparseArray
import android.view.Choreographer
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.graphics.luminance
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.work.Clock
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.impl.Processor
import androidx.work.impl.StartStopToken
import androidx.work.impl.WorkManagerImpl
import androidx.work.impl.model.WorkGenerationalId
import club.touchtech.openmemeband.MainActivity
import club.touchtech.openmemeband.OpenMemeBandApp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.WholeApp
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandSettingsRepository
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.endProcess
import club.touchtech.openmemeband.features.FeatureSettings
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.ThemeMode
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.MomentLog
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.health.WorkoutGps
import club.touchtech.openmemeband.health.operations
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import java.io.File
import java.net.ProxySelector
import java.text.DateFormatSymbols
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.SimpleTimeZone
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.ContinuationInterceptor
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/**
 * Puts over [window] what a phone does, in dp: its [bars], its [camera], and its [keyboard], which comes from the bottom. Robolectric has
 * neither camera nor keyboard, and never puts the buttons at a side.
 */
internal fun cover(window: View, bars: Insets, camera: Insets = Insets.NONE, keyboard: Int = 0) {
    val dp = window.resources.displayMetrics.density.toInt()
    fun px(left: Int, top: Int, right: Int, bottom: Int) = Insets.of(left * dp, top * dp, right * dp, bottom * dp)
    ViewCompat.setOnApplyWindowInsetsListener(window) { view, own ->
        val covered = WindowInsetsCompat.Builder(own)
            .setInsets(Type.statusBars(), px(0, bars.top, 0, 0))
            .setInsets(Type.navigationBars(), px(bars.left, 0, bars.right, bars.bottom))
            .setInsets(Type.displayCutout(), px(camera.left, camera.top, camera.right, camera.bottom))
            .setInsets(Type.ime(), px(0, 0, 0, keyboard))
            .setVisible(Type.ime(), keyboard > 0)
            .build()
        ViewCompat.onApplyWindowInsets(view, covered)
        covered
    }
    ViewCompat.requestApplyInsets(window)
}

/** The whole app, opened as a person would, so a test can tap through it and read what it says. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], application = WholeApp::class)
abstract class RealApp {
    private lateinit var controller: ActivityController<MainActivity>
    protected lateinit var activity: MainActivity
    private val scratch = Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
    protected val app: OpenMemeBandApp get() = RuntimeEnvironment.getApplication() as OpenMemeBandApp

    /** What nobody caught. On a phone each of them closes the app; here it would only be a line in the log. */
    private val crashes = CopyOnWriteArrayList<String>()
    private var handlerBefore: Thread.UncaughtExceptionHandler? = null
    private var endBefore = endProcess

    /** All that the app wrote down in this test. What it says over and over, like a question that it keeps asking the band, is here three times. */
    private var log = emptyList<String>()

    /** The report of a test that failed has what the app wrote down as well: the screen it ended on seldom tells why. */
    @get:Rule
    val inTheReport = object : TestWatcher() {
        override fun failed(e: Throwable, description: Description) = System.err.println("The log of the app in $description:\n${log.joinToString("\n")}")
    }

    @Before
    fun watchForCrashes() {
        handlerBefore = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error -> crashes += "${thread.name}: ${error.stackTraceToString()}" }
        // An app that ends itself would take the tests that are left with it, and the build would call that a success.
        endBefore = endProcess
        endProcess = { crashes += "it ended itself: ${Throwable().stackTraceToString()}" }
    }

    /**
     * [bold] is Android's own choice of heavier letters, which are also wider. A [width] above the [height] is a phone lying down. [by] is
     * what was tapped to open the app: its icon, if nothing else is said. [meanwhile] goes on once the app has begun to open, before its
     * window is there.
     */
    protected fun open(
        language: String = "pt-rBR",
        height: Int = 3600,
        fontScale: Float = 1f,
        setup: Boolean = false,
        width: Int = 411,
        bold: Boolean = false,
        by: Intent? = app.packageManager.getLaunchIntentForPackage(app.packageName),
        meanwhile: () -> Unit = {},
    ) {
        endScreen()
        // Android 11 and before have no such choice.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) app.resources.configuration.fontWeightAdjustment = if (bold) 300 else 0
        RuntimeEnvironment.setFontScale(fontScale)
        RuntimeEnvironment.setQualifiers("+$language-w${width}dp-h${height}dp-${if (width > height) "land" else "port"}-notnight-xhdpi")
        readOnePicture(app.cacheDir)
        app.getSharedPreferences("setup", Context.MODE_PRIVATE).edit().putBoolean("skipped", !setup).commit()
        runBlocking {
            if (setup) app.bandManager.settings.clearAuthKey()
            app.features.update {
                it.copy(profile = it.profile ?: UserProfile(178, 78f, LocalDate.of(1985, 5, 20), 1, 8_000, 400), themeMode = ThemeMode.LIGHT, reduceMotion = true)
            }
        }
        // Kept for the whole process, it would hand every later test the first one's app.
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
        // As on a phone. By default a frame comes every millisecond, and whatever keeps moving takes minutes to test.
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        // A loading circle that never stops would keep the clock of the test busy.
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        controller = Robolectric.buildActivity(MainActivity::class.java, by).create()
        activity = controller.get()
        meanwhile()
        controller.start().postCreate(null).resume().visible().topActivityResumed(true)
        settle(1200)
    }

    /** The database, the settings and the marks are kept once per process: without this, a test finds what the one before it left. */
    @Before
    fun startEmpty() {
        // Before Android 13 what only the app itself may send it goes by a permission of its own, which a phone gives it with the installation.
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        leaveNothing()
        // The stores are one per process as well. What they read by themselves, such as a corrected night, the weights of the score or the name of
        // a place, they would look for among the files of the first test.
        for (one in listOf(app.features.health.store, MomentLog.get(app))) one.javaClass.getDeclaredField("context").apply { isAccessible = true }.set(one, app)
        // The view models are made by one factory per process, which would keep handing them the app of the first test.
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
        // The folders that files are shared out of are looked up once per process too: those of the first test are gone.
        (FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>).clear()
        wakeCompose()
    }

    private fun leaveNothing() {
        runBlocking {
            FeatureSettings(app).update { FeatureState() }
            chosenBand().edit { it.clear() }
        }
        for (one in listOf(app.features.health.store, MomentLog.get(app))) empty(one.writableDatabase)
        for (dir in setOf(app.features.health.store.context.filesDir, app.filesDir)) dir.listFiles { f -> f.name.endsWith(".json") }?.forEach { it.delete() }
        app.features.health.store.forgetCache()
        runBlocking { app.features.health.routeTimes.forget() }
        WorkoutGps.users.value = emptySet()
    }

    /** Which band, its key and whether to stay connected. The app has no way to forget a band: it only takes another. */
    @Suppress("UNCHECKED_CAST")
    private fun chosenBand() = Class.forName("${BandSettingsRepository::class.java.name}Kt").getDeclaredMethod("getBandDataStore", Context::class.java)
        .apply { isAccessible = true }.invoke(null, app) as DataStore<Preferences>

    private fun empty(db: SQLiteDatabase) {
        val tables = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name <> 'android_metadata'", null)
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        tables.forEach { db.delete(it, null, null) }
    }

    /**
     * Compose has one dispatcher per process, and it notes "already asked" when it queues work on the main looper. A reader
     * that finishes just after a test ends leaves that note behind while Robolectric empties the looper, and from then
     * on no screen changes. The main thread's Choreographer notes the same for a frame, and Robolectric clears it before
     * the looper, not after. The notes are wiped here, so the next piece of work asks again.
     */
    private fun wakeCompose() {
        val dispatcher = AndroidUiDispatcher.Main[ContinuationInterceptor]!!
        for (name in listOf("scheduledTrampolineDispatch", "scheduledFrameDispatch")) {
            AndroidUiDispatcher::class.java.getDeclaredField(name).apply { isAccessible = true }.setBoolean(dispatcher, false)
        }
        Choreographer::class.java.getDeclaredField("mFrameScheduled").apply { isAccessible = true }.setBoolean(Choreographer.getInstance(), false)
    }

    /**
     * What the screens of this test work at in the background. Closing a screen doesn't stop a reader halfway, and its work is over only
     * once the reader is. A thread can't tell that: one that waits for its turn at the database looks like one with nothing to do.
     */
    private val work = mutableSetOf<Job>()

    /** To be called while the screen is there. */
    private fun noteWork() {
        val page = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        work += (page.compositionContext as Recomposer).effectCoroutineContext.job
        work += activity.lifecycleScope.coroutineContext.job
        val models = activity.viewModelStore
        models.keys().forEach { key -> models[key]?.let { work += it.viewModelScope.coroutineContext.job } }
    }

    /**
     * Android has one screen of the app. One left from an [open] before this one would go on beside it, in the tests after this one too,
     * and take what is shared with the app or asked of it.
     */
    private fun endScreen() {
        if (!::controller.isInitialized || activity.isDestroyed) return
        noteWork()
        controller.pause().stop().destroy()
    }

    @After
    fun close() {
        val opened = ::controller.isInitialized
        val left = runCatching { if (opened && drawsPages && !activity.isDestroyed) faults() else emptyList() }
        endScreen()
        val over = await { work.all { it.isCompleted } }
        repeat(2) {
            finishWork()
            // Compose asks for frames through one object per process: a request left open here would stop the next test.
            if (opened) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        }
        // These the app catches, but what was collecting is gone: whatever it kept up to date stands still from then on.
        val written = LogBook.fileContents().lines()
        val stopped = written.filter { STOPPED in it }
        val times = HashMap<String, Int>()
        // Without the day and the time, which come first.
        log = written.filter { times.merge(it.substringAfter(' ').substringAfter(' '), 1, Int::plus)!! <= 3 }
        // This part doesn't end with the screen, and would go on into the next test.
        app.features.scope.cancel()
        await { app.features.scope.coroutineContext.job.isCompleted }
        // The next test's app starts before its startEmpty. It would read the band's files left here and write its rows after it, and
        // see the settings go back before its eyes, as a change of the user's.
        leaveNothing()
        Thread.setDefaultUncaughtExceptionHandler(handlerBefore)
        endProcess = endBefore
        val bands = SimulatedBand.made.toList()
        SimulatedBand.made.clear()
        assertTrue("the app would have closed: ${crashes.joinToString("\n")}", crashes.isEmpty())
        assertTrue("a part of the app stopped: ${stopped.joinToString("\n")}", stopped.isEmpty())
        assertTrue("a screen was closed and what it was doing never ended: ${atWork()}", over)
        bands.forEach { band ->
            band.failure?.let { throw AssertionError("the simulated band broke", it) }
            val inVain = band.inVain - SimulatedBand.ASKED_ANYWAY
            assertTrue("the app sent what a Band 10 has nothing for: ${inVain.sorted()}", inVain.isEmpty())
            assertTrue("the app sent what a Band 10 can't read: ${band.unreadable.sorted()}", band.unreadable.isEmpty())
            assertTrue("the simulated band said what no Band 10 says: ${band.impossible.sorted()}", band.impossible.isEmpty())
            val endless = band.mostInARow().filter { (message, times) -> times > IN_A_ROW && message != "8/48" }
            assertTrue("app and band answered each other over and over: $endless", endless.isEmpty())
        }
        // Each test brings the app to a state that no other does, so all of them look, whatever they are about.
        val found = left.getOrThrow()
        assertTrue("the page that this test ends on is not right for who reads or hears it (AGENTS.md, section 6): ${found.joinToString("\n")}", found.isEmpty())
    }

    /**
     * Lets the app finish what it is working on with no screen, such as a widget. Between two tests Robolectric has no Android at all for
     * a moment: a reader caught there fails, and the next test hears that the app would have closed. A thread that only waits, as the one
     * that listens to the band, is left alone, but not one that waits for its turn at the database.
     */
    private fun finishWork() {
        val limit = System.nanoTime() + Duration.ofSeconds(10).toNanos()
        var quiet = 0
        // One piece of work can hand over to another just as nobody looks: it takes three looks with nothing going on.
        while (quiet < 3 && System.nanoTime() < limit) {
            quiet = if (atWork().isEmpty()) quiet + 1 else 0
            Thread.sleep(3)
        }
    }

    /** Where the app's own code is in each thread that works for it now. */
    private fun atWork(): List<StackTraceElement> {
        val code = OpenMemeBandApp::class.java.packageName
        return Thread.getAllStackTraces().filter { (thread, at) ->
            thread.name.startsWith("DefaultDispatcher") && (thread.state == Thread.State.RUNNABLE || at.any { it.className == DATABASE_QUEUE })
        }.mapNotNull { (_, at) -> at.firstOrNull { it.className.startsWith(code) } }
    }

    /** What Android does when the phone is turned: a new activity from the saved state of the old one. */
    protected fun rotate() {
        noteWork()
        controller.recreate()
        activity = controller.get()
        settle(1200)
    }

    /** Turns the screen off, or goes to another app. */
    protected fun leave() {
        // Once more would bring its page back for a moment: "paused" is a step up from "stopped".
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        controller.pause().stop()
        settle(300)
    }

    /** Opens the app again after [leave]. */
    protected fun comeBack() {
        controller.restart().start().resume()
        settle(600)
    }

    /**
     * Something outside the app starts [intent], with the app in the background as it was left [away] ago: a notice, a widget, the icon on
     * the home screen, another app that shares. What comes of it is Android's choice (`ActivityStarter` of Android 15): a screen that is the
     * only one of its kind takes the intent, any other only if the intent asks not to open a second one. An intent like the one that opened
     * the app just brings it back. Every other one opens a second copy of the app on top of the first, or in a window of its own.
     */
    protected fun openFrom(intent: Intent, away: Duration = Duration.ZERO) {
        controller.pause().stop()
        settle(300)
        ShadowSystemClock.advanceBy(away)
        val only = app.packageManager.getActivityInfo(activity.componentName, 0).launchMode == ActivityInfo.LAUNCH_SINGLE_TASK
        val apart = intent.flags and Intent.FLAG_ACTIVITY_NEW_DOCUMENT != 0
        val takes = only || !apart && intent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0
        assertTrue("$intent opens a second copy of the app", takes || !apart && intent.filterEquals(activity.intent))
        controller.restart().start()
        if (takes) controller.newIntent(intent)
        controller.resume()
        settle(600)
    }

    /**
     * As [openFrom], after Android ended the app in the background: its screen is made again from what was kept of it, and then told. What
     * happened [away] came between the two; [meanwhile] is as for [open].
     */
    protected fun openAgainFrom(intent: Intent, away: () -> Unit = {}, meanwhile: () -> Unit = {}) {
        controller.pause().stop()
        val kept = Bundle().also(controller::saveInstanceState)
        val first = activity.intent
        dropScreen()
        away()
        controller = Robolectric.buildActivity(MainActivity::class.java, first).create(kept).start().restoreInstanceState(kept).postCreate(kept)
        activity = controller.newIntent(intent).get()
        meanwhile()
        controller.resume().visible().topActivityResumed(true)
        settle(1200)
    }

    /** The app is gone, and its screen with it, without the calls that end a screen in order. [open] makes another. */
    protected fun dropScreen() {
        noteWork()
        controller.stop().destroy()
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
    }

    /** Every value Android would keep on disk for this screen if it closed the app now. */
    protected fun savedState(): String = kept(Bundle().also(controller::saveInstanceState)).joinToString("\n")

    private fun kept(value: Any?): List<String> = when (value) {
        null -> emptyList()
        is BaseBundle -> value.keySet().flatMap { @Suppress("DEPRECATION") kept(value.get(it)) }
        is SparseArray<*> -> (0 until value.size()).flatMap { kept(value.valueAt(it)) }
        is Map<*, *> -> value.values.flatMap(::kept)
        is Iterable<*> -> value.flatMap(::kept)
        is Array<*> -> value.flatMap(::kept)
        is State<*> -> kept(value.value)
        is Parcelable -> value.javaClass.declaredFields.filter { Map::class.java.isAssignableFrom(it.type) }.flatMap { kept(it.apply { isAccessible = true }.get(value)) }
        else -> listOf(value.toString())
    }

    protected fun back() {
        ViewModelProvider(activity)[Navigator::class.java].back()
        settle(900)
    }

    protected fun go(route: Route) {
        ViewModelProvider(activity)[Navigator::class.java].push(route)
        settle(1500)
    }

    protected fun go(tab: Tab) {
        ViewModelProvider(activity)[Navigator::class.java].select(tab)
        settle(1500)
    }

    /** All that is on the screen while the page of [route] opens, looked at twice in each frame. */
    protected fun seenOpening(route: Route): Set<String> {
        val looper = shadowOf(Looper.getMainLooper())
        val page = activity.window.decorView
        val canvas = Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        val seen = mutableSetOf<String>()
        ViewModelProvider(activity)[Navigator::class.java].push(route)
        repeat(60) {
            looper.idleFor(Duration.ofMillis(8))
            if (page.isLayoutRequested) {
                page.measure(View.MeasureSpec.makeMeasureSpec(page.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(page.height, View.MeasureSpec.EXACTLY))
                page.layout(page.left, page.top, page.right, page.bottom)
            }
            page.draw(canvas)
            seen += texts()
        }
        return seen
    }

    /** Whether the app waits as long as it says. Only for what tells the time by the clock on the wall while it waits: nobody can move that one ahead. */
    protected open val inRealTime = false

    /** Not where parts alone are drawn, too narrow on purpose: whoever draws a page leaves it right for who reads it and for who hears it. */
    protected open val drawsPages = true

    /** Lets the readers finish (real threads) and then the screen (the paused main looper). */
    protected fun settle(ms: Long) {
        val looper = shadowOf(Looper.getMainLooper())
        repeat((ms / 60).toInt().coerceAtLeast(1)) {
            if (inRealTime) Thread.sleep(20) else DelayClock.giveTime(20)
            looper.idleFor(Duration.ofMillis(60))
            // Nothing draws a frame here on its own, and Compose lays out what changed only when one is drawn.
            windows().forEach { view ->
                if (view.isLayoutRequested && view.width > 0) {
                    view.measure(View.MeasureSpec.makeMeasureSpec(view.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(view.height, View.MeasureSpec.EXACTLY))
                    view.layout(view.left, view.top, view.right, view.bottom)
                }
                view.draw(scratch)
            }
        }
    }

    /** Puts over each window what a phone does, in dp. A window that opens later has to be told again. */
    protected fun cover(bars: Insets, camera: Insets = Insets.NONE, keyboard: Int = 0) {
        windows().forEach { cover(it, bars, camera, keyboard) }
        settle(600)
    }

    private fun windows(): List<View> {
        val type = Class.forName("android.view.WindowManagerGlobal")
        val views = type.getDeclaredField("mViews").apply { isAccessible = true }.get(type.getMethod("getInstance").invoke(null)) as List<*>
        return views.map { it as View }.filter { it.isShown || it == activity.window.decorView }
    }

    private fun found(view: View): List<RootForTest> = when {
        view is RootForTest -> listOf(view)
        view is ViewGroup -> (0 until view.childCount).flatMap { found(view.getChildAt(it)) }
        else -> emptyList()
    }

    protected fun all(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::all)

    private fun within(window: View): List<SemanticsNode> = found(window).flatMap { all(it.semanticsOwner.rootSemanticsNode) }

    /** Front window first. */
    protected fun nodes(): List<SemanticsNode> = windows().reversed().flatMap(::within)

    /** As [nodes], with each text on its own, also those that a button or a chart is read out together with. */
    protected fun parts(): List<SemanticsNode> = windows().reversed().flatMap(::found).flatMap { apart(it.semanticsOwner.unmergedRootSemanticsNode) }

    /** Each text as it is drawn, by itself also where a row or a card is read out as one of the [texts]. */
    protected fun written(): List<String> = parts().filter { SemanticsActions.GetTextLayoutResult in it.config }.map(::words)

    /** Whether [n] is on the page in front. Those beside it may be ready too, outside the window and with buttons of their own. */
    protected fun inWindow(n: SemanticsNode): Boolean = n.positionInRoot.x in 0f..<(n.root as View).width.toFloat()

    /** What a finger reaches: an open sheet, question or menu takes every tap, and nothing behind it gets one. */
    protected fun inFront(): List<SemanticsNode> = windows().lastOrNull()?.let(::within).orEmpty()

    protected fun words(n: SemanticsNode): String = listOf(
        n.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text },
        n.config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty(),
        n.config.getOrNull(SemanticsProperties.HintText).orEmpty(),
        n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" "),
    ).filter { it.isNotEmpty() }.joinToString(" ").replace('\u00a0', ' ').replace(Regex("[\uFEFF\u200B]"), "")

    /** A chart being read has its bubble among its [words] too. */
    private fun called(n: SemanticsNode, name: String) = n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.replace('\u00a0', ' ') == name }

    protected fun texts(): List<String> = nodes().map(::words).filter { it.isNotEmpty() }

    /**
     * Texts that don't fit where they are drawn. Text cut on purpose, with "…", counts too.
     * (hasVisualOverflow can't be used: it is also true for a paragraph a hair wider than its box.)
     */
    protected fun cutTexts(): List<String> = laidOut { it.multiParagraph.height > it.size.height + 1 || it.multiParagraph.didExceedMaxLines }

    /**
     * Words too wide for their column, which go on in the next line, with a hyphen or without: "recupera-" and "ção". A name such as com.example.app isn't one.
     * "…7K2F" parted from its dots is: at the end of a line they say that the text was cut. So is a number: "13.8" and "12", or "6h 42" and "m".
     * No word is as long as what a test types to fill a field.
     */
    protected fun brokenWords(): List<String> = laidOut { laid ->
        val text = laid.layoutInput.text.text
        (0 until laid.lineCount - 1).any { line ->
            val end = laid.getLineEnd(line)
            val before = text.take(end).takeLastWhile { !it.isWhitespace() }
            val after = text.drop(end).takeWhile { !it.isWhitespace() }
            when {
                before.endsWith('…') -> after.isNotEmpty()
                before.isNotEmpty() && before.all { it.isLetter() } && after.firstOrNull()?.isLetter() == true -> before.length + after.takeWhile { it.isLetter() }.length <= 40
                else -> tornNumber(text, laid.getLineStart(line), end)
            }
        }
    }

    /** Whether the line from [start] to [end] has no room for the number that it starts with, nor for the unit that a fixed space holds to it. */
    private fun tornNumber(text: String, start: Int, end: Int): Boolean {
        fun held(c: Char) = c == '\u00a0' || !c.isWhitespace()
        val before = text.take(end).takeLastWhile(::held)
        val after = text.drop(end).takeWhile(::held)
        if (before.length < end - start || before.isEmpty() || after.isEmpty()) return false
        // A range may go on in the next line after its dash.
        return before.substringAfterLast('–').isNotEmpty() && after.substringBefore('–').isNotEmpty() &&
            NUMBER.matches((before.substringAfterLast('–') + after.substringBefore('–')).replace("\uFEFF", ""))
    }

    /** Texts where a line may end between a number and its unit, or between an hour and its AM or PM: the space there is one that breaks. */
    protected fun looseUnits(): List<String> = laidOut { LOOSE_UNIT.containsMatchIn(it.layoutInput.text.text) }

    /** Texts where a line may end between a day and its month, "24" and "de dez." or "Dec" and "24", or between "qua." and "24" with no month. */
    protected fun looseDays(): List<String> = laidOut { LOOSE_DAY.containsMatchIn(it.layoutInput.text.text) }

    /** Texts with a line that starts with the mark between two facts, or between the ends of a range: "· 140 bpm", "– 06:16". */
    protected fun looseMarks(): List<String> = laidOut { laid ->
        val text = laid.layoutInput.text.text
        (1 until laid.lineCount).any { line -> laid.getLineStart(line).let { text[it - 1] != '\n' && LOOSE_MARK.matchesAt(text, it) } }
    }

    /** Texts where a line may end in the middle of a range: "de 241", and "a 844 pontos" on the next. */
    protected fun looseRanges(): List<String> = laidOut { LOOSE_RANGE.containsMatchIn(it.layoutInput.text.text) }

    /** Texts where a line may end between a word and its number, with nothing else between two marks: "· REM", and "1h 59m" on the next. */
    protected fun loosePairs(): List<String> = laidOut { LOOSE_PAIR.containsMatchIn(it.layoutInput.text.text) }

    /** Texts, or lines of one, that begin with a day or a month as Portuguese writes it inside a sentence: "quinta-feira · carga 0", under a "Hoje" and an "Ontem". */
    protected fun smallBeginnings(): List<String> = laidOut { SMALL_BEGINNING.containsMatchIn(it.layoutInput.text.text) }

    /** And the other way round: "Próximo toque: Amanhã". */
    protected fun capitalsInside(): List<String> = laidOut { CAPITAL_INSIDE.containsMatchIn(it.layoutInput.text.text) }

    /** Texts with a slip of the pen in them, or with a code of their file that nobody filled in. What stands in a field is no text of the app: somebody typed it, or it is data to look at. */
    protected fun slips(): List<String> =
        layouts().filter { (n, laid) -> SemanticsActions.SetText !in n.config && SLIP.containsMatchIn(laid.layoutInput.text.text) }.map { words(it.first) }.distinct()

    /**
     * What is wrong with the texts on screen: one that is cut, a word torn in two, a number that a line may part from its word, its unit or the other end
     * of its range, a mark at the start of a line, a day that begins one with a small letter, a slip of the pen.
     */
    protected fun badTexts(): List<String> = cutTexts().map { "cuts '$it'" } + brokenWords().map { "tears a word of '$it'" } +
        looseUnits().map { "may part a number of '$it'" } + looseRanges().map { "may part a range of '$it'" } + looseDays().map { "may part a date of '$it'" } +
        loosePairs().map { "may part a word of '$it' from its number" } + looseMarks().map { "starts a line of '$it' with its mark" } +
        smallBeginnings().map { "begins '$it' with a small letter" } + capitalsInside().map { "has a capital inside '$it'" } +
        slips().map { "has a slip in '$it'" }

    /** What is wrong with this page for who reads it, but for what lies over it, as a message or the keyboard does for a while, and for who hears it. */
    private fun faults(): List<String> = badTexts() + unnamed().map { "has no name for $it" } + scraps() + untitled()

    /** Texts that can't be read whole where they are drawn, also those inside a chart: covered, cut by a round corner, or two in one place. */
    protected fun unreadTexts(): List<String> = windows().flatMap(DrawnTexts::unread)

    /** How the text of this node is laid out. */
    protected fun SemanticsNode.laid(): TextLayoutResult = mutableListOf<TextLayoutResult>().also { config[SemanticsActions.GetTextLayoutResult].action?.invoke(it) }.first()

    /** How [text] is laid out on screen. */
    protected fun laid(text: String): TextLayoutResult {
        assertSees(text)
        return layouts().first { (n, _) -> words(n) == text }.second
    }

    /** Where the first line of [text] begins, in dp from the edge of the window. */
    protected fun beginsAt(text: String): Float {
        assertSees(text)
        val (node, laid) = layouts().first { (n, _) -> words(n) == text }
        // Compose tells the lines of a text in the middle as if it filled all the room that it was offered.
        val more = if (laid.layoutInput.style.textAlign == TextAlign.Center) (laid.multiParagraph.width - node.size.width) / 2 else 0f
        return (node.boundsInRoot.left + laid.getLineLeft(0) - more) / node.layoutInfo.density.density
    }

    /** [text] as it is broken on screen, line by line. */
    protected fun lines(text: String): List<String> {
        val laid = laid(text)
        return (0 until laid.lineCount).map { laid.layoutInput.text.text.substring(laid.getLineStart(it), laid.getLineEnd(it)).trim().replace('\u00a0', ' ') }
    }

    /** The report for the doctor as it is read before it's shared: each of its texts on a line, with an empty one before a title. */
    protected fun reviewedReport(title: String = "Relatório de saúde"): String {
        assertSees("Revise antes de compartilhar")
        val all = nodes()
        val first = all.indexOfFirst { words(it) == "Health-Traxk | $title" }
        assertTrue("no report: ${texts()}", first >= 0)
        return all.subList(first, all.indexOfFirst { words(it) == "Compartilhar PDF" })
            .joinToString("\n") { if (it.config.contains(SemanticsProperties.Heading)) "\n${words(it)}" else words(it) }.trim()
    }

    /** The file that was handed to Android to be shared. Before that it may still be half written. */
    protected fun sharedFile(extension: String): File {
        var file: File? = null
        assertTrue("no .$extension file: ${texts()}", await {
            val chooser = generateSequence { shadowOf(app).nextStartedActivity }.firstOrNull { it.action == Intent.ACTION_CHOOSER }
            val name = chooser?.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.getStringExtra(Intent.EXTRA_SUBJECT)
            file = name?.let { File(app.cacheDir, "shared").walk().single { f -> f.name == it } }
            file != null
        })
        return file!!.also { assertEquals(extension, it.extension) }
    }

    /** How many pages were shared as a PDF, each with something written on it. The test needs `ShadowPdf`. */
    protected fun sharedPages(): Int {
        val all = BitmapFactory.decodeFile(sharedFile("pdf").path)
        assertEquals("the width of an A4", 595, all.width)
        val dots = IntArray(all.width * all.height).also { all.getPixels(it, 0, all.width, 0, 0, all.width, all.height) }
        val pages = dots.toList().chunked(595 * 842)
        pages.forEachIndexed { i, page -> assertTrue("nothing on page ${i + 1} of ${pages.size}", page.count { it.luminance < 0.4f } > 100) }
        return pages.size
    }

    /** The colour in which [text], or the first one that has it, is written. */
    protected fun colour(text: String): Color {
        assertSees(text)
        val all = layouts()
        return (all.firstOrNull { (n, _) -> words(n) == text } ?: all.first { (n, _) -> text in words(n) }).second.layoutInput.style.color
    }

    /** As [all], with the texts of a row or a button each on its own, also where a screen reader is told a sentence in their place. The page behind this one stays out: it is as large as the window. */
    private fun apart(n: SemanticsNode): List<SemanticsNode> {
        val behind = n.config.isClearingSemantics && n.size.height > (n.root as View).height * 0.8f
        return listOf(n) + if (behind) emptyList() else n.children.flatMap(::apart)
    }

    /** Every text with its layout. Of those read together, [nodes] only has the layout of the first. */
    private fun layouts(): List<Pair<SemanticsNode, TextLayoutResult>> =
        windows().flatMap(::found).flatMap { apart(it.semanticsOwner.unmergedRootSemanticsNode) }.mapNotNull { n ->
            val results = mutableListOf<TextLayoutResult>()
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            results.firstOrNull()?.let { n to it }
        }

    /** The texts that are drawn as [how]. */
    private fun laidOut(how: (TextLayoutResult) -> Boolean): List<String> = layouts().filter { how(it.second) }.map { words(it.first) }.distinct()

    /** Where a screen reader stops, and what it [says] there, text by text. With a [sentence] of its own that comes first. [does] is what a tap does, where that is said. */
    private class Stop(val tapped: Boolean, val turns: Boolean, val does: String?, val sentence: Boolean, val heading: Boolean) {
        val says = mutableListOf<String>()
    }

    /**
     * The stops from [n] on, in [all]: what a row or a button gathers is said at one of them. A contentDescription is said in the place of its own part's text alone.
     * The texts of the parts inside come after it, since Compose hands Android the sentence as one more part: only clearAndSetSemantics takes them away.
     */
    private fun stops(n: SemanticsNode, all: MutableList<Stop>, within: Stop? = null) {
        val c = n.config
        val gathers = c.isMergingSemanticsOfDescendants
        val hidden = SemanticsProperties.HideFromAccessibility in c
        // The page beside this one waits there to be swiped in.
        val beside = n.size.width > 0 && (n.positionInRoot.x >= (n.root as View).width || n.positionInRoot.x + n.size.width <= 0)
        if (!n.layoutInfo.isPlaced || beside || (hidden && gathers)) return
        val own = c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")?.replace('\u00a0', ' ')
        val stop = if (within == null || gathers) {
            Stop(SemanticsActions.OnClick in c, SemanticsProperties.ToggleableState in c, c.getOrNull(SemanticsActions.OnClick)?.label, sentence = own != null, SemanticsProperties.Heading in c)
        } else {
            within
        }
        // What is wrong with a field is said after what is in it.
        val told = listOfNotNull(own ?: words(n), c.getOrNull(SemanticsProperties.Error)).filter { it.isNotBlank() }
        if (!hidden && told.isNotEmpty()) {
            if (stop.says.isEmpty()) all += stop
            stop.says += told.map { it.trim() }
        }
        if (!c.isClearingSemantics) n.children.forEach { stops(it, all, stop.takeIf { within != null || gathers }) }
    }

    private fun stops(): List<List<Stop>> = windows().reversed().flatMap(::found).map { root ->
        mutableListOf<Stop>().also { stops(root.semanticsOwner.unmergedRootSemanticsNode, it) }
    }

    /** What a screen reader says at each of its stops on this page, one after the other. */
    protected fun heard(): List<String> = stops().flatten().map { it.says.joinToString(", ") }

    /**
     * Where a screen reader is left with scraps: two stops or more in a row that say only a letter, a number or a date, or three of them at one stop. Under a chart they are
     * its axis, which the chart says with each of its values. Beside each other they are parts of one sentence. And a figure alone at its stop, which nobody knows what it is of.
     * A choice says one thing, "5 min", and stays out, and "5 km, 28:41" at one stop is a name and its figure. Then what one stop says twice: a sentence and the texts that it was made of, or a day and its letter.
     * And a row and the switch in it, two stops with one name that do the same: a row that does something else says what. A page can have the name of its first switch.
     * And a dash, which is drawn where there is no figure and is no word at all.
     */
    protected fun scraps(): List<String> = stops().flatMap { all ->
        val said = all.filterNot { it.tapped && it.says.size == 1 }.flatMap { stop -> stop.says.map { stop to it } }
        fun before(i: Int) = "after '${said.getOrNull(i - 1)?.second.orEmpty().take(60)}'"
        val starts = said.indices.filter { SCRAP.matches(said[it].second) && (it == 0 || !SCRAP.matches(said[it - 1].second)) }
        starts.map { from -> from to said.drop(from).takeWhile { SCRAP.matches(it.second) } }
            .filter { (_, run) -> run.groupingBy { it.first }.eachCount().values.let { a -> a.any { it > 2 } || a.count { it == 1 } > 1 } }
            .map { (from, run) -> "says ${run.joinToString(" | ") { it.second }}, ${before(from)}" } +
            said.indices.filter { said[it].first.says.size == 1 && FIGURE.matches(said[it].second) }.map { "says only '${said[it].second}', ${before(it)}" } +
            all.filter(::repeats).map { "says twice '${it.says.joinToString(", ")}'" } +
            all.zipWithNext().filter { (row, switch) ->
                switch.turns && !row.turns && !row.heading && switch.says.first() == row.says.first() && if (row.tapped) row.does == null else row.says.size == 1
            }.map { (row) -> "says '${row.says.first()}' and then its switch says it again" } +
            all.flatMap { stop -> stop.says.filter(DASH::matches).map { "says '$it' in '${stop.says.joinToString(", ")}': there is no word for a dash" } }
    }

    private fun repeats(stop: Stop): Boolean {
        val first = stop.says.first()
        // "0 min" can be true of two things.
        val names = stop.says.filterNot { FIGURE.matches(it) }
        return stop.says.size > 1 && (names.distinct().size < names.size || names.any { LETTER.matches(it) && !UNIT.matches(it) } ||
            stop.sentence && stop.says.drop(1).any { Regex("(?<![\\p{L}\\d])${Regex.escape(it)}(?![\\p{L}\\d])").containsMatchIn(first) })
    }

    /** Things that can be tapped, and charts, that a screen reader has no words for. */
    protected fun unnamed(): List<String> = nodes().filter {
        val c = it.config
        (c.contains(SemanticsActions.OnClick) || c.contains(SemanticsProperties.ToggleableState)) && !c.contains(SemanticsProperties.LinkTestMarker) &&
            all(it).all { n -> words(n).isBlank() } && it.size.width > 0
    }.map { "${it.config.getOrNull(SemanticsProperties.Role)} at ${it.boundsInRoot}, after '${before(it)}'" } + silentCharts() + silentFields() + silentTitles()

    /** Titles that whoever goes from one to the next never gets to: what is marked as one has no words of its own. */
    private fun silentTitles(): List<String> = nodes().filter { SemanticsProperties.Heading in it.config && words(it).isBlank() && it.size.width > 0 }
        .map { "a title at ${it.boundsInRoot}, after '${before(it)}'" }

    private val screenReader by lazy { shadowOf(app.getSystemService(AccessibilityManager::class.java)) }

    /** Turns a screen reader on, for [spoken] to have what it says from here on. */
    protected fun withScreenReader() {
        screenReader.setEnabled(true)
        screenReader.setTouchExplorationEnabled(true)
        screenReader.setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
    }

    /** What it said by itself: the name of each thing that opened, or that went on to something else. */
    protected fun spoken(): List<String> {
        // It is told a tenth of a second later.
        settle(300)
        val names = setOf(AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED, AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE)
        return screenReader.sentAccessibilityEvents.filter { it.contentChangeTypes in names }.map { it.text.joinToString().replace('\u00a0', ' ') }
    }

    /** A page over a tab, a step of the setup, or a sheet, whose name a screen reader doesn't say as it opens. */
    private fun untitled(): List<String> {
        val page = ViewModelProvider(activity)[Navigator::class].top
        val titles = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.PaneTitle) }
        return listOfNotNull(
            "doesn't say as it opens that it is $page".takeIf { page != null && titles.none { it.isNotBlank() } },
            // What Material calls each of them.
            "doesn't say as it opens which sheet it is".takeIf { activity.getString(R.string.m3c_bottom_sheet_pane_title) in titles },
        )
    }

    /** Fields that don't say what they are for, or not what was typed in them: a contentDescription is said in the place of it. */
    private fun silentFields(): List<String> = parts().filter { SemanticsActions.SetText in it.config }.mapNotNull { field ->
        val label = all(field).any { it !== field && SemanticsProperties.Text in it.config && SemanticsProperties.HideFromAccessibility !in it.config }
        when {
            SemanticsProperties.ContentDescription in field.config -> "what is typed in the field '${words(field)}'"
            !label && SemanticsProperties.HintText !in field.config -> "a field at ${field.boundsInRoot}, after '${before(field)}'"
            else -> null
        }
    }

    /**
     * Charts that a screen reader can't step through, or has no name for. It stops at what gathers the parts inside it. Without that it stops
     * at the drawing inside the chart, and never offers what the chart around it can do.
     */
    private fun silentCharts(): List<String> = parts()
        .filter { n -> n.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == activity.getString(R.string.chart_next_value) } }
        .mapNotNull {
            val name = all(it).map(::words).filter(String::isNotBlank)
            when {
                name.isEmpty() -> "a chart at ${it.boundsInRoot}, after '${before(it)}'"
                !it.config.isMergingSemanticsOfDescendants -> "the values of the chart $name"
                else -> null
            }
        }

    private fun before(n: SemanticsNode): String = nodes().lastOrNull { words(it).isNotBlank() && it.boundsInRoot.top <= n.boundsInRoot.bottom && it.root === n.root }?.let(::words).orEmpty()

    protected fun sees(text: String): Boolean = texts().any { text in it }

    /** Waits for [done], since readers run on their own threads and a busy machine is slow. */
    protected fun await(done: () -> Boolean): Boolean {
        val limit = System.nanoTime() + PATIENCE.toNanos()
        while (System.nanoTime() < limit) {
            if (done()) return true
            settle(180)
        }
        return done()
    }

    /** What [action] gives, done beside the screen, which goes on. */
    protected fun <T> waitFor(action: suspend () -> T): T {
        val going = CoroutineScope(Dispatchers.IO).async { action() }
        assertTrue("it never ended", await { going.isCompleted })
        return runBlocking { going.await() }
    }

    /** Android at work on what waits, or is about to wait, under this [name]: now, or [later], as with what was cut or failed before. In a test nothing begins by itself. */
    protected inner class AtWork(name: String, later: Duration = Duration.ZERO) {
        private val all = WorkManager.getInstance(app) as WorkManagerImpl
        private val clock = Clock { System.currentTimeMillis() + later.toMillis() }
        private val processor = Processor(app, Configuration.Builder().setClock(clock).build(), all.workTaskExecutor, all.workDatabase)
        private val token: StartStopToken
        @Volatile private var over = false

        init {
            fun waiting() = all.getWorkInfosForUniqueWork(name).get().filter { it.state == WorkInfo.State.ENQUEUED }
            assertTrue("nothing waits as $name", await { waiting().isNotEmpty() })
            val work = waiting().single()
            val still = work.nextScheduleTimeMillis - clock.currentTimeMillis()
            assertTrue("$name waits $still ms more", still <= 0)
            token = StartStopToken(WorkGenerationalId(work.id.toString(), work.generation))
            processor.addExecutionListener { _, _ -> over = true }
            assertTrue(waitFor { processor.startWork(token) })
        }

        fun ends() = assertTrue("the work never ended", await { over })

        /** The Wi-Fi went, its time was up, or the app was closed. */
        fun stops() = assertTrue(processor.stopWork(token, WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY))
    }

    /** Lets [time] go by for what the app does after a while: a stream ends five seconds after its page, a message goes away. */
    protected fun pass(time: Duration) {
        val end = DelayClock.now() + time.toNanos()
        while (DelayClock.now() < end) settle(180)
    }

    /** The clock on the wall goes on by [minutes], and with it the date. Nobody tells the app, as at any midnight. */
    protected fun later(minutes: Int) {
        TimeZone.setDefault(ahead(minutes * 60))
    }

    /** A place where it is [seconds] later than here. Asked for one with seconds in its name, the TimeZone of Java 17 gives Greenwich. */
    protected fun ahead(seconds: Int): TimeZone {
        val offset = ZoneOffset.ofTotalSeconds(TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000 + seconds)
        return SimpleTimeZone(offset.totalSeconds * 1000, "GMT" + offset.id.removePrefix("Z"))
    }

    /**
     * The phone sleeps until the alarm that [next] finds rings. The app may set it once more at any moment, on threads of its own: to Android it is
     * the same one, to Robolectric another, and the one that a test took hold of before rings no more.
     */
    protected fun ring(next: () -> ShadowAlarmManager.ScheduledAlarm?) {
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        assertTrue("nothing wakes the phone up", await {
            val alarm = next() ?: return@await false
            ShadowSystemClock.simulateDeepSleep(Duration.ofMillis((alarm.triggerAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(0)))
            try {
                alarms.fireAlarm(alarm)
                true
            } catch (e: IllegalArgumentException) {
                if (alarms.scheduledAlarms.any { it === alarm }) throw e
                false
            }
        })
    }

    /** Waits until nothing has been asked of the health database for a second: from there on a test can count what is. */
    protected fun waitForReaders() {
        val store = app.features.health.store
        var last = store.operations()
        var since = DelayClock.now()
        assertTrue("the database is never left alone", await {
            if (store.operations() != last) {
                last = store.operations()
                since = DelayClock.now()
            }
            DelayClock.now() - since > Duration.ofSeconds(1).toNanos()
        })
    }

    protected fun assertGone(text: String) {
        val gone = await { !sees(text) }
        assertTrue("'$text' is still on screen: ${texts().distinct().take(80)}", gone)
    }

    protected fun assertSees(text: String) {
        val there = await { sees(text) }
        assertTrue("'$text' is not on screen: ${texts().distinct().take(80)}", there)
    }

    /** What is written right after [title], once the title is there. */
    protected fun under(title: String): String {
        await { after(title) != null }
        return after(title).orEmpty()
    }

    /** Waits until what is under [title] has [text] in it. */
    protected fun assertUnder(title: String, text: String) {
        val there = await { text in after(title).orEmpty() }
        assertTrue("under '$title' there is '${after(title)}' and not '$text': ${texts().distinct().take(80)}", there)
    }

    private fun after(title: String): String? = written().let { all -> all.indexOf(title).takeIf { it >= 0 }?.let { all.getOrNull(it + 1) } }

    /** Waits for [text] and nothing else, whether it is read out by itself or with the row that it is in. */
    protected fun assertExactly(text: String) = assertTrue("no text is '$text': ${texts().distinct().take(120)}", await { text in texts() || text in written() })

    /** The days off are those on the weekday of the ones [back], and no holiday: the same on whatever date this runs. */
    protected fun daysOff(vararg back: Long) {
        WorkWeekStore.change(app) { back.map { LocalDate.now().minusDays(it).dayOfWeek }.toSet() }
        noHolidays()
    }

    private var holidays = true

    /** Any of the days told can be one. Once in each test, so that choosing the days off again changes nothing but the week. */
    protected fun noHolidays() {
        if (holidays) BrazilHoliday.entries.forEach { DaysOffStore.setHoliday(app, it, false) }
        holidays = false
    }

    /** [day] as the week's strip of the older Hoje says it; its letter and its number are only for the eye. */
    protected fun onStrip(day: LocalDate): String = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", Locale.forLanguageTag("pt-BR")).format(day)

    protected fun find(label: String, among: () -> List<SemanticsNode> = ::nodes, has: (SemanticsNode) -> Boolean): SemanticsNode {
        await { among().any { has(it) && label in words(it) } }
        val able = among().filter(has)
        return able.firstOrNull { words(it) == label } ?: able.firstOrNull { words(it).startsWith(label) } ?: able.firstOrNull { label in words(it) }
            ?: throw AssertionError("nothing to use called '$label': ${able.map(::words).distinct().take(80)}")
    }

    /** The [node] called [name], once it can be used: a finger does nothing to what the app has switched off. */
    protected fun able(name: String, node: () -> SemanticsNode): SemanticsNode {
        val on = await { SemanticsProperties.Disabled !in node().config }
        assertTrue("'$name' is there, switched off: ${texts().distinct().take(80)}", on)
        return node()
    }

    protected fun tap(label: String) {
        able(label) { find(label, ::inFront) { it.config.getOrNull(SemanticsActions.OnClick) != null } }.config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
    }

    /** Flips the switch at [index], from the top of the screen. */
    protected fun flip(index: Int) {
        fun switches() = inFront().filter { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }
        await { switches().size > index }
        able("switch $index") { switches()[index] }.config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
    }

    /** Types into the field under [label], in the place of whatever it holds. */
    protected fun type(label: String, text: String) {
        able(label) { find(label, ::inFront) { it.config.getOrNull(SemanticsActions.SetText) != null } }.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text))
        settle(400)
    }

    /** What the field under [label] holds, in the window that a finger reaches: a page behind a sheet may have a field of the same name. */
    protected fun typed(label: String): String =
        find(label, ::inFront) { it.config.getOrNull(SemanticsActions.SetText) != null }.config[SemanticsProperties.EditableText].text

    /** The person answers Android's question about a permission, [after] this many milliseconds. After a no for good Android answers by itself, at once. */
    protected fun answer(yes: Boolean, after: Long = 2_000) {
        val asked = shadowOf(activity).lastRequestedPermission
        assertEquals("the question", "android.content.pm.action.REQUEST_PERMISSIONS", shadowOf(activity).nextStartedActivity?.action)
        ShadowSystemClock.advanceBy(Duration.ofMillis(after))
        if (yes) shadowOf(app).grantPermissions(*asked.requestedPermissions)
        val said = Intent().putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES", asked.requestedPermissions).putExtra(
            "android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS",
            IntArray(asked.requestedPermissions.size) { if (yes) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED },
        )
        ReflectionHelpers.callInstanceMethod<Unit>(
            Activity::class.java, activity, "dispatchRequestPermissionsResult",
            ClassParameter.from(Int::class.javaPrimitiveType!!, asked.requestCode), ClassParameter.from(Intent::class.java, said),
        )
        settle(600)
    }

    /** Android's windows that opened before this don't count. */
    protected fun forgetWhatWasOpened() {
        generateSequence { shadowOf(activity).nextStartedActivity }.count()
        generateSequence { shadowOf(activity).nextStartedActivityForResult }.count()
    }

    /** A finger on what can be pressed and is called [label], moved by [dy] dp before it lifts. */
    protected fun touch(label: String, dy: Float = 0f) = finger(find(label) { it.config.getOrNull(SemanticsActions.OnClick) != null }, dy)

    /**
     * A finger on [node], or somewhere [on] it, moved by [dy] dp; [held] looks at the screen before it lifts. Frames come as time goes by until then:
     * otherwise what draws one after another for as long as it is held, as a list that scrolls by itself does, would never let
     * the finger go on.
     */
    protected fun finger(node: SemanticsNode, dy: Float, on: Offset = node.boundsInRoot.center, held: () -> Unit = {}) {
        val view = node.root as View
        val down = SystemClock.uptimeMillis()
        // Only what says that it is a finger is given the room around a small button that Android gives one.
        val touch = arrayOf(MotionEvent.PointerProperties().apply { toolType = MotionEvent.TOOL_TYPE_FINGER })
        fun send(action: Int, y: Float) {
            val at = MotionEvent.PointerCoords().also { it.x = on.x; it.y = y; it.pressure = 1f; it.size = 1f }
            MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, touch, arrayOf(at), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0).let {
                view.dispatchTouchEvent(it)
                it.recycle()
            }
        }
        val step = dy * activity.resources.displayMetrics.density / 8
        ShadowChoreographer.setPaused(true)
        send(MotionEvent.ACTION_DOWN, on.y)
        if (dy != 0f) for (i in 1..8) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            send(MotionEvent.ACTION_MOVE, on.y + step * i)
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        held()
        send(MotionEvent.ACTION_UP, on.y + step * 8)
        ShadowChoreographer.setPaused(false)
        settle(400)
    }

    /** Opens the explanation of the card called [title], or with a row that begins so: most cards of a page have one. */
    protected fun explain(title: String, label: String = "Como é calculado") {
        assertSees(title)
        val all = nodes()
        val card = all.firstOrNull { words(it) == title } ?: all.first { words(it).startsWith(title) }
        all.dropWhile { it !== card }.first { label in words(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
            .config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
    }

    /** The name of the chart with all these [words] in it. While a chart is being read, its bubble is among its [texts] too. */
    protected fun chartNamed(vararg words: String): String {
        fun found() = nodes().filter { SemanticsActions.CustomActions in it.config }
            .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            .map { it.replace('\u00a0', ' ') }.firstOrNull { name -> words.all { it in name } }
        await { found() != null }
        return found() ?: throw AssertionError("no chart named with ${words.toList()}: ${texts().distinct().take(80)}")
    }

    /** The chart called [name]: the part of the page that answers to a finger. */
    protected fun chart(name: String): SemanticsNode {
        assertSees(name)
        return nodes().last { SemanticsActions.CustomActions in it.config && called(it, name) }
    }

    /** What the chart called [name] says when it is touched [part] of the way across; null also when the touch led to where there is no such chart. */
    protected fun touched(name: String, part: Float): String? {
        val at = chart(name).boundsInRoot
        val view = chart(name).root as View
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val now = SystemClock.uptimeMillis()
            MotionEvent.obtain(now, now, action, at.left + at.width * part, at.center.y, 0).let {
                view.dispatchTouchEvent(it)
                it.recycle()
            }
        }
        settle(240)
        if (!sees(name)) return null
        return chart(name).config.getOrNull(SemanticsProperties.StateDescription)?.replace('\u00a0', ' ')
    }

    /** The chart called [name] as it is drawn. */
    protected fun picture(name: String): Bitmap {
        assertSees(name)
        val chart = nodes().last { words(it) == name || called(it, name) }
        val at = chart.boundsInRoot
        return Bitmap.createBitmap(at.width.toInt(), at.height.toInt(), Bitmap.Config.ARGB_8888)
            .also { (chart.root as View).draw(Canvas(it).apply { translate(-at.left, -at.top) }) }
    }

    /** The rows in which the icon before [text] is drawn, seen from the line that the text begins on. Between the two lies nothing but their ground. */
    protected fun Bitmap.iconBeside(text: SemanticsNode, wide: Float = 18f): IntRange {
        val box = text.boundsInRoot
        val (gap, from) = listOf(3f, 6f + wide).map { (box.left - it * text.layoutInfo.density.density).toInt().coerceAtLeast(0) }
        val drawn = (box.top.toInt() until box.bottom.toInt()).filter { y -> (from..gap).any { !near(getPixel(it, y), getPixel(gap, y)) } }
        assertTrue("nothing is drawn beside '${words(text)}'", drawn.isNotEmpty())
        return drawn.first()..drawn.last()
    }

    /** The row, from one side of its card to the other, that says [title]. */
    protected fun rowSaying(title: String): SemanticsNode = nodes().first { title in words(it) && it.boundsInRoot.width > 300 * it.layoutInfo.density.density }

    /** How strong the strongest dot is on the row that says [title], between two places told in dp from its start or, below zero, from its end. */
    protected fun Bitmap.ink(title: String, from: Int, to: Int): Int {
        val row = rowSaying(title)
        val (box, dp) = row.boundsInRoot to row.layoutInfo.density.density
        fun at(far: Int) = ((if (far < 0) box.right else box.left) + far * dp).toInt().coerceIn(0, width - 1)
        val ground = getPixel((box.left + 4 * dp).toInt(), box.center.y.toInt())
        return (box.top.toInt() until box.bottom.toInt()).maxOf { y ->
            (at(from) until at(to)).maxOf { x -> listOf(0, 8, 16).sumOf { abs((getPixel(x, y) shr it and 0xFF) - (ground shr it and 0xFF)) } }
        }
    }

    /** The edge of a shape in the colour of its ground is a shade off, which no eye sees. */
    protected fun near(one: Int, other: Int) = listOf(16, 8, 0).all { abs((one shr it and 0xFF) - (other shr it and 0xFF)) < 2 }

    /** What is wrong with the card that says [title] where the page in front has nothing to show: what is missing and, under it, what brings it. */
    protected fun emptyCard(title: String): String? {
        val texts = parts().filter { SemanticsActions.GetTextLayoutResult in it.config && inWindow(it) }.sortedBy { it.boundsInRoot.top }
        val head = texts.firstOrNull { words(it) == title } ?: return "nothing says '$title': ${texts.map(::words)}"
        val dp = head.layoutInfo.density.density
        val left = head.boundsInRoot.left / dp
        val body = texts.firstOrNull { it.boundsInRoot.top >= head.boundsInRoot.bottom && it.boundsInRoot.left == head.boundsInRoot.left } ?: return "nothing under '$title'"
        val gap = (body.boundsInRoot.top - head.boundsInRoot.bottom) / dp
        fun size(text: SemanticsNode) = mutableListOf<TextLayoutResult>().also { text.config[SemanticsActions.GetTextLayoutResult].action?.invoke(it) }.first().layoutInput.style.fontSize
        return listOfNotNull(
            "it begins at $left dp".takeIf { left != 32f },
            "the title is of ${size(head)}".takeIf { size(head) != 16.sp },
            "the text '${words(body).take(40)}' is of ${size(body)}".takeIf { size(body) != 15.sp },
            "the text '${words(body).take(40)}' stands $gap dp under it".takeIf { gap != 6f },
        ).ifEmpty { null }?.joinToString(", ", "'$title': ")
    }

    /** The window at the front as it is drawn. */
    protected fun screen(): Bitmap = windows().last().let { front -> Bitmap.createBitmap(front.width, front.height, Bitmap.Config.ARGB_8888).also { front.draw(Canvas(it)) } }

    /** What the chart called [name] says at each of its values, as a screen reader steps through them; the empty places it passes over. */
    protected fun tips(name: String): List<String> {
        fun chart() = nodes().firstOrNull { SemanticsActions.CustomActions in it.config && called(it, name) }
            ?: throw AssertionError("no chart called '$name': ${texts().distinct().take(80)}")
        await { sees(name) }
        val said = mutableListOf<String>()
        while (true) {
            chart().config[SemanticsActions.CustomActions].first().action()
            settle(240)
            val now = chart().config.getOrNull(SemanticsProperties.StateDescription)?.replace('\u00a0', ' ')?.replace("\uFEFF", "")
            if (now == null || now == said.lastOrNull()) return said
            said += now
        }
    }

    /** What the charts in sight say while a finger is on them, where the edge of a card cuts it off. It may lie over the title of its card and over the chart. */
    protected fun cutTips(): List<String> {
        val bubbles = parts().filter { SemanticsProperties.LiveRegion in it.config && inWindow(it) }.associateBy(::words)
        val told = nodes().filter { SemanticsActions.CustomActions in it.config && inWindow(it) }.mapNotNull { it.config.getOrNull(SemanticsProperties.StateDescription) }
        return told.map { it.replace('\u00a0', ' ').replace("\uFEFF", "") }
            .filter { tip -> bubbles[tip]?.let { it.size.height > it.boundsInRoot.height + 1 || it.size.width > it.boundsInRoot.width + 1 } == true }
            .map { "cuts what a chart says: '$it'" }
    }

    /** For each chart of this page, what makes it tell its next value, as under a finger. */
    protected fun nextValues() = nodes().mapNotNull { n -> n.config.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label == app.getString(R.string.chart_next_value) } }

    /**
     * What is wrong with the texts of this page only while a finger is on one of its charts, and with what the chart says then. Afterwards no finger is on any.
     * There has to be a chart, unless only those are asked for that there may be ([ifAny]).
     */
    protected fun heldCharts(ifAny: Boolean = false): List<String> {
        val charts = nextValues()
        if (ifAny && charts.isEmpty()) return emptyList()
        val bad = badTexts().toSet()
        assertTrue("no chart to hold among ${texts().take(20)}", charts.isNotEmpty())
        val found = charts.flatMap {
            it.action()
            settle(240)
            badTexts() - bad + cutTips()
        }
        // Four seconds after the last touch the bubble goes away. Until then it lies over the page that is looked at next.
        DelayClock.giveTime(4_100)
        settle(240)
        return found.distinct().map { "with a chart held $it" }
    }

    companion object {
        private val internet = ProxySelector.getDefault()

        /** Before the app starts, because it opens Health Connect and asks for the weather on its own, and goes to sleep by the clock there is. */
        @BeforeClass
        @JvmStatic
        fun beforeTheApp() {
            HealthConnectAccess.replacement = ::TourHealthConnect
            DelayClock.install()
            ProxySelector.setDefault(NoInternet)
        }

        /** Robolectric downloads each Android that the next classes run on. */
        @AfterClass
        @JvmStatic
        fun giveTheInternetBack() = ProxySelector.setDefault(internet)

        /** Of a real clock. Whoever runs tests that are meant to fail, before there is any code for them, waits less with TEST_PATIENCE_S=3 before the command. */
        private val PATIENCE = Duration.ofSeconds(System.getenv("TEST_PATIENCE_S")?.toLong() ?: 40)

        /** How often the app has a reason to send the band the same kind of message with nothing else in between, other than where the phone is (8/48). */
        private const val IN_A_ROW = 30

        /** How the log tells that a task ended with an error, or that a message of the band was lost to one. */
        private val STOPPED = Regex("Feature task failed|Handling \\w+ failed")

        /** Where a thread waits for a connection to the database, which has only one. */
        private const val DATABASE_QUEUE = "android.database.sqlite.SQLiteConnectionPool"

        /** What holds a unit together at its slash, as it is written in the texts' files and as it is drawn. */
        private const val JOINED = "(?:\\\\uFEFF|\uFEFF)?"

        /** What the app writes after a number, or after an hour, and that never goes to the next line without it. */
        const val UNITS = "min|h|s|ms|km|m|cm|kcal|bpm|kg|g|°C|rpm|passos/${JOINED}min|steps/${JOINED}min|(?:a|per) min(?:ute)?|por min(?:uto)?|" +
            "km/h|W|L/${JOINED}min|ml|m[lL]/${JOINED}kg/${JOINED}min|mg/${JOINED}dL|mmHg|MB|lux|AM|PM|/km"

        /** The first of a day or of a month. A small one is a unit. */
        private val LETTER = Regex("\\p{Lu}\\.?")

        /** A letter, a number with its unit, an hour, or a day with its month: on its own it tells nobody of what. */
        private val SCRAP = Regex("${LETTER.pattern}|[−+<>]?\\d+([.,:]\\d+)*( ?(%|bpm|h|min|kg|km|ms|AM|PM))?|\\d{1,2} \\p{L}{3}\\.?|\\p{L}{3}\\.? \\d{1,2}")

        private val UNIT = Regex(UNITS)
        private val FIGURE = Regex("[−+<>≈]?\\d[\\d.,:/]*( ?(%|°|$UNITS|\\d[\\d.,:]*))*")

        /** What is drawn where there is no figure. */
        private val DASH = Regex("[—–]( [—–])?°?")

        /** The words for a stretch of time, which stay with their number too: "19 horas", also where Android writes it. */
        const val TIMES = "segundos?|minutos?|horas?|dias?|noites?|semanas?|mês|meses|anos?|seconds?|minutes?|hours?|days?|nights?|weeks?|months?|years?"

        /** A number and what is held to it. A long row of digits with nothing between them is a code. */
        private val NUMBER = Regex("[^\\p{L}\\d\\s]?(?!\\d{8})\\d[\\d.,:/'\"′″]*[\\p{L}%°²/]*(\u00a0[\\d.,:]*[\\p{L}%°²/]*)*[.,;!?)]*")
        private val LOOSE_UNIT = Regex("\\d\\+? ($UNITS|$TIMES)(?![\\p{L}\\d/])")

        /** The names of the months, whole and short. */
        private fun months(language: String) = DateFormatSymbols(Locale.forLanguageTag(language)).run { months + shortMonths }.filter { it.isNotEmpty() }
            .joinToString("|", "(?:", ")", transform = Regex::escape)

        /** The names of the days of the week, whole and short. */
        private fun days(language: String) = DateFormatSymbols(Locale.forLanguageTag(language)).run { weekdays + shortWeekdays }.filter { it.isNotEmpty() }
            .joinToString("|", "(?:", ")", transform = Regex::escape)

        /** A day and its month, or a day of the week and its number where no month comes after them. */
        private val LOOSE_DAY = Regex(
            "\\b\\d{1,2}(?: de[ \u00a0]|\u00a0de | )${months("pt-BR")}(?!\\p{L})|\\b${months("en-US")} \\d{1,2}(?![\\d:])|" +
                "\\b(?:${days("pt-BR")}|${days("en-US")}) \\d{1,2}(?![\\d:]|[ \u00a0](?:de[ \u00a0])?${months("pt-BR")})",
        )

        /** What stands between two facts, or between the ends of a range. */
        const val MARKS = "·–—→×"

        private val LOOSE_MARK = Regex("[$MARKS/][ \u00a0]")

        /** One word and its number after a mark, and nothing else up to the next one. An hour or a year is understood without its word. */
        private val LOOSE_PAIR = Regex("(?<=[$MARKS] )[\\p{L}-]+[:.]? (?!\\d{1,2}:\\d\\d|(?:19|20)\\d\\d(?!\\d))[−+]?\\d[^ \u00a0·\n]*(?:\u00a0(?:(?:de|of)\u00a0)?\\d[^ \u00a0·\n]*)*(?=\u00a0?(?:·|\n|$))")

        /** The days of the week and the months as Portuguese writes them, with a small letter. */
        private val DAY_NAMES = "(?:${days("pt-BR")}|${months("pt-BR")})(?!\\p{L})"
        private val SMALL_BEGINNING = Regex("(?m)^$DAY_NAMES")

        /** A song or a contact may have a day in its name, so only what stands after a mark counts, or a word for a day after any word. "Hoje, Histórico" are two pages. */
        private val CAPITAL_INSIDE = Regex(
            "(?<=[:$MARKS][ \u00a0])(?:(?=\\p{Lu})(?i:$DAY_NAMES)|Hoje(?=, [\\p{Ll}\\d]| \\d)|(?:Ontem|Amanhã)(?!\\p{L}))|(?<=\\p{Ll}[ \u00a0])(?:Ontem|Amanhã)(?!\\p{L})",
        )

        /** Two periods, two spaces but after the number of a list, a space before a comma or a period, a code that is still there, or "1 days". */
        private val SLIP = Regex(
            "(?m)(?<!\\.)\\.\\.(?!\\.)|(?<=[\\p{L}\\d.,;:!?)])(?<!^\\d{1,2}\\.)[ \u00a0]{2,}(?=\\S)|[\\p{L}\\d)][ \u00a0](?:[,;]|\\.(?!\\p{L}))|" +
                "%(?:\\d\\$)?[sd]|(?<!\\p{L})(?:null|NaN)(?!\\p{L})|(?<![\\d.,:])1[ \u00a0](?!mais|menos|less)\\p{L}{3,}s(?!\\p{L})",
        )

        /** Two numbers and what joins them, with a space there that breaks. What has its unit at both ends, or is an hour or a date with its year, is long, and may part. */
        private val LOOSE_RANGE = Regex("(?<![\\d:.,/])(?!20\\d\\d\\b)\\d[\\d.,]*%?(?: (?:a|to|–)[ \u00a0]|\u00a0(?:a|to|–) )[−+]?\\d(?!\\d?:)")
    }
}

/**
 * Robolectric sets up its picture reader on first use, and keeps the wrong thread's state when two threads get there
 * together, which kills the whole test process. The app reads its face pictures on several threads, so one goes first here.
 */
internal fun readOnePicture(folder: File) {
    val file = File(folder, "first.png")
    file.outputStream().use { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
    checkNotNull(BitmapFactory.decodeFile(file.path))
    file.delete()
}
