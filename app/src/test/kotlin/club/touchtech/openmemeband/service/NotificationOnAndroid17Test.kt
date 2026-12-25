package club.touchtech.openmemeband.service

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.PhoneGps
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import club.touchtech.openmemeband.ui.cutTexts
import club.touchtech.openmemeband.ui.shown
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.TimeZone
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.After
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

/** The workout notification in each of its states, posted by the app and laid out by the Android of the test. */
@OptIn(ExperimentalCoroutinesApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class PostedWorkout {
    protected val context: Application get() = RuntimeEnvironment.getApplication()
    private val usual = TimeZone.getDefault()

    /** Eleven in the morning, wherever and whenever the tests run: no time of day is wider than one with two digits and AM. */
    @Before
    fun lateInTheMorning() = TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofHours(11 - Instant.now().atOffset(ZoneOffset.UTC).hour)))

    @After
    fun home() = TimeZone.setDefault(usual)

    @Before
    fun allow() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        // The phone has been on for long enough for a workout to have begun.
        ShadowSystemClock.advanceBy(Duration.ofHours(2))
    }

    protected fun posted(state: (now: Long) -> PhoneGps.State, link: LinkState = LinkState.Connected(battery = BatteryStatus(55, false))): Notification {
        var posted: Notification? = null
        runTest {
            WorkoutNotification(context, backgroundScope) { 185 }.start(MutableStateFlow(state(android.os.SystemClock.elapsedRealtime())), MutableStateFlow(link))
            advanceTimeBy(100)
            posted = shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(WorkoutNotification.ID)
        }
        return posted!!
    }

    protected fun strength(now: Long) = PhoneGps.State(running = true, sport = 308, startedAt = now - 1_100_000, heartRate = 128, pulseAt = now)

    protected val states: Map<String, Pair<(Long) -> PhoneGps.State, LinkState>> = LinkState.Connected(battery = BatteryStatus(55, false)).let { on ->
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

    /** With any size of letters, in both languages. Closed, the title is what has to be whole. */
    @Test
    fun `nothing that it says ends in dots`() {
        val cut = listOf("pt-rBR", "en-rUS").flatMap { language ->
            RuntimeEnvironment.setQualifiers("+$language")
            cutTexts(context) { states.mapValues { (_, state) -> posted(state.first, state.second) } }.map { "$language, $it" }
        }
        assertEquals("", cut.joinToString("\n"))
    }

    /** With the screen's zoom the same phone has a window of 360 dp, and at most of 320. */
    @Test
    fun `nothing ends in dots with the zoom of the screen`() {
        val cut = listOf(360, 320).flatMap { width ->
            RuntimeEnvironment.setQualifiers("+sw${width}dp-w${width}dp")
            cutTexts(context, listOf(1f, 1.3f, 2f)) { states.mapValues { (_, state) -> posted(state.first, state.second) } }.map { "$width dp, $it" }
        }
        assertEquals("", cut.joinToString("\n"))
    }

    /**
     * Closed, it has one line under the title, and a number that ends in "…" would be read as another one.
     * Where the numbers are side by side Android writes that line by itself.
     */
    @Test
    fun `closed, its line is whole`() {
        val cut = listOf("pt-rBR", "en-rUS").flatMap { language ->
            listOf(384, 360, 320).flatMap { width ->
                RuntimeEnvironment.setQualifiers("+$language-sw${width}dp-w${width}dp")
                listOf(1f, 1.15f, 1.3f, 1.5f, 2f).flatMap { letters ->
                    RuntimeEnvironment.setFontScale(letters)
                    states.mapValues { (_, state) -> posted(state.first, state.second) }.filterValues { !it.sideBySide }.flatMap { (name, notification) ->
                        val line = notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
                        val twice = listOf("\"$line\" is the title again").filter { line == notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString() }
                        (twice + notification.cutTexts(context, opened = false).filter { it.startsWith("\"$line\"") }).map { "$language, $width dp, $name, letters ${letters}x: $it" }
                    }
                }
            }
        }
        assertEquals("", cut.joinToString("\n"))
    }

    protected val Notification.sideBySide: Boolean get() = extras.getString(Notification.EXTRA_TEMPLATE).orEmpty().endsWith("MetricStyle")

    /** The app measures a title to know whether it fits. One name in five, from the widest to the narrowest. */
    @Test
    fun `the name of any sport is whole`() {
        val cut = listOf("pt-rBR", "en-rUS").flatMap { language ->
            RuntimeEnvironment.setQualifiers("+$language")
            val names = SportCodes.all.map { context.getString(it.nameRes) to it.code }.sortedByDescending { Paint().measureText(it.first) }.filterIndexed { i, _ -> i % 5 == 0 }
            cutTexts(context, listOf(1f, 1.15f, 1.3f)) {
                names.flatMap { (name, sport) ->
                    listOf(name to posted({ strength(it).copy(sport = sport, kcal = 143) }), "$name, paused" to posted({ strength(it).copy(sport = sport, pausedAt = it - 60_000) }))
                }.toMap()
            }.map { "$language, $it" }
        }
        assertEquals("", cut.joinToString("\n"))
    }
}

