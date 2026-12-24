package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.SensorProfileSwitch
import club.touchtech.openmemeband.protocol.features.SensorProfile
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A sensor profile changes three settings of the band in one tap, so it waits until the band has told what it has in each. */
class SensorProfilesTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    /** Connected, with the heart rate and the stress told, and the oxygen lost on the way: the app asks for it again 5 seconds later. */
    private fun connectWithoutOxygen() {
        band.spo2.value = Fields().bool(1, true).int(2, 0).int(3, 0).message(4, Fields().bool(1, false).int(2, 90)).encode()
        band.deafTo += "8/8"
        open(width = 384)
        band.connect()
        assertTrue("${told()}", await { SettingKind.HEART_RATE in told() && SettingKind.STRESS in told() })
        settle(600)
    }

    private fun told() = app.features.bandSettings.values.value.keys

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
    fun `half of a profile is never sent`() {
        connectWithoutOxygen()
        val profiles = app.features.sensorProfiles
        profiles.apply(SensorProfile.ENDURANCE)
        assertTrue("${profiles.status.value}", await { profiles.status.value == SensorProfileSwitch.Status.FAILED })
        assertEquals(10, Message(band.heartRate.value).int(2))
        assertFalse("8/11" in band.commands)
    }
}
