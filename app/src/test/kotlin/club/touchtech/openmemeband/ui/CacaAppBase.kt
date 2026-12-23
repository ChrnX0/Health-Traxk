package club.touchtech.openmemeband.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.MainActivity
import club.touchtech.openmemeband.OpenMemeBandApp
import club.touchtech.openmemeband.features.ThemeMode
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.features.FeatureSettings
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import java.time.LocalDate


private val SLEEP = (System.getenv("SLEEP") ?: "35").toLong()
private val DRAW = (System.getenv("DRAW") ?: "1").toInt()

/** Busca 2: abre o app de verdade no Robolectric. Copiado de ScreenTour, só para provar erros. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], application = OpenMemeBandApp::class)
abstract class CacaAppBase {
    protected val out = File(System.getenv("TOUR_OUT") ?: "/tmp/caca-out").apply { mkdirs() }
    protected lateinit var activity: MainActivity
    protected lateinit var controller: org.robolectric.android.controller.ActivityController<MainActivity>
    private val scratch = Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
    protected val app get() = RuntimeEnvironment.getApplication() as OpenMemeBandApp
    protected val store get() = app.features.health.store

    companion object {
        @BeforeClass @JvmStatic fun hc() { HealthConnectAccess.replacement = ::TourHealthConnect }
    }

    protected fun seed(path: String) {
        val db = store.writableDatabase
        db.execSQL("ATTACH DATABASE '$path' AS seed")
        val tables = db.rawQuery("SELECT name FROM seed.sqlite_master WHERE type='table'", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        tables.filter { !it.startsWith("sqlite") && it != "android_metadata" }.forEach { table ->
            val columns = db.rawQuery("SELECT name FROM pragma_table_info('$table', 'seed')", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }.joinToString()
            db.execSQL("INSERT OR REPLACE INTO main.$table ($columns) SELECT $columns FROM seed.$table")
        }
        db.execSQL("DETACH DATABASE seed")
    }

    protected fun open(lang: String = "pt-rBR", night: Boolean = false, scale: Float = 1f, height: Int = 3600, profile: Boolean = true, setup: Boolean = false) {
        RuntimeEnvironment.setQualifiers("+$lang-w411dp-h${height}dp-${if (night) "night" else "notnight"}-xhdpi")
        RuntimeEnvironment.setFontScale(scale)
        if (!setup) app.getSharedPreferences("setup", Context.MODE_PRIVATE).edit().putBoolean("skipped", true).commit()
        if (profile) runBlocking { app.features.update { it.copy(profile = UserProfile(178, 78f, LocalDate.of(1985, 5, 20), 1, 8_000, 400), themeMode = ThemeMode.SYSTEM) } }
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        activity = controller.get()
        settle(2500)
    }

    protected fun texts(): List<String> = roots().flatMap { all(it.semanticsOwner.rootSemanticsNode) }.map(::words).filter { it.isNotEmpty() }
    protected fun go(r: Route, ms: Long = 2500) { navigator().push(r); settle(ms) }

    protected fun navigator() = ViewModelProvider(activity)[Navigator::class.java]

    protected fun route(name: String): Route {
        val (kind, arg) = (name.split(":") + "").take(2)
        return when (kind) {
            "Sleep" -> Route.Sleep()
            "Metric" -> Route.MetricDetail(Metric.valueOf(arg))
            "Settings" -> Route.SettingsSub(SettingsPage.valueOf(arg))
            "Tips" -> Route.Tips()
            "Workout" -> Route.Workout(arg.toLong())
            "OtherApp" -> Route.OtherAppMetric(arg)
            else -> Class.forName("club.touchtech.openmemeband.ui.nav.Route\$$kind").getField("INSTANCE").get(null) as Route
        }
    }

    /** Lets the background readers finish (real threads) and then the screen (the paused main looper). */
    protected fun settle(ms: Long) {
        val looper = shadowOf(Looper.getMainLooper())
        repeat((ms / 60).toInt().coerceAtLeast(1)) {
            Thread.sleep(SLEEP)
            looper.idleFor(Duration.ofMillis(60))
            // Nothing draws a frame here on its own, and Compose lays out what changed only when one is drawn.
            if (DRAW > 1 && it % DRAW != 0) return@repeat
            windows().forEach { (view, _) ->
                if (view.isLayoutRequested && view.width > 0) {
                    view.measure(View.MeasureSpec.makeMeasureSpec(view.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(view.height, View.MeasureSpec.EXACTLY))
                    view.layout(view.left, view.top, view.right, view.bottom)
                }
                view.draw(scratch)
            }
        }
    }

    protected fun windows(): List<Pair<View, WindowManager.LayoutParams>> {
        val type = Class.forName("android.view.WindowManagerGlobal")
        val global = type.getMethod("getInstance").invoke(null)
        fun list(field: String) = type.getDeclaredField(field).apply { isAccessible = true }.get(global) as List<*>
        return list("mViews").map { it as View }.zip(list("mParams").map { it as WindowManager.LayoutParams }).filter { it.first.isShown || it.first == activity.window.decorView }
    }

    protected fun roots(): List<RootForTest> = windows().reversed().flatMap { found(it.first) }

    protected fun found(view: View): List<RootForTest> = when {
        view is RootForTest -> listOf(view)
        view is ViewGroup -> (0 until view.childCount).flatMap { found(view.getChildAt(it)) }
        else -> emptyList()
    }

    protected fun words(n: SemanticsNode): String =
        (n.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text } + " " + n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")).trim()

    protected fun all(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::all)

    protected fun tap(label: String) {
        val nodes = roots().flatMap { all(it.semanticsOwner.rootSemanticsNode) }
        val hit = nodes.filter { it.config.getOrNull(SemanticsActions.OnClick) != null }.let { c ->
            c.firstOrNull { words(it) == label } ?: c.firstOrNull { words(it).startsWith(label) } ?: c.firstOrNull { words(it).contains(label, true) }
        }
        if (hit == null) println("TOUR no '$label'") else hit.config[SemanticsActions.OnClick].action?.invoke()
    }

    protected fun scroll(dp: Float) {
        val px = dp * activity.resources.displayMetrics.density
        roots().flatMap { all(it.semanticsOwner.rootSemanticsNode) }
            .filter { it.config.getOrNull(SemanticsActions.ScrollBy) != null && it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
            .maxByOrNull { it.size.height }?.config?.get(SemanticsActions.ScrollBy)?.action?.invoke(0f, px)
    }

    protected fun dump(n: SemanticsNode, depth: Int) {
        val w = words(n)
        if (w.isNotEmpty()) println("DUMP " + " ".repeat(depth) + (if (n.config.getOrNull(SemanticsActions.OnClick) != null) "* " else "") + w + " " + n.boundsInRoot)
        n.children.forEach { dump(it, depth + 1) }
    }

    protected fun shot(name: String) {
        val decor = activity.window.decorView
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        windows().forEach { (view, params) ->
            if (view.width == 0) return@forEach
            if (params.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) canvas.drawColor(((params.dimAmount * 255).toInt() shl 24))
            val at = IntArray(2)
            view.getLocationOnScreen(at)
            var x = at[0].toFloat()
            var y = at[1].toFloat()
            if (view != decor && view.width < decor.width && x == 0f) x = (decor.width - view.width) / 2f
            if (view != decor && view.height < decor.height && y == 0f) y = (decor.height - view.height) / 2f
            canvas.save()
            canvas.translate(x, y)
            view.draw(canvas)
            canvas.restore()
        }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