/** As Android 15 lays it out: a line of text, and all of it once it is opened. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "pt-rBR-w384dp-h800dp-xxhdpi")
class WorkoutNotificationTextsTest : PostedWorkout()

/**
 * As Android 17 lays it out: numbers side by side, and fit to be a live update.
 * With NOTIFICATION_PHOTOS set to a folder it also leaves pictures there, drawn by Android's own layouts (not One UI's).
 */
@RunWith(Android17Runner::class)
@Config(sdk = [37], application = Application::class, qualifiers = "pt-rBR-w384dp-h800dp-xxhdpi")
class NotificationOnAndroid17Test : PostedWorkout() {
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
    fun `a distance comes before the calories`() {
        val n = posted({ strength(it).copy(sport = 1, kcal = 143, distanceM = 3_214, active = true) })
        val style = Notification.Builder.recoverBuilder(context, n).style as Notification.MetricStyle
        assertEquals(listOf("bpm · Z2", "Tempo", "km"), style.metrics.map { it.label.toString().replace('\u00a0', ' ') })
        assertEquals("3,21", (style.metrics[2].value as Notification.Metric.FixedText).value.toString())
        assertTrue(n.hasPromotableCharacteristics())
    }

    /** The two share a line, in which the name of the app is too. */
    @Test
    fun `the battery is in the header where the title leaves room for it`() {
        fun header(state: PhoneGps.State.() -> PhoneGps.State) = posted({ strength(it).copy(kcal = 143).state() }).extras.let { "${it.getCharSequence(Notification.EXTRA_TITLE)}, ${it.getCharSequence(Notification.EXTRA_SUB_TEXT)}" }
        assertEquals("Pausado, 55% 🔋", header { copy(pausedAt = pulseAt) })
        assertEquals("Corrida ao ar livre, null", header { copy(sport = 1) })
        // Before the first distance and the first calories the battery is one of the numbers, and the header says that the phone's GPS is on.
        assertEquals("Pausado, GPS", header { copy(kcal = null, active = true, pausedAt = pulseAt) })
    }

    /** Larger letters, or a narrower window, leave too little to three numbers side by side. */
    @Test
    fun `the numbers are side by side where each has room`() {
        fun side() = Notification.Builder.recoverBuilder(context, posted({ strength(it).copy(kcal = 143) })).style is Notification.MetricStyle
        assertTrue(side())
        RuntimeEnvironment.setFontScale(1.5f)
        assertEquals(false, side())
        RuntimeEnvironment.setFontScale(1f)
        RuntimeEnvironment.setQualifiers("+sw320dp-w320dp")
        assertEquals(false, side())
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
                draw(n.shown(context, opened = true), night, File(out, "$name-$look-aberta.png"))
                draw(n.shown(context, opened = false), night, File(out, "$name-$look-fechada.png"))
            }
        }
    }

    private fun draw(shown: View, night: Boolean, to: File) {
        shown.setBackgroundColor(if (night) Color.rgb(32, 33, 36) else Color.WHITE)
        val picture = Bitmap.createBitmap(shown.width, shown.height, Bitmap.Config.ARGB_8888)
        shown.draw(Canvas(picture))
        to.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
