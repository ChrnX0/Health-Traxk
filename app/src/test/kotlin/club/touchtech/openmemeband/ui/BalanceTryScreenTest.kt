package club.touchtech.openmemeband.ui

import android.content.pm.ActivityInfo
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.features.vibrator
import club.touchtech.openmemeband.health.HomeTestStore
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes.CLOSED
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes.OPEN
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg
import club.touchtech.openmemeband.protocol.hometest.OneLegTry
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.SensorBuilder
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import java.time.Duration
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/** Standing on one leg with the phone in the hand: it says what to do, keeps the time by a thumb on the screen, and leads from one try to the next. */
class BalanceTryScreenTest : RealApp() {
    private val sensors by lazy { shadowOf(app.getSystemService(SensorManager::class.java)) }
    private val accelerometer = SensorBuilder.newBuilder().setType(Sensor.TYPE_ACCELEROMETER).build()

    /** The minutes that a test stands go by in no time: the clock of the screens has to go with them. */
    @Before
    fun clockGoesAlong() {
        val began = System.currentTimeMillis()
        val since = SystemClock.uptimeMillis()
        ScreenClock.millis = { began + SystemClock.uptimeMillis() - since }
    }

    @After
    fun clockOnTheWall() {
        ScreenClock.millis = System::currentTimeMillis
    }

    private fun kept() = HomeTestStore.tries(app)

    /** Tries that were made just before, two minutes apart. */
    private fun made(vararg seconds: Pair<Eyes, Double>) {
        val now = ScreenClock.millis() / 1000
        seconds.forEachIndexed { i, (eyes, held) -> HomeTestStore.save(app, OneLegTry(now - 120L * (seconds.size - i), eyes, Leg.RIGHT, held)) }
    }

    private fun show(height: Int = 2400) {
        open(height = height)
        go(Route.BalanceTest)
        go(Route.BalanceTry)
        assertSees("Teste de equilíbrio")
    }

    private fun pages() = ViewModelProvider(activity)[Navigator::class.java].stack.toList()

