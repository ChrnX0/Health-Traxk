package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/**
 * The check for an irregular heart rhythm of a Band 10, which takes it from the phone and never says whether it is on: what shows is the
 * last choice made here, and that it is one.
 */
class IrregularRhythmSettingTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    private fun start(model: String = SimulatedBand.BAND_10) {
        open(width = 384)
        band.connect(model = model)
        settle(1500)
    }

    private fun openPage(model: String = SimulatedBand.BAND_10) {
        start(model)
        go(Route.SettingsSub(SettingsPage.HEART_RATE))
        assertSees("Alertar sobre frequência alta")
    }

    private fun measured() {
        tap("Controle")
        tap("O que ela mede")
    }

    /** Its other heart rate settings, all of them other than those it comes with. */
    private fun heart() = Fields().bool(1, false).int(2, 10).bool(3, true).int(4, 130).message(8, Fields().bool(1, true).int(2, 45))

    /** 1 once the band checks, 2 once it was told not to. */
    private fun checks() = Message(band.heartRate.inUse).int(10)

    private fun asked() = band.commands.count { it == "8/11" }

    private fun switch(): SemanticsNode = find(CHECK) { it.config.contains(SemanticsProperties.ToggleableState) }

    private fun flipIt() {
        switch().config[SemanticsActions.OnClick].action!!()
        settle(600)
    }

    private fun isOn() = switch().config[SemanticsProperties.ToggleableState] == ToggleableState.On

    private fun canChange() = !switch().config.contains(SemanticsProperties.Disabled)

    private fun row() = texts().firstOrNull { it.startsWith("$CHECK ") }.orEmpty()

    private fun assertRow(says: String) = assertTrue("no '$says' in '${row()}': ${texts().distinct().take(60)}", await { says in row() })

    @Test
    fun `off until it is turned on, and then the band checks and keeps the rest as it was`() {
        band.heartRate.value = heart().encode()
        openPage()
        assertSees(CHECK)
        assertFalse(isOn())
        assertSees(SEAL)
        assertFalse("nothing was sent yet", sees("Enviado") || sees("enviado"))
        assertEquals("the page alone changes nothing", 0, asked())
        flipIt()
        assertSees(TAKEN)
        assertEquals(1, checks())
        assertTrue(isOn())
        assertTrue("its yes is no proof", sees(SEAL))
        assertEquals(heart().int(10, 1).encode().toList(), band.heartRate.inUse.toList())
        flipIt()
        assertTrue("${checks()}", await { checks() == 2 })
        assertFalse(isOn())
        assertSees(TAKEN)
        assertNull("it may notify already", shadowOf(activity).lastRequestedPermission)
    }

    @Test
    fun `it says what comes of it and what it costs, and the rest to who asks`() {
        openPage()
        assertSees("O app avisa no celular e na pulseira depois de sincronizar. Gasta mais bateria. Não é um diagnóstico.")
        assertFalse(sees("a cada minuto"))
        explain("Ritmo irregular", label = "Como funciona")
        assertSees("uns 2 minutos sem movimento")
        assertSees("mede a frequência cardíaca a cada minuto")
        assertSees("não avisa sozinha")
        assertSees("No horário silencioso, o aviso fica só no celular, sem som.")
        assertSees("A pulseira não informa se a verificação está ligada")
        assertSees("Um dia sem aviso não quer dizer que o ritmo esteve normal")
    }

    @Test
    fun `turned down, it goes back to what it was`() {
        openPage()
        assertSees(CHECK)
        band.writes = Answers.NO
        flipIt()
        assertSees("A pulseira recusou")
        assertFalse(isOn())
        assertNull(checks())
        settle(1_000)
        assertFalse("told beside the switch, and not over it as well", sees("manteve o valor anterior"))
    }

    @Test
    fun `with no answer it goes again at the next connection`() {
        openPage()
        assertSees(CHECK)
        band.writes = Answers.SILENCE
        flipIt()
        assertSees("sem resposta. Vai de novo na próxima conexão")
        assertTrue("still the last choice", isOn())
        assertNull(checks())
        back()
        measured()
        assertRow("sem resposta. Vai de novo na próxima conexão")
        band.disconnect()
        settle(600)
        band.writes = Answers.YES
        band.connect()
        assertRow(TAKEN)
        assertEquals(1, checks())
        assertTrue(isOn())
    }

    @Test
    fun `out of reach it shows the last choice, and can't be changed`() {
        openPage()
        assertTrue(canChange())
        flipIt()
        assertSees(TAKEN)
        band.disconnect()
        assertTrue(await { !canChange() })
        assertTrue(isOn())
        assertTrue(sees(TAKEN))
        // The app closed, and opened again far from the band.
        dropScreen()
        open(width = 384)
        go(Route.SettingsSub(SettingsPage.HEART_RATE))
        assertSees(CHECK)
        assertTrue(isOn())
        assertFalse(canChange())
        back()
        measured()
        assertRow("Ativado")
        assertFalse(row(), nodes().any { CHECK in words(it) && it.config.contains(SemanticsProperties.ToggleableState) })
    }

    @Test
    fun `a band that says whether it is on has one switch, among its alerts`() {
        band.heartRate.value = heart().int(10, 2).encode()
        openPage(TELLS_ALL)
        assertSees(CHECK)
        assertFalse(isOn())
        assertEquals(1, nodes().count { CHECK in words(it) && it.config.contains(SemanticsProperties.ToggleableState) })
        assertFalse(sees("Como funciona"))
        flipIt()
        assertSees("Confirmado pela pulseira")
        assertEquals(1, checks())
    }

    @Test
    fun `another band that says nothing about it isn't said to have it`() {
        openPage(SimulatedBand.ANOTHER)
        settle(1_000)
        assertFalse(sees(CHECK))
        assertFalse(sees("Ritmo irregular"))
    }

    @Test
    fun `Controle has it too, and doesn't say off for what nobody knows`() {
        start()
        measured()
        assertRow("Nunca ligado por este app")
        assertTrue(row(), SEAL in row())
        assertFalse(row(), "Desativado" in row() || "enviado" in row())
        assertFalse(isOn())
        flipIt()
        assertRow("Ativado")
        assertRow(TAKEN)
        assertFalse(row(), "Nunca" in row())
        assertTrue(isOn())
        assertEquals(1, checks())
        flipIt()
        assertRow("Desativado")
        tap("$CHECK ")
        assertSees("Gasta mais bateria")
    }

    @Test
    fun `the search has it once, by another name too`() {
        start()
        tap("Controle")
        type("Buscar qualquer ajuste", "arritmia")
        assertRow("Nunca ligado por este app")
        assertEquals(1, texts().distinct().count { it.startsWith(CHECK) && it != CHECK })
    }

    @Test
    fun `the search says that another band doesn't offer it`() {
        start(SimulatedBand.ANOTHER)
        tap("Controle")
        type("Buscar qualquer ajuste", "arritmia")
        assertSees("não ofereceu este ajuste")
        assertFalse(sees("Nunca ligado"))
    }

    @Test
    fun `it is in the history as what it is, and can be undone`() {
        openPage()
        assertSees(CHECK)
        app.features.settingMemory.clearChanges()
        flipIt()
        assertSees(TAKEN)
        go(Route.ControlHistory)
        assertSees("Desativado → Ativado")
        assertTrue("${texts()}", texts().any { it == CHECK })
        assertTrue("the band never confirmed it", sees(TAKEN) && !sees("Confirmado"))
        tap("Desfazer")
        assertSees("Ativado → Desativado")
        assertTrue("${checks()}", await { checks() == 2 })
        assertTrue("only the last one", await { undos() == 1 })
        band.disconnect()
        assertSees("Conecte a pulseira para desfazer")
        assertTrue("it can still be undone", await { undos() == 0 })
    }

    private fun undos() = nodes().count { words(it) == "Desfazer" }

    @Test
    fun `how it ended is told after the page is closed, by its name`() {
        openPage()
        assertSees(CHECK)
        band.answerMs = 600
        band.writes = Answers.NO
        flipIt()
        back()
        assertSees("$CHECK: a pulseira recusou")
    }

    /** Sets the band up as [key] says, out of its reach. */
    private fun setUp(key: String) {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        band.disconnect()
        go(Route.Setup)
        type("Cole ou digite a chave", key)
        tap("Salvar e conectar")
        assertGone("Salvar e conectar")
    }

    @Test
    fun `a band set up anew was erased, and is asked again`() {
        openPage()
        assertSees(CHECK)
        flipIt()
        assertSees(TAKEN)
        band.heartRate.value = heart().encode()
        setUp("ffeeddccbbaa99887766554433221100")
        assertNull(checks())
        band.connect()
        assertTrue("${checks()}", await { checks() == 1 })
    }

    @Test
    fun `the same key typed again changes nothing`() {
        openPage()
        assertSees(CHECK)
        flipIt()
        assertSees(TAKEN)
        val before = asked()
        setUp("00112233445566778899aabbccddeeff")
        band.connect()
        settle(3_000)
        assertSees(TAKEN)
        assertEquals(before, asked())
    }

    /** Android's question about the notifications of the app is answered with a no. */
    private fun refuse() {
        val asked = shadowOf(activity).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked.requestedPermissions.toList())
        val no = Intent().putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES", asked.requestedPermissions)
            .putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS", intArrayOf(PackageManager.PERMISSION_DENIED))
        ReflectionHelpers.callInstanceMethod<Unit>(
            Activity::class.java, activity, "dispatchRequestPermissionsResult",
            ClassParameter.from(Int::class.javaPrimitiveType!!, asked.requestCode), ClassParameter.from(Intent::class.java, no),
        )
        settle(600)
    }

    private fun started() = generateSequence { shadowOf(activity).nextStartedActivity }.map { it.action }.toList()

    @Test
    fun `turned on while the app can't notify, it asks Android for that`() {
        val notices = shadowOf(app.getSystemService(NotificationManager::class.java))
        notices.setNotificationsEnabled(false)
        openPage()
        assertSees(CHECK)
        assertFalse("off, there is nothing to be told", sees(ALLOW))
        assertNull(shadowOf(activity).lastRequestedPermission)
        flipIt()
        assertTrue(ASKS in started())
        refuse()
        assertSees(TAKEN)
        assertEquals("the band checks all the same", 1, checks())
        assertSees(ALLOW)
        assertFalse("nobody asked for Android's settings", SETTINGS in started())
        flipIt()
        assertGone(ALLOW)
        assertFalse("off, there is nothing to ask for", ASKS in started())
        flipIt()
        refuse()
        assertSees(ALLOW)
        // Refused twice, Android no longer asks: only its settings can change it.
        tap("Permitir")
        assertTrue(ASKS in started())
        refuse()
        assertTrue(SETTINGS in started())
        leave()
        notices.setNotificationsEnabled(true)
        comeBack()
        assertGone(ALLOW)
    }

    @Test
    fun `with the notifications switched off in Android's settings, the way there is one tap`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        openPage()
        assertSees(CHECK)
        flipIt()
        assertSees(ALLOW)
        assertFalse("not by itself", SETTINGS in started())
        tap("Permitir")
        assertTrue(SETTINGS in started())
        flipIt()
        assertGone(ALLOW)
    }

    private companion object {
        /** A Band 10 by its model, with a program that tells all that it has. */
        const val TELLS_ALL = "M2459X1"
        const val CHECK = "Verificar ritmo irregular"
        const val SEAL = "em teste"
        const val TAKEN = "A pulseira aceitou, mas não devolve o valor"
        const val ALLOW = "Permita notificações para receber este aviso"
        const val ASKS = "android.content.pm.action.REQUEST_PERMISSIONS"
        const val SETTINGS = Settings.ACTION_APP_NOTIFICATION_SETTINGS
    }
}
