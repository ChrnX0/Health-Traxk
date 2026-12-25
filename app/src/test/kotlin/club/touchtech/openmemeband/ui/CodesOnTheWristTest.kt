package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Notification
import android.app.Person
import android.companion.CompanionDeviceManager
import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Process
import android.provider.Settings
import android.service.notification.StatusBarNotification
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.HiddenNotices
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AssociationInfoBuilder
import org.robolectric.shadows.ShadowNotificationListenerService

/**
 * A message with a verification code, from the phone to the wrist. Since Android 15 an app with no band registered with Android gets it
 * without its text. One that has gets it whole, but only once Android began anew to give it the notifications.
 */
class CodesOnTheWristTest : WholeTexts() {
    private var listener: BandNotificationListener? = null
    private val companions get() = shadowOf(app.getSystemService(CompanionDeviceManager::class.java))
    private val wrist get() = band.notices.values.map { it.title to it.body }

    /** How often Android was asked to let go of the notification access that there is now, and to begin anew. */
    private val asked get() = shadowOf(listener!!).unbindRequestCount to ShadowNotificationListenerService.getRebindRequestCount()

    @Before
    fun theMessages() {
        access(true)
        shadowOf(app.packageManager).installPackage(
            PackageInfo().apply { packageName = SMS; applicationInfo = ApplicationInfo().apply { packageName = SMS; nonLocalizedLabel = "Mensagens" } },
        )
    }

    @After
    fun noMore() {
        listener?.onListenerDisconnected()
        access(false)
    }

    private fun access(may: Boolean) = Settings.Secure.putString(
        app.contentResolver, "enabled_notification_listeners", if (may) ComponentName(app, BandNotificationListener::class.java).flattenToString() else "",
    )

    private fun chosen(vararg apps: String = arrayOf(SMS), on: Boolean = true) {
        app.features.update { it.copy(notificationsOn = on, allowedApps = apps.toSet()) }
        assertTrue(await { app.features.state.value.let { it.notificationsOn == on && it.allowedApps == apps.toSet() } })
    }

    /** Android begins to give the app the notifications: [shade] is on the phone by then. */
    private fun begins(vararg shade: StatusBarNotification) {
        listener?.onListenerDisconnected()
        listener = Robolectric.setupService(BandNotificationListener::class.java).also { l ->
            shade.forEach { shadowOf(l).addActiveNotification(it) }
            l.onListenerConnected()
        }
    }

    @Suppress("DEPRECATION") // the only public constructor
    private fun message(text: String): StatusBarNotification {
        val at = System.currentTimeMillis()
        val chat = Notification.MessagingStyle(Person.Builder().setName("Eu").build()).addMessage(text, at, Person.Builder().setName("Banco").build())
        return StatusBarNotification(SMS, SMS, 1, null, 1000, 0, 0, Notification.Builder(app, "c").setWhen(at).setStyle(chat).build(), Process.myUserHandle(), at)
    }

    /** The user says yes in Android's own dialog. */
    private fun saysYes() {
        assertTrue("${companions.lastAssociationRequest}", SimulatedBand.ADDRESS in companions.lastAssociationRequest.toString())
        val band = AssociationInfoBuilder.newBuilder().setId(1).setPackageName(app.packageName).setDeviceMacAddress(SimulatedBand.ADDRESS).build()
        companions.addAssociation(band)
        companions.lastAssociationCallback.onAssociationCreated(band)
        settle(600)
    }

    private fun wristShows(vararg notices: Pair<String, String>) {
        val fine = await { wrist == notices.toList() }
        assertTrue("the wrist has $wrist", fine)
    }

    @Test
    fun `the page of the alerts says what is missing, and has it done`() {
        use()
        chosen()
        begins()
        val code = message("Seu código é 482913")
        listener!!.onNotificationPosted(HiddenNotices.withCode(app, code))
        wristShows("Mensagens" to "O Android escondeu este texto. Para ver códigos aqui, abra Alertas e chamadas no app.")
        go(Route.Alerts)
        assertSees(MISSING)
        tap("Permitir")
        assertSees("Registrar a pulseira no Android")
        tap("Permitir")
        assertEquals(0 to 0, asked)
        saysYes()
        assertEquals(1 to 1, asked)
        assertGone(MISSING)
        begins(code)
        wristShows("Banco" to "Seu código é 482913")
    }