    /** So long and no longer: otherwise each frame that is drawn meanwhile would take time of its own. */
    private fun time(ms: Long) {
        ShadowChoreographer.setPaused(true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        ShadowChoreographer.setPaused(false)
    }

    /** Lets time go by until [ms] after the moment [from], however much of it went by already. */
    private fun until(from: Long, ms: Long) = time(ms - (SystemClock.uptimeMillis() - from))

    /** Fingers on the window in front, each with a number, that come and go at moments of their own. */
    private inner class Hand {
        private val view = inFront().first().root as View
        private val down = LinkedHashMap<Int, Offset>()
        private var since = 0L

        fun puts(finger: Int = 0, at: Offset = Offset(view.width / 2f, view.height * 0.7f)) {
            if (down.isEmpty()) since = SystemClock.uptimeMillis()
            down[finger] = at
            send(if (down.size == 1) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_POINTER_DOWN or place(finger))
        }

        /** Until the first one has been there for so long. */
        fun stays(ms: Long) = until(since, ms)

        fun lifts(finger: Int = 0) {
            send(if (down.size == 1) MotionEvent.ACTION_UP else MotionEvent.ACTION_POINTER_UP or place(finger))
            down -= finger
        }

        /** Android gives the touch to somebody else: a call comes in, or it takes the hand for a palm. */
        fun isTakenAway() {
            send(MotionEvent.ACTION_CANCEL)
            down.clear()
        }

        private fun place(finger: Int) = down.keys.indexOf(finger) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT

        private fun send(action: Int) {
            val touches = down.keys.map { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }.toTypedArray()
            val places = down.values.map { at -> MotionEvent.PointerCoords().also { it.x = at.x; it.y = at.y; it.pressure = 1f; it.size = 1f } }.toTypedArray()
            MotionEvent.obtain(since, SystemClock.uptimeMillis(), action, touches.size, touches, places, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0).let {
                view.dispatchTouchEvent(it)
                it.recycle()
            }
        }
    }

    /** One try, with the thumb on the screen for so long. */
    private fun holds(ms: Long, meanwhile: () -> Unit = { time(ms) }) = Hand().run {
        puts()
        meanwhile()
        lifts()
        settle(600)
    }

    private fun begins() {
        tap("Começar")
        assertSees("Encoste o polegar ao tirar o pé do chão")
    }

    @Test
    fun `the thumb on the screen keeps the time for as long as it stays there`() {
        open(height = 2400)
        go(Route.BalanceTest)
        tap("Fazer o teste")
        assertSees("Tentativa 1 de 3 · olhos abertos")
        begins()
        Hand().run {
            puts()
            stays(8_100)
            assertExactly("8")
            assertSees("Solte para parar")
            assertFalse("a hand in passing would end it", sees("Cancelar"))
            stays(23_400)
            lifts()
            settle(600)
        }
        assertSees("23,4 s")
        assertSees("Tentativa 1 de 3 · olhos abertos")
        assertTrue("it is kept: ${kept()}", await { kept().size == 1 })
        val one = kept().single()
        assertEquals(OneLegTry(one.at, OPEN, Leg.RIGHT, 23.4), one)
        assertEquals("the second at which the foot left the floor", 24.0, ScreenClock.millis() / 1000.0 - one.at, 2.5)
        assertEquals(listOf(Route.BalanceTest, Route.BalanceTry), pages())
    }

    @Test
    fun `a touch in passing counts for nothing, and the next one does`() {
        show()
        begins()
        holds(700)
        assertSees("Menos de 1 segundo não conta. Tente de novo.")
        assertSees("Encoste o polegar ao tirar o pé do chão")
        holds(5_000)
        assertSees("5,0 s")
        assertTrue("${kept()}", await { kept().map { it.seconds } == listOf(5.0) })
    }

    @Test
    fun `a thumb that slips and is back at once has not let go, and neither has one while another finger comes and goes`() {
        show()
        begins()
        Hand().run {
            puts(0)
            time(2_000)
            puts(1)
            time(3_000)
            lifts(1)
            time(1_000)
            lifts(0)
            time(200)
            puts(0)
            time(800)
            lifts(0)
            settle(600)
        }
        assertSees("7,0 s")
    }

    @Test
    fun `a touch that Android takes away is no try`() {
        show()
        begins()
        Hand().run {
            puts()
            time(8_000)
            isTakenAway()
            settle(600)
        }
        assertSees("O toque se perdeu. Tente de novo.")
        assertEquals(emptyList<OneLegTry>(), kept())
        holds(3_000)
        assertSees("3,0 s")
    }

    @Test
    fun `after a whole minute the phone shakes and the try is over by itself`() {
        show()
        begins()
        val phone = shadowOf(app.vibrator())
        Hand().run {
            puts()
            settle(60)
            assertTrue("whoever holds it against the chest can't see that it began", phone.isVibrating)
            time(59_800)
            assertFalse(phone.isVibrating)
            time(400)
            assertTrue("and neither that it is over", phone.isVibrating)
            settle(600)
            assertSees("60 s")
            time(5_000)
            lifts()
            settle(600)
        }
        assertSees("Tempo máximo. Nesta parte, não precisa de outra tentativa.")
        assertTrue("${kept()}", await { kept().map { it.seconds } == listOf(60.0) })
        tap("Agora de olhos fechados")
        assertSees("Tentativa 1 de 3 · olhos fechados")
    }

    @Test
    fun `from the second try on it says which is the best, and the next one is a touch away`() {
        show()
        begins()
        holds(10_000)
        assertSees("10,0 s")
        assertFalse(sees("Melhor até agora"))
        tap("Próxima tentativa")
        assertSees("Encoste o polegar ao tirar o pé do chão")
        holds(8_000)
        assertSees("Tentativa 2 de 3 · olhos abertos")
        assertSees("8,0 s")
        assertSees("Melhor até agora: 10,0 s")
    }

    @Test
    fun `for closed eyes it says anew what to do`() {
        made(OPEN to 20.0, OPEN to 25.0)
        show()
        assertSees("Tentativa 3 de 3 · olhos abertos")
        assertSees("Olhe para um ponto na parede, na altura dos olhos.")
        begins()
        holds(12_000)
        assertSees("Melhor até agora: 25,0 s")
        tap("Agora de olhos fechados")
        assertSees("Tentativa 1 de 3 · olhos fechados")
        assertSees("Feche os olhos antes de tirar o pé do chão.")
        begins()
        assertSees("Olhos fechados")
        holds(4_000)
        assertSees("Tentativa 1 de 3 · olhos fechados")
        assertTrue("${kept()}", await { kept().count { it.eyes == CLOSED && it.seconds == 4.0 } == 1 })
        tap("Próxima tentativa")
        assertSees("Encoste o polegar ao tirar o pé do chão")
    }

    @Test
    fun `the last try leads to the result, and Back from there doesn't come here again`() {
        made(OPEN to 20.0, OPEN to 25.0, OPEN to 21.0, CLOSED to 4.0, CLOSED to 5.0)
        show()
        assertSees("Tentativa 3 de 3 · olhos fechados")
        begins()
        holds(6_000)
        assertSees("Melhor até agora: 6,0 s")
        assertFalse(sees("Próxima tentativa"))
        tap("Ver o resultado")
        assertEquals(listOf(Route.BalanceTest), pages())
        assertSees("Teste completo. Dá para fazer outro a partir de")
        go(Route.BalanceTry)
        assertSees("Teste completo. Dá para fazer outro a partir de")
        assertFalse("there is nothing to begin", sees("Começar"))
        tap("Ver o resultado")
        assertEquals(listOf(Route.BalanceTest), pages())
    }

    @Test
    fun `a try that went wrong is deleted on the spot`() {
        made(OPEN to 20.0)
        show()
        begins()
        holds(5_000)
        tap("Excluir esta tentativa")
        assertSees("Excluir a tentativa de 5,0 s?")
        tap("Cancelar")
        assertSees("Tentativa 2 de 3 · olhos abertos")
        tap("Excluir esta tentativa")
        tap("Excluir")
        assertSees("Começar")
        assertSees("Tentativa 2 de 3 · olhos abertos")
        assertEquals(listOf(20.0), kept().map { it.seconds })
    }

    @Test
    fun `another person can tap the time, and is offered again the next time`() {
        show()
        assertSees("ponha o polegar na tela")
        tap("Outra pessoa")
        assertSees("a outra pessoa toca na tela")
        assertGone("ponha o polegar na tela")
        tap("Começar")
        assertSees("Toque quando o pé sair do chão")
        val hand = Hand()
        fun taps() = hand.run {
            puts()
            time(80)
            lifts()
        }
        taps()
        hand.stays(12_100)
        assertExactly("12")
        assertSees("Toque para parar")
        hand.stays(12_500)
        taps()
        settle(600)
        assertSees("12,5 s")
        assertTrue(await { kept().size == 1 })
        assertNull("the phone wasn't with whoever stood", kept().single().sway)
        back()
        go(Route.BalanceTry)
        assertSees("a outra pessoa toca na tela")
    }

    @Test
    fun `the leg goes with the try, and says which foot to lift`() {
        show()
        assertSees("Levante o pé esquerdo")
        tap("Esquerda")
        assertSees("Levante o pé direito")
        begins()
        assertSees("perna esquerda")
        holds(3_000)
        assertTrue("${kept()}", await { kept().singleOrNull()?.leg == Leg.LEFT })
        back()
        go(Route.BalanceTry)
        assertSees("Levante o pé direito")
    }

    @Test
    fun `it measures how the body sways while the phone lies against the chest, and only then`() {
        sensors.addSensor(accelerometer)
        show()
        assertTrue("nobody is standing yet", sensors.listeners.isEmpty())
        begins()
        holds(0) {
            // Fifty times a second, a push to and fro of 0.3 m/s² beside the weight of the phone.
            repeat(10 * 50) { i ->
                time(20)
                val push = (0.3 * sqrt(2.0) * sin(2 * PI * i / 50)).toFloat()
                sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder(accelerometer, floatArrayOf(push, 9.81f, 0f)).setTimestamp(1_000_000_000L * 77 + 20_000_000L * i).build())
            }
        }
        assertSees("10,0 s")
        assertTrue(await { kept().size == 1 })
        assertEquals(0.3, kept().single().sway!!, 0.01)
        assertTrue("it goes on using the battery", sensors.listeners.isEmpty())
    }

