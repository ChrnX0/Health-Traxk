package club.touchtech.openmemeband.service

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.graphics.Paint
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.PhoneGps
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import club.touchtech.openmemeband.ui.cutTexts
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

/** Robolectric's Android 17 needs Java 21; on an older one the test is skipped instead of failing. */
class Android17Runner(test: Class<*>) : Runner() {
    private val real: Runner? = if (System.getProperty("java.specification.version")!!.toDouble() >= 21) RobolectricTestRunner(test) else null
    private val skipped = Description.createTestDescription(test, "needs Java 21")

    override fun getDescription(): Description = real?.description ?: skipped
    override fun run(notifier: RunNotifier) = real?.run(notifier) ?: notifier.fireTestIgnored(skipped)
}

/** The workout notification in each of its states, posted by the app. */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class PostedWorkout : NoticeInEveryState() {
    @Before
    fun allow() = shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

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

    override fun everyState() = states.mapValues { (_, state) -> posted(state.first, state.second) }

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

/** As Android 17 lays it out: numbers side by side, and fit to be a live update. */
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
    fun photos() = photograph()
}