    @Test
    fun `the switch that reconnects has it done too`() {
        use()
        begins()
        go(Route.SettingsSub(SettingsPage.CONNECTION))
        assertSees("leva os códigos de verificação para o pulso")
        tap("Reconectar automaticamente")
        assertSees("O código aparece inteiro no pulso")
        tap("Permitir")
        saysYes()
        assertEquals(1 to 1, asked)
        assertEquals(ToggleableState.On, find("Reconectar automaticamente") { SemanticsProperties.ToggleableState in it.config }.config[SemanticsProperties.ToggleableState])
    }

    @Test
    fun `so do the first steps with the app`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        begins()
        open(setup = true)
        band.connect()
        settle(1500)
        type("Cole ou digite a chave", "00112233445566778899aabbccddeeff")
        tap("Salvar e conectar")
        tap("Reconectar automaticamente")
        tap("Permitir")
        saysYes()
        assertEquals(1 to 1, asked)
        assertGone("leva os códigos de verificação para o pulso")
    }

    /** The page is what the text on the wrist sends to: it must not send there for nothing. */
    @Test
    fun `it is said only where it helps`() {
        use()
        go(Route.Alerts)
        assertSees("Quando vibrar")
        assertFalse(sees(MISSING))
        chosen()
        assertSees(MISSING)
        chosen(on = false)
        assertGone(MISSING)
        chosen()
        assertSees(MISSING)
        chosen(apps = emptyArray())
        assertGone(MISSING)
        chosen()
        leave()
        access(false)
        comeBack()
        assertGone(MISSING)
        leave()
        access(true)
        comeBack()
        assertSees(MISSING)
        leave()
        companions.addAssociation(SimulatedBand.ADDRESS)
        comeBack()
        assertGone(MISSING)
    }

    @Test
    fun `when Android doesn't register the band the page says so, and goes on offering it`() {
        use()
        chosen()
        begins()
        go(Route.Alerts)
        tap("Permitir")
        tap("Permitir")
        companions.lastAssociationCallback.onFailure("discovery_timeout")
        assertSees("O Android não registrou a pulseira (discovery_timeout).")
        assertSees(MISSING)
        assertEquals(0 to 0, asked)
    }

    /** With no access to them there is nothing to begin anew. */
    @Test
    fun `without the notifications the band is registered all the same`() {
        use()
        go(Route.SettingsSub(SettingsPage.CONNECTION))
        tap("Reconectar automaticamente")
        tap("Permitir")
        saysYes()
        assertEquals(0, ShadowNotificationListenerService.getRebindRequestCount())
        assertEquals(ToggleableState.On, find("Reconectar automaticamente") { SemanticsProperties.ToggleableState in it.config }.config[SemanticsProperties.ToggleableState])
    }

    /** It hides no text. */
    @Test
    @Config(sdk = [34])
    fun `before Android 15 nothing is said of codes`() {
        use()
        chosen()
        begins()
        go(Route.Alerts)
        assertSees("Quando vibrar")
        assertFalse(sees(MISSING))
        go(Route.SettingsSub(SettingsPage.CONNECTION))
        assertSees("Reconecta quando a pulseira está por perto")
        assertFalse(sees("códigos de verificação"))
        tap("Reconectar automaticamente")
        assertFalse(sees("O código aparece inteiro no pulso"))
        tap("Permitir")
        saysYes()
        assertEquals(0 to 0, asked)
    }

    @Test
    fun `what is said of codes is whole at every size`() {
        chosen()
        atEverySize {
            go(Route.Alerts)
            assertSees(told(R.string.alerts_codes_hidden))
            val alerts = still()
            tap(told(R.string.alerts_allow))
            assertSees(told(R.string.alerts_codes_title))
            val why = still()
            tap(told(R.string.perm_not_now))
            go(Route.SettingsSub(SettingsPage.CONNECTION))
            assertSees(told(R.string.settings_companion_codes_sub))
            val connection = still()
            tap(told(R.string.companion_title))
            assertSees(told(R.string.alerts_codes_why1))
            alerts + why + connection + still()
        }
    }

    private companion object {
        const val SMS = "com.example.messages"
        const val MISSING = "Mensagens com código de verificação chegam sem o texto até você registrar a pulseira no Android."
    }
}