    @Test
    fun `without an accelerometer there is the time alone`() {
        show()
        begins()
        holds(10_000)
        assertSees("10,0 s")
        assertTrue(await { kept().size == 1 })
        assertNull(kept().single().sway)
    }

    @Test
    fun `whoever uses a screen reader taps twice for each end`() {
        withScreenReader()
        show()
        assertSees("a outra pessoa toca na tela")
        tap("Começar")
        assertSees("Toque quando o pé sair do chão")
        fun action() = inFront().single { it.config.getOrNull(SemanticsActions.OnClick)?.label in listOf("Começar", "Parar") }.config[SemanticsActions.OnClick]
        assertEquals("Começar", action().label)
        val from = SystemClock.uptimeMillis()
        action().action?.invoke()
        settle(600)
        assertEquals("Parar", action().label)
        until(from, 9_000)
        action().action?.invoke()
        settle(600)
        assertSees("9,0 s")
    }

    @Test
    fun `the time doesn't go on once the app is left`() {
        show()
        tap("Outra pessoa")
        tap("Começar")
        assertSees("Toque quando o pé sair do chão")
        Hand().run {
            puts()
            lifts()
        }
        time(5_000)
        leave()
        time(70_000)
        comeBack()
        assertSees("O toque se perdeu. Tente de novo.")
        assertEquals(emptyList<OneLegTry>(), kept())
    }

