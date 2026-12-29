package club.touchtech.openmemeband.ui

import android.Manifest
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.vibrator
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.HomeTestStore
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.hometest.WalkBody
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import club.touchtech.openmemeband.protocol.hometest.WalkDone.Course
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage
import club.touchtech.openmemeband.protocol.hometest.Walked
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.update.UpdateHold
import club.touchtech.openmemeband.update.holdsUpdate
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLocationManager
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowTextToSpeech

/** The page on which the walk of six minutes is taken: what to do before it, what is still missing, and what whoever walks sees until the result is there. */
class WalkRunScreenTest : RealUse() {
    private val walk get() = app.features.health.walk
    private val state get() = walk.state.value
    private val locations by lazy { app.getSystemService(LocationManager::class.java) }
    private val now get() = System.currentTimeMillis() / 1000
    private var north = 0.0
    private var steps = 4_000

    private fun allowed() = shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun show(height: Int = 4200) {
        open(height = height)
        go(Route.WalkTest)
        go(Route.WalkRun)
        assertSees("Teste de caminhada")
    }

    /**
     * So many [seconds] go by. In each the satellites tell a place that is [speed] metres further on, unless that is null, and the band the pulse and the steps,
     * unless [bpm] is.
     */
    private fun time(seconds: Int, speed: Double? = null, bpm: Int? = null, accuracy: Float = 4f) {
        val from = SystemClock.elapsedRealtime()
        for (second in 1..seconds) {
            // What is drawn meanwhile takes time too, and by the end of a walk that would be half a minute.
            ShadowSystemClock.advanceBy(Duration.ofMillis((from + second * 1_000L - SystemClock.elapsedRealtime()).coerceAtLeast(0)))
            if (speed != null) found(speed, accuracy)
            if (bpm != null) walk.onPulse(RealtimeStats(steps = steps, calories = 300, heartRate = bpm, standingHours = 3))
            DelayClock.giveTime(1_000)
            shadowOf(Looper.getMainLooper()).idle()
        }
        settle(180)
    }

    private fun found(speed: Double, accuracy: Float) {
        north += speed
        if (speed > 0) steps += 2
        shadowOf(locations).simulateLocation(Location(LocationManager.GPS_PROVIDER).apply {
            latitude = -23.5 + north / 111_195.0
            longitude = -46.6
            this.accuracy = accuracy
            this.speed = speed.toFloat()
            // The satellites' own time goes on with the phone's.
            time = 1_798_500_000_000 + SystemClock.elapsedRealtime()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        })
    }

    /** With the phone's place known. */
    private fun ready(bpm: Int? = null) {
        allowed()
        show()
        time(7, speed = 0.0, bpm = bpm)
        assertSees("Pronto, com precisão de 4 m")
    }

    /** By the satellites, and past the countdown. */
    private fun begun(bpm: Int? = null) {
        ready(bpm)
        tap("Começar")
        time(10, speed = 0.0, bpm = bpm)
        assertEquals(Stage.WALKING, state?.stage)
    }

    /** On a measured course of thirty metres, and past the countdown. */
    private fun begunOnCourse() {
        show()
        tap("Percurso medido")
        tap("Começar")
        assertSees("Fique no começo do percurso")
        time(10)
        assertEquals(Stage.WALKING, state?.stage)
    }

    private fun walked(ago: Long, metres: Double, course: Course? = null) {
        val nothing = WalkBody.Told(before = null, end = null, highest = null, drop = null, steps = null)
        HomeTestStore.save(app, WalkDone(now - ago, Walked(metres, List(6) { metres / 6 }, null, null, null, MetricQuality(Grade.GOOD, 300, 98)), nothing, course, null))
    }

    /** By a monitor, so many seconds [ago]. */
    private fun pressure(ago: Long, systolic: Int, diastolic: Int) {
        val at = now - ago
        val store = app.features.health.store
        store.putExternal(listOf(ExternalRow("p$at", "pressure", at, at, null, systolic.toDouble(), diastolic.toDouble(), app = "com.clinic")), 1)
        store.notifyChanged()
    }

