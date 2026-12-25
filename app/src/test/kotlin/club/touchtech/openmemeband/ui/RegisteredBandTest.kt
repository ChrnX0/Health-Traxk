package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.companion.CompanionDeviceManager
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The band is registered with Android from the page of the connection, at the end of the setup and for the camera button ([CameraButtonInUseTest]). Each shows what came of it. */
class RegisteredBandTest : RealUse() {
    private val companions by lazy { app.getSystemService(CompanionDeviceManager::class.java) }
    private fun on() = find(NAME) { SemanticsProperties.ToggleableState in it.config }.config[SemanticsProperties.ToggleableState] == ToggleableState.On

    /** The app's own question, and then Android's, which is on the screen from now on. */
    private fun asked() {
        tap(NAME)
        tap("Permitir")
        assertTrue("Android wasn't asked", await { shadowOf(companions).lastAssociationRequest != null })
    }

    private fun yes() {
        shadowOf(companions).addAssociation(SimulatedBand.ADDRESS)
        shadowOf(companions).lastAssociationCallback.onAssociationCreated(companions.myAssociations.single())
    }

    @Test
    fun `the page of the connection turns it on once Android has it, and off again`() {
        use()
        go(Route.SettingsSub(SettingsPage.CONNECTION))
        asked()
        assertEquals("on before the answer", false, on())
        yes()
        assertTrue("still off", await { on() })
        tap(NAME)
        assertTrue("still on", await { !on() })
        assertEquals(0, companions.myAssociations.size)
    }

    /** Android 10 to 12 tell of it only as their own window closes. */
    @Test
    fun `what was said in Android's own window is enough`() {
        use()
        go(Route.SettingsSub(SettingsPage.CONNECTION))
        asked()
        closeRegistration(activity, Activity.RESULT_CANCELED)
        settle(300)
        assertEquals("on, though the window was only closed", false, on())
        assertNull(shadowOf(companions).lastObservingDevicePresenceDeviceAddress)
        asked()
        shadowOf(companions).addAssociation(SimulatedBand.ADDRESS)
        closeRegistration(activity, Activity.RESULT_OK)
        assertTrue("still off", await { on() })
        assertEquals("Android won't wake the app near the band", SimulatedBand.ADDRESS, shadowOf(companions).lastObservingDevicePresenceDeviceAddress)
    }

    @Test
    fun `a no is told where it was asked`() {
        use()
        go(Route.SettingsSub(SettingsPage.CONNECTION))
        asked()
        shadowOf(companions).lastAssociationCallback.onFailure("user_rejected")
        assertSees("O Android não registrou a pulseira.")
        assertEquals("Android's own code is shown", emptyList<String>(), texts().filter { "user_rejected" in it })
        assertEquals(false, on())
    }

    @Test
    fun `a band that Android didn't find is told with what to do`() {
        use()
        go(Route.SettingsSub(SettingsPage.CONNECTION))
        asked()
        shadowOf(companions).lastAssociationCallback.onFailure("discovery_timeout")
        assertSees("O Android não encontrou a pulseira. Deixe-a perto do celular e tente de novo.")
        assertEquals(false, on())
    }

    @Test
    fun `the end of the setup says it is on once Android has it`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        open(setup = true)
        band.connect()
        settle(1500)
        type("Chave de autenticação", "00112233445566778899aabbccddeeff")
        tap("Salvar e conectar")
        band.connect()
        assertSees(NAME)
        asked()
        assertGone(DONE)
        yes()
        assertSees(DONE)
    }

    private companion object {
        const val NAME = "Reconectar automaticamente"
        const val DONE = "Ativo · reconecta quando a pulseira está por perto"
    }
}

/** Android's own window for the registration comes up over [activity] and closes with [answer]. */
internal fun closeRegistration(activity: Activity, answer: Int) {
    val window = PendingIntent.getActivity(activity, 0, Intent("registration"), PendingIntent.FLAG_IMMUTABLE).intentSender
    shadowOf(activity.getSystemService(CompanionDeviceManager::class.java)).lastAssociationCallback.onAssociationPending(window)
    shadowOf(activity).callOnActivityResult(shadowOf(activity).lastIntentSenderRequest.requestCode, answer, null)
}