    @Test
    fun `Back goes to what to do, and from there to the results`() {
        made(OPEN to 20.0)
        show()
        begins()
        (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        settle(600)
        assertGone("Encoste o polegar ao tirar o pé do chão")
        begins()
        tap("Cancelar")
        assertGone("Encoste o polegar ao tirar o pé do chão")
        assertSees("Tentativa 2 de 3 · olhos abertos")
        back()
        assertEquals(listOf(Route.BalanceTest), pages())
        assertEquals(listOf(20.0), kept().map { it.seconds })
    }

    @Test
    fun `the screen neither goes dark nor turns while somebody stands`() {
        show()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity.requestedOrientation)
        begins()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LOCKED, activity.requestedOrientation)
        val window = ShadowDialog.getLatestDialog().window!!
        assertTrue(window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
        holds(3_000)
        assertSees("3,0 s")
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity.requestedOrientation)
    }

    @Test
    fun `a turned phone keeps what was chosen, and the result in sight`() {
        show()
        tap("Esquerda")
        rotate()
        assertSees("Levante o pé direito")
        begins()
        holds(3_000)
        assertSees("3,0 s")
        rotate()
        assertSees("3,0 s")
        assertSees("Próxima tentativa")
    }

    @Test
    fun `a screen turned on its side in the middle of it is as it was before`() {
        show()
        begins()
        rotate()
        assertSees("Encoste o polegar ao tirar o pé do chão")
        tap("Cancelar")
        assertGone("Encoste o polegar ao tirar o pé do chão")
        assertEquals("it would stay so until the app is closed", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity.requestedOrientation)
    }

    @Test
    fun `what to do is told step by step, and what can be pressed has its name`() {
        show()
        val steps = heard().filter { Regex("\\d, .*").matches(it) }
        assertEquals(steps.toString(), listOf("1", "2", "3", "4", "5", "6"), steps.map { it.substringBefore(",") })
        assertTrue(inFront().any { it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.text == "Faça com segurança" } })
    }
}