    private fun kept() = HomeTestStore.walks(app)

    private fun pages() = ViewModelProvider(activity)[Navigator::class.java].stack.toList()

    private fun button(label: String) = find(label, ::inFront) { SemanticsActions.OnClick in it.config }.config

    private fun enabled(label: String) = SemanticsProperties.Disabled !in button(label)

    private fun assertWaits(why: String) {
        assertSees(why)
        assertFalse("it could begin all the same", enabled("Começar"))
    }

    private fun assertMayBegin() = assertTrue("it can't begin: ${texts().distinct().take(80)}", await { enabled("Começar") })

    /** Android's Back, on the window in front. */
    private fun backOnCover() {
        (ShadowDialog.getShownDialogs().last { it.isShowing } as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        settle(600)
    }

    // ---------------------------------------------------------------- Before it

    @Test
    fun `it says what to do, and begins once the phone knows its place`() {
        allowed()
        open(height = 4200)
        go(Route.WalkTest)
        tap("Fazer o teste")
        assertSees("Descanse 15 minutos antes")
        assertSees("Escolha um caminho plano, reto e aberto, sem ruas para atravessar.")
        assertSees("Ao ouvir “Comece a andar”, ande o mais longe que conseguir em 6 minutos, sem correr.")
        assertSees("O relógio não para: volte a andar assim que conseguir.")
        assertSees("Não faça o teste com febre, dor no peito ou falta de ar em repouso.")
        assertSees("Procurando o sinal…")
        assertWaits("Espere o GPS chegar a 15 m de precisão.")
        time(7, speed = 0.0)
        assertSees("Pronto, com precisão de 4 m")
        assertGone("Espere o GPS chegar a 15 m de precisão.")
        assertMayBegin()
        tap("Começar")
        assertEquals(Stage.COUNTDOWN, state?.stage)
        assertSees("Guarde o celular no bolso")
        assertEquals(listOf(Route.WalkTest, Route.WalkRun), pages())
    }

    @Test
    fun `the location is allowed right there`() {
        show()
        assertSees("Falta permitir a localização")
        assertWaits("Permita a localização para o celular medir a distância.")
        tap("Permitir")
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            shadowOf(activity).lastRequestedPermission.requestedPermissions.toList(),
        )
        answer(true)
        leave()
        comeBack()
        assertSees("Procurando o sinal…")
        time(7, speed = 0.0)
        assertMayBegin()
    }

