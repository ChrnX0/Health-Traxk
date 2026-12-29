package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.SensorProfileSwitch
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.SensorProfile
import club.touchtech.openmemeband.protocol.features.SensorProfiles
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A sensor profile changes three settings of the band in one tap, so it waits until the band has told what it has in each. */
class SensorProfilesTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    /** Connected, with the heart rate and the stress told, and the oxygen lost on the way: the app asks for it again 5 seconds later. */
    private fun connectWithoutOxygen() {
        measureNoOxygen()
        band.deafTo += "8/8"
        open(width = 384)
        band.connect()
        assertTrue("${told()}", await { SettingKind.HEART_RATE in told() && SettingKind.STRESS in told() })
        settle(600)
    }

    private fun connect() {
        open(width = 384)
        band.connect()
        // What is still unknown is worked out from what was told, a moment after it, and until then no profile is changed.
        val all = await { told().containsAll(SensorProfiles.kinds) && app.features.bandSettings.unknown.value.none { it in SensorProfiles.kinds } }
        assertTrue("${told()}", all)
    }

    private fun told() = app.features.bandSettings.values.value.keys

    /** Opens the sheet with what the [nth] profile of the page changes. */
    private fun look(nth: Int) {
        val ready = await { canUse().getOrNull(nth) == true }
        assertTrue("${canUse()}", ready)
        buttons()[nth].config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
    }

    private fun use(nth: Int) {
        look(nth)
        tap("Enviar à pulseira")
    }

    private fun goBackToMine() {
        tap("Voltar aos meus ajustes")
        tap("Enviar à pulseira")
    }

    /** Every minute with "Treino", every 30 with "Autonomia". */
    private fun minutes() = Message(band.heartRate.value).int(2)

    private fun stress() = Message(band.stress.value).int(1)

    /** The person does it by hand, on the page of the stress. */
    private fun switchOffTheStress() {
        assertTrue(app.features.bandSettings.change(SettingKind.STRESS) { StressSettings.read(it).copy(allDay = false).applyTo(it) })
        assertTrue("${stress()}", await { stress() == 0 })
    }

    private fun measureHeartEvery30() {
        band.heartRate.value = Fields().bool(1, false).int(2, 30).bool(3, false).int(4, 120).encode()
    }

    /** By hand, in the app. */
    private fun chooseEvery30() {
        assertTrue(app.features.bandSettings.change(SettingKind.HEART_RATE) { HeartRateSettings.read(it).copy(intervalMinutes = 30).applyTo(it) })
        val known = await { minutes() == 30 && app.features.bandSettings.values.value[SettingKind.HEART_RATE]?.let { HeartRateSettings.read(it).intervalMinutes } == 30 }
        assertTrue("${minutes()}", known)
    }

    /** 2 all day, 0 never. */
    private fun oxygen() = Message(band.spo2.value).int(2)

    private fun measureNoOxygen() {
        band.spo2.value = Fields().bool(1, true).int(2, 0).int(3, 0).message(4, Fields().bool(1, false).int(2, 90)).encode()
    }

    private val notAll get() = message(R.string.traxk_sensor_failed)
    private val refused get() = message(R.string.traxk_sensor_refused)

    /** As the app's short message says it: which part of the app it is about, then [text]. */
    private fun message(text: Int) = "Perfis de sensores: " + activity.getString(text).replaceFirstChar(Char::lowercase)

    private fun buttons(): List<SemanticsNode> = nodes().filter { words(it) in listOf("Ver mudanças", "Em uso") }

    private fun canUse() = buttons().map { !it.config.contains(SemanticsProperties.Disabled) }

    @Test
    fun `a profile is offered only when the band has told all that it changes`() {
        connectWithoutOxygen()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        assertSees("Consultando a pulseira")
        assertEquals(listOf(false, false, false), canUse())
        band.deafTo -= "8/8"
        assertTrue("${canUse()}", await { canUse() == listOf(true, true, true) })
        assertGone("Consultando a pulseira")
        buttons().first().config[SemanticsActions.OnClick].action?.invoke()
        assertSees("Desativado → Dia todo")
    }

    @Test
    fun `a band without one of the settings can still use a profile`() {
        band.deafTo += "8/14"
        open(width = 384)
        band.connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        assertTrue("${told()}", await { SettingKind.SPO2 in told() })
        assertTrue("it never tells its stress", await { true in canUse() })
        assertFalse(SettingKind.STRESS in told())
    }

    @Test
    fun `a mode offers to change the measuring only when all of it is known`() {
        connectWithoutOxygen()
        go(Route.LifeModes)
        assertSees("Neste período")
        assertFalse(sees("Mudar a medição"))
        band.deafTo -= "8/8"
        assertSees("Mudar a medição")
    }

    @Test
    fun `a profile that the band refuses is told, and changed nothing`() {
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        band.writes = Answers.NO
        use(TRAINING)
        assertSees(refused)
        assertGone("Seus ajustes")
        assertEquals(10, minutes())
        go(Route.LifeModes)
        assertSees("Mudar a medição")
    }

    /** It says yes, and stays as it was: only reading it back shows that. */
    @Test
    fun `a profile that the band only says yes to is told too`() {
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        band.writes = Answers.YES_BUT_KEEPS
        use(TRAINING)
        assertSees(refused)
        assertGone("Seus ajustes")
        assertEquals(10, minutes())
    }

    /** One profile is on, and the next one isn't taken: the one that is on is still the one to go back from. */
    @Test
    fun `a refused profile leaves the one before it as it was`() {
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        use(ENDURANCE)
        assertSees("antes do perfil “Autonomia”")
        val on = await { minutes() == 30 && stress() == 0 }
        assertTrue("${minutes()} ${stress()}", on)
        band.writes = Answers.NO
        use(TRAINING)
        assertSees(refused)
        assertSees("antes do perfil “Autonomia”")
        band.writes = Answers.YES
        goBackToMine()
        assertGone("Seus ajustes")
        assertEquals(10, minutes())
        assertEquals(1, stress())
    }

    /** With "Autonomia" the band stopped measuring the stress, and "Sono" says nothing of it: it would stay off without a word. */
    @Test
    fun `a profile after another one leaves nothing of the first on the band`() {
        measureHeartEvery30()
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        use(ENDURANCE)
        val first = await { oxygen() == 0 && stress() == 0 }
        assertTrue("${oxygen()} ${stress()}", first)
        assertSees("antes do perfil “Autonomia”")
        look(SLEEP)
        assertUnder("Estresse", "Desativado → Ativado")
        tap("Enviar à pulseira")
        assertSees("antes do perfil “Sono”")
        val second = await { minutes() == 10 && stress() == 1 }
        assertTrue("${minutes()} ${stress()}", second)
        assertTrue("${canUse()}", await { canUse() == listOf(false, true, true) })
    }

    /** "Sono" says nothing of the stress, so that isn't its to put back. */
    @Test
    fun `what a profile never changed stays as the person has left it since`() {
        measureHeartEvery30()
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        use(SLEEP)
        assertSees("antes do perfil “Sono”")
        assertTrue("${minutes()}", await { minutes() == 10 })
        switchOffTheStress()
        goBackToMine()
        assertGone("Seus ajustes")
        assertEquals(30, minutes())
        assertEquals("the person had switched it off", 0, stress())
    }

    @Test
    fun `nor when the band has taken only a part of the profile`() {
        measureHeartEvery30()
        measureNoOxygen()
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        band.refuses += "8/9"
        use(SLEEP)
        assertSees(notAll)
        assertEquals(10, minutes())
        switchOffTheStress()
        goBackToMine()
        assertGone("Seus ajustes")
        assertEquals(30, minutes())
        assertEquals("the person had switched it off", 0, stress())
    }

    /** "Sono" has switched on again the stress that "Autonomia" had switched off. From then on it is the person's. */
    @Test
    fun `what the next profile has put back stays as the person has left it since`() {
        measureHeartEvery30()
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        use(ENDURANCE)
        assertSees("antes do perfil “Autonomia”")
        val first = await { oxygen() == 0 && stress() == 0 }
        assertTrue("${oxygen()} ${stress()}", first)
        use(SLEEP)
        assertSees("antes do perfil “Sono”")
        // Until it has read back what the band has, the app isn't done.
        val second = await { minutes() == 10 && stress() == 1 && !app.features.sensorProfiles.writing.value }
        assertTrue("${minutes()} ${stress()}", second)
        switchOffTheStress()
        goBackToMine()
        assertGone("Seus ajustes")
        assertEquals("the person had switched it off", 0, stress())
    }

    /** The heart was measured every 10 minutes before "Sono", so there is only the oxygen to put back. */
    @Test
    fun `what a profile found as it wants it stays as the person has left it since`() {
        measureNoOxygen()
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        use(SLEEP)
        assertSees("antes do perfil “Sono”")
        val used = await { oxygen() == 2 && !app.features.sensorProfiles.writing.value }
        assertTrue("${oxygen()}", used)
        chooseEvery30()
        goBackToMine()
        assertGone("Seus ajustes")
        assertEquals(0, oxygen())
        assertEquals("the person had chosen it", 30, minutes())
    }

    /** The band never said how it took "Sono", so there may be something to put back. That is the oxygen, and nothing else. */
    @Test
    fun `nor does a profile that got no answer undo what it had nothing to change in`() {
        measureNoOxygen()
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        band.writes = Answers.SILENCE
        band.reads = Answers.SILENCE
        use(SLEEP)
        assertSees(notAll)
        assertSees("Seus ajustes")
        band.writes = Answers.YES
        band.reads = Answers.YES
        chooseEvery30()
        goBackToMine()
        assertGone("Seus ajustes")
        assertEquals("the person had chosen it", 30, minutes())
    }

    /** The band came as "Sono" wants it. Once that follows "Autonomia", it is as the person had it. */
    @Test
    fun `a profile that brings back all there was leaves nothing to go back to`() {
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        use(ENDURANCE)
        assertSees("antes do perfil “Autonomia”")
        val first = await { minutes() == 30 && stress() == 0 && !app.features.sensorProfiles.writing.value }
        assertTrue("${minutes()} ${stress()}", first)
        use(SLEEP)
        val second = await { minutes() == 10 && stress() == 1 && !app.features.sensorProfiles.writing.value }
        assertTrue("${minutes()} ${stress()}", second)
        assertGone("Seus ajustes")
        go(Route.LifeModes)
        assertSees("Mudar a medição")
    }

    @Test
    fun `a profile that the band refuses is told also after the page was left`() {
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        band.writes = Answers.NO
        use(TRAINING)
        back()
        assertSees(refused)
    }

    /** The band may have taken it all and only its answer got lost. */
    @Test
    fun `a profile that got no answer is told, and can be undone`() {
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        band.writes = Answers.SILENCE
        band.reads = Answers.SILENCE
        use(ENDURANCE)
        assertSees(notAll)
        assertSees("Seus ajustes")
        band.writes = Answers.YES
        band.reads = Answers.YES
        goBackToMine()
        assertGone("Seus ajustes")
        assertEquals(10, minutes())
    }

    @Test
    fun `a profile that the link cut in the middle is told, and can be undone`() {
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        band.answerMs = 1_500
        use(ENDURANCE)
        val begun = await { minutes() == 30 }
        assertTrue("${minutes()}", begun)
        band.disconnect()
        assertSees(notAll)
        assertEquals("the rest never went out", 1, stress())
        band.answerMs = 40
        band.connect()
        assertSees("Seus ajustes")
        goBackToMine()
        assertGone("Seus ajustes")
        assertEquals(10, minutes())
    }

    /** The band says yes to the heart rate and the stress, and no to the oxygen. */
    @Test
    fun `a profile that the band takes in part is told, and can be undone`() {
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        band.refuses += "8/9"
        use(ENDURANCE)
        assertSees(notAll)
        assertEquals(30, minutes())
        assertEquals(0, stress())
        assertSees("Seus ajustes")
        goBackToMine()
        assertGone("Seus ajustes")
        assertEquals(10, minutes())
        assertEquals(1, stress())
    }

    @Test
    fun `the settings of before stay kept while the band refuses to go back to them`() {
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        use(ENDURANCE)
        val used = await { minutes() == 30 && stress() == 0 && "Em uso" in texts() }
        assertTrue("${minutes()} ${stress()} ${texts()}", used)
        assertSees("Seus ajustes")
        band.writes = Answers.NO
        goBackToMine()
        assertSees(notAll)
        assertSees("Seus ajustes")
        band.writes = Answers.YES
        goBackToMine()
        assertGone("Seus ajustes")
        assertEquals(10, minutes())
        assertEquals(1, stress())
    }

    /** The link came back with the sheet still open. What would go out then is nothing, and the app would call that a refusal. */
    @Test
    fun `a profile isn't sent before the band has told its settings again`() {
        connect()
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        look(TRAINING)
        band.disconnect()
        assertTrue("still what it told before: ${told()}", await { told().isEmpty() })
        band.deafTo += "8/8"
        band.connect()
        assertTrue("${told()}", await { SettingKind.HEART_RATE in told() && SettingKind.STRESS in told() })
        settle(600)
        assertFalse("${told()}", SettingKind.SPO2 in told())
        assertTrue("it can be sent", SemanticsProperties.Disabled in find("Enviar à pulseira") { SemanticsActions.OnClick in it.config }.config)
        band.deafTo -= "8/8"
        tap("Enviar à pulseira")
        assertTrue("${minutes()}", await { minutes() == 1 })
    }

    @Test
    fun `one change goes out at a time`() {
        connect()
        band.answerMs = 1_000
        val first = app.features.sensorProfiles.apply(SensorProfile.ENDURANCE)
        assertNull(app.features.sensorProfiles.apply(SensorProfile.TRAINING))
        assertNull(app.features.sensorProfiles.restore())
        assertEquals(SensorProfileSwitch.End.DONE, runBlocking { first?.await() })
        assertEquals(30, minutes())
    }

    @Test
    fun `half of a profile is never sent`() {
        connectWithoutOxygen()
        val end = runBlocking { app.features.sensorProfiles.apply(SensorProfile.ENDURANCE)?.await() }
        assertEquals(SensorProfileSwitch.End.NOTHING, end)
        assertEquals(10, Message(band.heartRate.value).int(2))
        assertFalse("8/11" in band.commands)
    }

    private companion object {
        /** Their places on the page. */
        const val SLEEP = 0
        const val TRAINING = 1
        const val ENDURANCE = 2
    }
}
