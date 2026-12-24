package club.touchtech.openmemeband.service

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.PhoneGps
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import java.io.File
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runner.Runner
import org.junit.runner.notification.RunNotifier
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/** Robolectric's Android 17 needs Java 21; on an older one the test is skipped instead of failing. */
class Android17Runner(test: Class<*>) : Runner() {
    private val real: Runner? = if (System.getProperty("java.specification.version")!!.toDouble() >= 21) RobolectricTestRunner(test) else null
    private val skipped = Description.createTestDescription(test, "needs Java 21")

    override fun getDescription(): Description = real?.description ?: skipped
    override fun run(notifier: RunNotifier) = real?.run(notifier) ?: notifier.fireTestIgnored(skipped)
}

/**
 * The workout notification as Android 17 lays it out: numbers side by side, and fit to be a live update.
 * With NOTIFICATION_PHOTOS set to a folder it also leaves pictures there, drawn by Android's own layouts (not One UI's).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(Android17Runner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], application = android.app.Application::class, qualifiers = "pt-rBR-w384dp-h800dp-xxhdpi")
class NotificationOnAndroid17Test {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun allow() = shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun posted(state: (now: Long) -> PhoneGps.State, link: LinkState = LinkState.Connected(battery = BatteryStatus(55, false))): Notification {
        var posted: Notification? = null
        runTest {
            ShadowSystemClock.advanceBy(Duration.ofHours(2))
            WorkoutNotification(context, backgroundScope) { 185 }.start(MutableStateFlow(state(android.os.SystemClock.elapsedRealtime())), MutableStateFlow(link))
            advanceTimeBy(100)
            posted = shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(WorkoutNotification.ID)
        }
        return posted!!
    }

    private fun strength(now: Long) = PhoneGps.State(running = true, sport = 308, startedAt = now - 1_100_000, heartRate = 128, pulseAt = now)

    private val states: Map<String, Pair<(Long) -> PhoneGps.State, LinkState>> = LinkState.Connected(battery = BatteryStatus(55, false)).let { on ->
        mapOf(
            "sem-calorias" to (::strength to on),
            "com-calorias" to ({ n: Long -> strength(n).copy(kcal = 143) } to on),
            "corrida-gps" to ({ n: Long -> strength(n).copy(sport = 1, kcal = 1_143, startedAt = n - 5_100_000, active = true, heartRate = 161) } to on),
            "corrida-pelo-celular" to ({ n: Long -> strength(n).copy(sport = 1, kcal = 243, distanceM = 3_214, active = true, heartRate = 151, byPhone = true) } to on),
            "pausado-pelo-celular" to ({ n: Long -> strength(n).copy(kcal = 143, pausedAt = n - 60_000, heartRate = 96, byPhone = true) } to on),
            "longe-pelo-celular" to ({ n: Long -> strength(n).copy(sport = 1, kcal = 243, distanceM = 3_214, lostAt = n - 60_000, heartRate = null, byPhone = true) } to LinkState.Connecting),
            "pausado" to ({ n: Long -> strength(n).copy(kcal = 143, pausedAt = n - 60_000, heartRate = 96) } to on),
            "sem-batimento" to ({ n: Long -> strength(n).copy(heartRate = null, pulseAt = n - 60_000) } to on),
            "sem-contato" to ({ n: Long -> strength(n).copy(running = false, lostAt = n - 60_000, heartRate = null) } to LinkState.Connecting),
        )
    }

    @Test
    fun `the numbers are metrics and it can be promoted`() {
        val n = posted({ strength(it).copy(kcal = 143) })
        val style = Notification.Builder.recoverBuilder(context, n).style as Notification.MetricStyle
        assertEquals(listOf("bpm · Z2", "Tempo", "kcal"), style.metrics.map { it.label.toString().replace('\u00a0', ' ') })
        assertTrue(n.hasPromotableCharacteristics())
    }

    @Test
    fun `without calories the battery takes their place, once`() {
        val n = posted(::strength)
        val style = Notification.Builder.recoverBuilder(context, n).style as Notification.MetricStyle
        assertEquals(listOf("bpm · Z2", "Tempo", "Pulseira"), style.metrics.map { it.label.toString().replace('\u00a0', ' ') })
        assertEquals(null, n.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
    }

    @Test
    fun `a distance comes before the calories, and the battery keeps its place in the header`() {
        val n = posted({ strength(it).copy(sport = 1, kcal = 143, distanceM = 3_214, active = true) })
        val style = Notification.Builder.recoverBuilder(context, n).style as Notification.MetricStyle
        assertEquals(listOf("bpm · Z2", "Tempo", "km"), style.metrics.map { it.label.toString().replace('\u00a0', ' ') })
        assertEquals("3,21", (style.metrics[2].value as Notification.Metric.FixedText).value.toString())
        assertEquals("55% 🔋", n.extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString())
        assertTrue(n.hasPromotableCharacteristics())
    }

    @Test
    fun `with its buttons it can still be promoted`() {
        val n = posted({ strength(it).copy(kcal = 143, byPhone = true, pausedAt = it - 60_000) })
        assertEquals(listOf("Retomar", "Encerrar"), n.actions.map { it.title.toString() })
        assertTrue(n.hasPromotableCharacteristics())
    }

    @Test
    fun photos() {
        val out = File(System.getenv("NOTIFICATION_PHOTOS") ?: return).apply { mkdirs() }
        for ((look, night, scale) in listOf(Triple("claro", false, 1f), Triple("escuro", true, 1f), Triple("letra-grande", false, 1.5f))) {
            RuntimeEnvironment.setQualifiers(if (night) "+night" else "+notnight")
            RuntimeEnvironment.setFontScale(scale)
            for ((name, state) in states) {
                val n = posted(state.first, state.second)
                val builder = Notification.Builder.recoverBuilder(context, n)
                draw(builder.createBigContentView() ?: builder.createContentView(), night, File(out, "$name-$look-aberta.png"))
                draw(Notification.Builder.recoverBuilder(context, n).createContentView(), night, File(out, "$name-$look-fechada.png"))
            }
        }
    }

    private fun draw(views: android.widget.RemoteViews, night: Boolean, to: File) {
        val frame = FrameLayout(context)
        frame.setBackgroundColor(if (night) Color.rgb(32, 33, 36) else Color.WHITE)
        frame.addView(views.apply(context, frame), ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val width = (360 * context.resources.displayMetrics.density).toInt()
        frame.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        frame.layout(0, 0, frame.measuredWidth, frame.measuredHeight)
        val picture = Bitmap.createBitmap(frame.measuredWidth, frame.measuredHeight, Bitmap.Config.ARGB_8888)
        frame.draw(Canvas(picture))
        to.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
