package club.touchtech.openmemeband.ui

import android.companion.CompanionDeviceManager
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandPreferences
import club.touchtech.openmemeband.data.InputDevices
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.After
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The page of the camera button is read whole at any text size, whatever Android did with the button. */
@Config(sdk = [37])
class WholeCameraButtonTest : WholeTexts() {
    private val page = Route.SettingsSub(SettingsPage.CAMERA_BUTTON)
    private val devices by lazy { InputDevices(app) }
    private val companions by lazy { app.getSystemService(CompanionDeviceManager::class.java) }

    @After
    fun forget() = devices.forget()

    @Test
    fun `with the button on the phone`() {
        band.appMenu.value = BandPreferences.withCamera(rare = true)
        devices.taken("Xiaomi Smart Band 10")
        atEverySize {
            go(page)
            assertSees(told(R.string.camera_button_ready))
            assertSees(told(R.string.camera_button_where))
            tap(told(R.string.ux_how_it_works))
            assertSees(told(R.string.camera_button_note_private))
            still().map { "ready: $it" }
        }
    }

    @Test
    @Config(shadows = [CameraButtonInUseTest.TurnsAppsAway::class])
    fun `without it, before and after Android turned the app away`() {
        band.appMenu.value = BandPreferences.withCamera(hidden = true)
        atEverySize {
            go(page)
            assertSees(told(R.string.camera_button_off_sub))
            assertSees(told(R.string.camera_button_where))
            val before = still().map { "not linked: $it" }
            tap(told(R.string.camera_button_link))
            assertSees(told(R.string.camera_button_perm_body))
            assertSees(told(R.string.settings_companion_codes_sub))
            val sheet = still().map { "to register: $it" }
            tap(told(R.string.perm_not_now))
            shadowOf(companions).addAssociation(SimulatedBand.ADDRESS)
            tap(told(R.string.camera_button_link))
            assertSees(told(R.string.camera_button_failed))
            assertSees(told(R.string.camera_button_keep_paired))
            companions.disassociate(SimulatedBand.ADDRESS)
            before + sheet + still().map { "turned away: $it" }
        }
    }

    @Test
    fun `with the setting that another band has for it`() = wholeAtEverySize(page, "Controle da câmera", model = SimulatedBand.ANOTHER)
}