    @Test
    fun `a rough location isn't enough, and refused for good the exact one is allowed in Android's settings`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        show()
        assertSees("Falta permitir a localização exata")
        touch("Permitir")
        answer(false, after = 20)
        assertEquals("Android didn't even ask", Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(activity).nextStartedActivity.action)
    }

    @Test
    fun `with the phone's own location off it says so, and leads to where it is turned on`() {
        allowed()
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        show()
        assertSees("A localização do celular está desligada")
        assertWaits("Ligue a localização para o celular medir a distância.")
        tap("Ligar")
        assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, shadowOf(activity).nextStartedActivity.action)
        shadowOf(locations).setLocationEnabled(true)
        assertSees("Procurando o sinal…")
    }

    @Test
    @Config(shadows = [PlacelessPhone::class])
    fun `a phone that gives no place is asked again, or done without`() {
        allowed()
        show()
        assertSees("O celular não deu a localização")
        assertWaits("Tente de novo, ou conte as idas num percurso medido.")
        Shadow.extract<PlacelessPhone>(locations).answers = true
        tap("Tentar de novo")
        assertSees("Procurando o sinal…")
        time(7, speed = 0.0)
        assertMayBegin()
    }

    /** Whose location service doesn't take a question until it [answers]. */
    @Implements(LocationManager::class)
    class PlacelessPhone : ShadowLocationManager() {
        var answers = false

        @Implementation
        public override fun requestLocationUpdates(provider: String, minTimeMs: Long, minDistanceM: Float, listener: LocationListener, looper: Looper?) {
            if (!answers) throw IllegalArgumentException("provider \"$provider\" does not exist")
            super.requestLocationUpdates(provider, minTimeMs, minDistanceM, listener, looper)
        }
    }

    @Test
    fun `a place that isn't exact enough says how far off it is, and one that was stays good`() {
        allowed()
        show()
        time(7, speed = 0.0, accuracy = 38.2f)
        assertSees("Precisão de 39 m. Precisa chegar a 15 m: espere em lugar aberto.")
        assertWaits("Espere o GPS chegar a 15 m de precisão.")
        time(2, speed = 0.0)
        assertSees("Procurando o sinal…")
        time(7, speed = 0.0)
        assertMayBegin()
        time(3, speed = 0.0, accuracy = 20f)
        assertSees("Pronto, com precisão de 20 m")
        assertMayBegin()
    }

    @Test
    fun `where no good signal comes a measured course is offered`() {
        allowed()
        show()
        time(40, speed = 0.0, accuracy = 60f)
        assertFalse("it takes a while anywhere", sees("Sem sinal bom aqui"))
        time(25, speed = 0.0, accuracy = 60f)
        assertSees("Sem sinal bom aqui? Você também pode contar as idas num percurso medido.")
        tap("Medir assim")
        assertSees("Marque as duas pontas do percurso, num chão plano e reto. Esteira não serve.")
        assertGone("Sem sinal bom aqui")
        assertMayBegin()
    }

    @Test
    fun `a measured course needs no signal and no permission, only its length`() {
        show()
        tap("Percurso medido")
        assertEquals("the length that the test is made for", "30", typed("Comprimento do percurso, em metros"))
        assertSees("Vá e volte entre as pontas. Toque na tela cada vez que chegar em uma delas. Outra pessoa também pode tocar.")
        assertGone("Falta permitir a localização")
        assertFalse(sees("Escolha um caminho plano, reto e aberto"))
        assertMayBegin()
        assertTrue("nothing is looked for", shadowOf(locations).requestLocationUpdateListeners.isEmpty())
        tap("Começar")
        assertSees("Fique no começo do percurso")
        assertEquals(30.0, state?.lengthM)
    }

    @Test
    fun `a course of another length is typed in, and one of no use says why`() {
        walked(ago = 9 * 86_400, 480.0, Course(12.5, 38))
        show()
        assertEquals("it is measured as the last time", "12,5", typed("Comprimento do percurso, em metros"))
        assertMayBegin()
        retype("Comprimento do percurso, em metros", "8")
        assertSees("O percurso precisa ter de 10 a 400 m.")
        assertWaits("Digite o comprimento do percurso.")
        retype("Comprimento do percurso, em metros", "")
        assertWaits("Digite o comprimento do percurso.")
        retype("Comprimento do percurso, em metros", "17,5")
        assertGone("O percurso precisa ter de 10 a 400 m.")
        assertMayBegin()
        tap("Começar")
        assertEquals(17.5, state?.lengthM)
    }

    private fun retype(label: String, text: String) {
        type(label, text)
        assertEquals(text, typed(label))
    }

    @Test
    fun `measured by the satellites the last time, it is so again, and no longer on trial`() {
        allowed()
        show()
        assertSees("em teste")
        back()
        walked(ago = 9 * 86_400, 612.0)
        go(Route.WalkRun)
        assertSees("Procurando o sinal…")
        assertGone("em teste")
    }

    @Test
    fun `with too high a blood pressure it doesn't begin, until a lower one is measured`() {
        pressure(ago = 7_200, 152, 104)
        ready()
        assertSees("Pressão alta para este teste")
        val said = texts().first { "152/104 mmHg" in it }
        assertTrue(said, Regex("152/104 mmHg, medida (hoje|ontem), \\d\\d:\\d\\d\\. O teste pede até 180/100 mmHg em repouso\\. Descanse e meça de novo\\.").containsMatchIn(said))
        assertWaits("Meça a pressão de novo antes de começar.")
        pressure(ago = 60, 138, 88)
        assertGone("Pressão alta para este teste")
        assertMayBegin()
    }

    @Test
    fun `a very high blood pressure is told as on its own page, and an old one stops nobody`() {
        pressure(ago = 3 * 86_400, 186, 112)
        ready()
        assertMayBegin()
        assertFalse(sees("Pressão muito alta"))
        pressure(ago = 600, 186, 112)
        assertSees("Pressão muito alta")
        assertSees("Descanse 30 minutos num lugar calmo e meça de novo.")
        assertWaits("Meça a pressão de novo antes de começar.")
    }

    @Test
    fun `a heart that beats too fast rests first`() {
        ready(bpm = 128)
        assertSees("128 bpm")
        assertWaits("Seu coração está a 128 bpm. Descanse até ficar em 120 ou menos.")
        time(1, speed = 0.0, bpm = 120)
        assertGone("Seu coração está a")
        assertMayBegin()
    }

    @Test
    fun `it says what the band adds, with it and without`() {
        use()
        band.counters = Counters(4_000, 210, 78, 5)
        go(Route.WalkRun)
        assertSees("78 bpm")
        assertSees("No fim, fique em pé, sem andar, por 1 minuto. É quando o app mede quanto o seu coração desacelera.")
        band.carryAway()
        assertSees("Sem a pulseira, o app mede só a distância")
        assertGone("No fim, fique em pé, sem andar, por 1 minuto")
    }

    @Test
    fun `it doesn't begin in the middle of a workout`() {
        use()
        band.startWorkout(308)
        assertTrue("the app never heard of it", await { app.features.health.workout.value.running })
        go(Route.WalkRun)
        tap("Percurso medido")
        assertSees("Este teste pede 15 minutos de descanso.")
        assertWaits("Termine o treino e descanse antes de começar.")
        band.finishWorkout()
        assertGone("Este teste pede 15 minutos de descanso.")
        assertMayBegin()
    }

    @Test
    fun `a phone that is silent, or has no voice, says how it will be told`() {
        val audio = app.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        show()
        assertSees("O volume de mídia está no zero, e você não ouviria os avisos.")
        tap("Ajustar o volume")
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 6, 0)
        time(2)
        assertGone("O volume de mídia está no zero")
        assertFalse(sees("O celular não tem voz em português"))
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).onInitListener.onInit(TextToSpeech.ERROR)
        assertSees("O celular não tem voz em português. Um bipe longo é para começar, os curtos dizem quantos minutos faltam e três longos são para parar.")
        assertSees("Ao ouvir o bipe longo, ande o mais longe que conseguir em 6 minutos, sem correr.")
        tap("Baixar a voz")
        assertEquals(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA, shadowOf(activity).nextStartedActivity.action)
    }

    @Test
    fun `a battery saver that turns the location off with the screen is told, but not on a course`() {
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        power.setIsPowerSaveMode(true)
        power.setLocationPowerSaveMode(PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF)
        allowed()
        show()
        assertSees("A economia de bateria desliga o GPS quando a tela se apaga.")
        tap("Abrir configurações")
        assertEquals(Settings.ACTION_BATTERY_SAVER_SETTINGS, shadowOf(activity).nextStartedActivity.action)
        tap("Percurso medido")
        assertGone("A economia de bateria desliga o GPS")
        tap("GPS do celular")
        assertSees("A economia de bateria desliga o GPS")
        power.setLocationPowerSaveMode(PowerManager.LOCATION_MODE_FOREGROUND_ONLY)
        time(2)
        assertGone("A economia de bateria desliga o GPS")
    }

    @Test
    fun `the screen turns itself off in the pocket only on a phone that can`() {
        show()
        assertSees("Toque em “Começar”, apague a tela e guarde o celular no bolso.")
        assertFalse(sees("A tela se apaga sozinha"))
    }

    // ---------------------------------------------------------------- While it goes on

    @Test
    fun `whoever thinks better of it in the countdown is back where it began`() {
        ready()
        tap("Começar")
        assertSees("Guarde o celular no bolso")
        assertSees("Espere o aviso para começar a andar")
        time(4, speed = 0.0)
        tap("Cancelar")
        assertGone("Guarde o celular no bolso")
        assertEquals(Stage.LOOKING, state?.stage)
        time(7, speed = 0.0)
        assertMayBegin()
        tap("Começar")
        assertSees("Guarde o celular no bolso")
        backOnCover()
        assertGone("Guarde o celular no bolso")
        assertEquals(listOf(Route.WalkTest, Route.WalkRun), pages())
        assertEquals(emptyList<WalkDone>(), kept())
    }

    @Test
    fun `whoever walks sees how far, for how much longer, and the pulse`() {
        begun(bpm = 84)
        assertSees("Ande o mais longe que conseguir, sem correr")
        time(60, speed = 1.5, bpm = 112)
        assertExactly("${state?.metres} metros")
        assertEquals("a minute of it", 90.0, state!!.metres!!.toDouble(), 3.0)
        assertExactly("112 bpm")
        val left = (state!!.until!! - SystemClock.elapsedRealtime()) / 1000.0
        val told = texts().firstNotNullOf { Regex("Tempo restante: (\\d):(\\d\\d)").find(it) }.destructured.let { (m, s) -> m.toInt() * 60 + s.toInt() }
        assertEquals(left, told.toDouble(), 1.5)
        assertEquals("of six minutes one is over", 300.0, told.toDouble(), 5.0)
        time(8, speed = 0.0, bpm = 104)
        assertSees("Volte a andar assim que conseguir")
        assertSees("O relógio não para")
        time(6, speed = 1.5, bpm = 108)
        assertGone("Volte a andar assim que conseguir")
    }

    @Test
    fun `nobody ends it by one touch`() {
        begun()
        time(20, speed = 1.5)
        tap("Parar")
        assertSees("Parar a caminhada? O que foi medido até aqui não fica guardado.")
        tap("Continuar andando")
        assertGone("Parar a caminhada?")
        assertEquals(Stage.WALKING, state?.stage)
        backOnCover()
        assertSees("Parar a caminhada?")
        tap("Parar")
        assertGone("Ande o mais longe que conseguir")
        assertSees("Escolha um caminho plano")
        assertEquals("the next one can be prepared", Stage.LOOKING, state?.stage)
        time(380)
        assertEquals(emptyList<WalkDone>(), kept())
    }

    @Test
    fun `the question goes away as the walk ends by itself`() {
        begun(bpm = 90)
        time(350, speed = 1.5, bpm = 118)
        tap("Parar")
        assertSees("Parar a caminhada?")
        time(12, speed = 0.0, bpm = 116)
        assertGone("Parar a caminhada?")
        assertSees("Fique em pé, sem andar")
    }

    @Test
    fun `an update waits while a walk is under way, which closing the app would lose`() {
        assertNull(app.features.holdsUpdate())
        begun(bpm = 84)
        assertEquals(UpdateHold.WALK, app.features.holdsUpdate())
        time(362, speed = 1.5, bpm = 118)
        assertEquals("the minute of standing still is part of it", UpdateHold.WALK, app.features.holdsUpdate())
    }

    @Test
    fun `after the end the heart is told to slow down, and the result opens`() {
        begun(bpm = 84)
        time(362, speed = 1.5, bpm = 118)
        assertSees("Fique em pé, sem andar")
        assertSees("O app está medindo quanto o seu coração desacelera em 1 minuto")
        assertFalse("it is over", sees("Parar"))
        // A beat less every few seconds, as a heart does: a number that never changes would be taken for an old one.
        for (second in 1..70) time(1, speed = 0.0, bpm = maxOf(96, 118 - second * 22 / 55))
        assertSees("Último teste")
        assertEquals("Back from there doesn't come here again", listOf(Route.WalkTest), pages())
        // Where the minute falls among these seconds depends on how long the countdown took here, so the drop is held to a range.
        assertTrue("${kept()}", await { kept().single().body.drop.let { it != null && it.exact && it.bpm in 14..22 } })
        assertNull("its notification has nothing new to say", state)
    }

    @Test
    fun `whoever doesn't want to stand still goes on to the result`() {
        begun(bpm = 84)
        time(362, speed = 1.5, bpm = 118)
        tap("Pular")
        time(4)
        assertSees("Último teste")
        assertEquals(listOf(Route.WalkTest), pages())
        assertNull(kept().single().body.drop)
    }

    @Test
    fun `taken out of the pocket once it is over, it shows the result`() {
        begun(bpm = 84)
        time(5, speed = 1.5, bpm = 100)
        leave()
        time(357, speed = 1.5, bpm = 118)
        time(70, speed = 0.0, bpm = 96)
        assertEquals("nobody saw it", 1, kept().size)
        comeBack()
        assertSees("Último teste")
        assertEquals(listOf(Route.WalkTest), pages())
        assertNull(state)
    }

    @Test
    fun `where the signal failed it says so, and another one can begin`() {
        begun()
        time(5, speed = 1.5)
        time(375)
        assertSees("Distância não medida")
        assertSees("O sinal de satélite falhou na caminhada. Tente num lugar mais aberto, ou conte as idas num percurso medido.")
        assertSees("Escolha um caminho plano")
        assertEquals(emptyList<WalkDone>(), kept())
        time(7, speed = 0.0)
        tap("Começar")
        tap("Cancelar")
        assertFalse("that was another one", sees("Distância não medida"))
    }

    // ---------------------------------------------------------------- On a measured course

    private fun area() = find("Toque na tela ao chegar em cada ponta", ::inFront) { SemanticsActions.OnClick in it.config }

    /** A finger anywhere on the screen, as somebody at one of its ends taps. */
    private fun tapped() = finger(area(), 0f)

    private fun state(n: SemanticsNode) = n.config[SemanticsProperties.StateDescription].replace('\u00A0', ' ')

    /** What the button that the course is tells of itself, and the metres of it. Between two taps those go on by the pace so far, by one more length at the most. */
    private fun assertCourse(lengths: String, atLeast: Int?) {
        assertTrue("$lengths: ${state(area())}", await { state(area()) == lengths })
        val metres = state?.metres
        if (atLeast == null) assertNull(metres) else assertTrue("$metres", metres in atLeast..atLeast + 30)
        assertExactly(metres?.toString() ?: "— sem dados")
        assertExactly("metros")
    }

    @Test
    fun `each end of the course is a tap anywhere, and one too soon doesn't count`() {
        begunOnCourse()
        assertCourse("0 idas", null)
        val phone = shadowOf(app.vibrator())
        time(20)
        assertFalse(phone.isVibrating)
        area().config[SemanticsActions.OnClick].action!!()
        assertTrue("whoever walks doesn't look", phone.isVibrating)
        settle(600)
        assertCourse("1 ida", 30)
        tapped()
        assertSees("Cedo demais para outra ida: esse toque não contou")
        assertEquals("said too", "Cedo demais para outra ida: esse toque não contou", state(area()))
        assertEquals(1, state?.lengths)
        time(20)
        tapped()
        assertCourse("2 idas", 60)
        assertGone("Cedo demais para outra ida")
        tap("Desfazer")
        assertCourse("1 ida", 30)
    }

    @Test
    fun `there is nothing to undo before the first tap`() {
        begunOnCourse()
        assertFalse(sees("Desfazer"))
    }

    /** Up and down the course until the time is over, twenty seconds each time, but for the [missed] ones that nobody tapped. */
    private fun wholeCourse(vararg missed: Int) {
        for (length in 1..17) {
            time(20)
            if (length !in missed) assertTrue("length $length", walk.turn())
        }
        time(26)
        assertEquals(Stage.OVER, state?.stage)
    }

    @Test
    fun `a length that took as long as two is asked about, and a missed tap put in`() {
        begunOnCourse()
        wholeCourse(6)
        assertSees("A ida 6 demorou bem mais que as outras")
        assertSees("Faltou um toque, ou você parou para descansar?")
        val before = kept().single()
        tap("Faltou um toque")
        assertSees("Último teste")
        assertEquals(listOf(Route.WalkTest), pages())
        assertTrue("${kept()}", await { kept().single().course == Course(30.0, before.course!!.lengths + 1) })
    }

    @Test
    fun `a rest on the course changes nothing, and neither does going on without an answer`() {
        begunOnCourse()
        wholeCourse(6)
        val before = kept().single()
        tap("Parei para descansar")
        assertSees("Último teste")
        assertEquals(Grade.FAIR, before.walked.quality.grade)
        val sure = before.copy(walked = before.walked.copy(quality = before.walked.quality.copy(grade = Grade.GOOD)))
        assertTrue("as far as before, and no longer in doubt: ${kept()}", await { kept().single() == sure })
        go(Route.WalkRun)
        assertMayBegin()
        tap("Começar")
        time(10)
        wholeCourse(9)
        assertSees("A ida 9 demorou bem mais que as outras")
        backOnCover()
        assertSees("Último teste")
        assertEquals(listOf(Route.WalkTest), pages())
        assertEquals("nobody said how it was", listOf(Grade.GOOD, Grade.FAIR), kept().sortedBy { it.at }.map { it.walked.quality.grade })
        assertSees("Fazer o teste")
        assertNull(state)
    }

    @Test
    fun `a course without any tap was not measured`() {
        begunOnCourse()
        time(370)
        assertSees("Distância não medida")
        assertSees("Nenhum toque foi contado. Toque na tela cada vez que chegar em uma das pontas.")
        assertMayBegin()
    }

    // ---------------------------------------------------------------- The page itself

    @Test
    fun `it opens where the walk is, and stays there as the phone turns`() {
        open(height = 4200)
        walk.look(30.0)
        walk.begin()
        time(40)
        assertTrue(walk.turn())
        go(Route.WalkTest)
        tap("Voltar à caminhada")
        assertCourse("1 ida", 30)
        rotate()
        assertCourse("1 ida", 30)
        assertEquals(Stage.WALKING, state?.stage)
    }

    @Test
    fun `the screen stays on only for whoever taps it`() {
        fun staysOn() = ShadowDialog.getLatestDialog().window!!.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
        begunOnCourse()
        assertTrue(staysOn())
        tap("Parar")
        tap("Parar")
        allowed()
        leave()
        comeBack()
        tap("GPS do celular")
        time(7, speed = 0.0)
        tap("Começar")
        assertFalse("in a pocket it would press buttons by itself", staysOn())
    }

    @Test
    fun `whoever leaves the page before it begins leaves nothing on`() {
        ready()
        back()
        assertGone("Escolha um caminho plano")
        assertNull(state)
        assertTrue("the satellites are let go", await { shadowOf(locations).requestLocationUpdateListeners.isEmpty() })
        go(Route.WalkRun)
        assertEquals(Stage.LOOKING, state?.stage)
        leave()
        assertNull(state)
        comeBack()
        assertEquals(Stage.LOOKING, state?.stage)
    }

    @Test
    fun `with a screen reader the course is one button that says what it does`() {
        begunOnCourse()
        assertEquals("contar uma ida", area().config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals("0 idas", state(area()))
        assertTrue(texts().first { "Toque na tela ao chegar" in it }, "Tempo restante" in texts().first { "Toque na tela ao chegar" in it })
    }
}
