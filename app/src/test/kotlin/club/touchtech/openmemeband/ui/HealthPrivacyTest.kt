package club.touchtech.openmemeband.ui

import android.content.Intent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.core.graphics.Insets
import androidx.core.view.WindowCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.ThemeMode
import club.touchtech.openmemeband.health.ExternalKind
import club.touchtech.openmemeband.ui.health.HealthPrivacyActivity
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

/** What Android shows to who asks, in Health Connect, what this app does with health data. It is a window of its own: the rest of the app may not be open. */
class HealthPrivacyTest : WholeTexts() {
    private var asked: ActivityController<HealthPrivacyActivity>? = null
    private val page get() = asked!!.get()

    private fun ask(language: String = "pt-rBR", size: Size = sizes.first(), height: Int = 7000) {
        endPage()
        open(language, height, size.fontScale, width = size.width, bold = size.bold)
        dropScreen()
        asked = Robolectric.buildActivity(HealthPrivacyActivity::class.java, Intent("androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE")).setup()
        settle(600)
    }

    @After
    fun endPage() {
        asked?.pause()?.stop()?.destroy()
        asked = null
    }

    @Test
    fun `each text is whole at every letter size`() {
        val found = mutableListOf<String>()
        for (language in listOf("pt-rBR", "en-rUS")) for (size in sizes) {
            ask(language, size)
            assertSees("Health-Traxk")
            still().forEach { found += "$language $size $it" }
        }
        assertEquals("", found.joinToString("\n"))
    }

    /** The phone can be in light and the app in dark, and this page is the app's. */
    @Test
    fun `it has the look chosen in the app`() {
        fun lightLetters() = colour(app.getString(R.string.hc_privacy_title)).luminance() > 0.5f
        fun lightBar() = !WindowCompat.getInsetsController(page.window, page.window.decorView).isAppearanceLightStatusBars
        ask()
        assertFalse("light letters on a light page", lightLetters())
        assertFalse("a light clock on a light page", lightBar())
        app.features.update { it.copy(themeMode = ThemeMode.DARK) }
        await { app.features.state.value.themeMode == ThemeMode.DARK }
        settle(600)
        assertTrue("dark letters: it follows the phone", lightLetters())
        assertTrue("a dark clock on a dark page", lightBar())
    }

    /** The app keeps a copy of what it reads there, of each of these groups. */
    @Test
    fun `it tells every group that is read from other apps, and that a copy is kept`() {
        ask()
        for (group in ExternalKind.Group.entries) {
            val name = app.getString(app.resources.getIdentifier("hcx_group_${group.name.lowercase()}", "string", app.packageName))
            assertSees(name.lowercase())
        }
        assertSees("guarda uma cópia neste celular")
        assertSees(app.getString(R.string.hcx_forget))
    }

    /** Off until it is turned on, and named here all the same: who asks what the app may keep finds everything. */
    @Test
    fun `it tells the light and the movement of the arm among what the band measures`() {
        ask()
        assertSees("movimento do braço")
        assertSees("luz recebida")
    }

    /** The band's Traxk reads the arm by itself, without anything being turned on here: what of it comes to the phone, and what never does. */
    @Test
    fun `it tells what of the movement of a set comes to the phone`() {
        ask()
        assertSees("Para contar as repetições de uma série")
        assertSees("Só a conta e as horas da série vêm para cá")
    }

    /** Neither can be taken back from the band, and neither goes by itself. */
    @Test
    fun `it tells that the cycle and the records of the workouts go to the band only once they are turned on`() {
        ask()
        assertSees("O ciclo e os recordes dos treinos só vão se você ligar")
    }

    /** The password of another company's account is kept here, and it is deleted on another page than the rest. */
    @Test
    fun `it tells of the myAir account, and where that and the nights of the CPAP are deleted`() {
        ask()
        assertSees("lê dela as noites do seu CPAP")
        assertSees("só para a ResMed")
        for (button in listOf(R.string.cpap_sign_out, R.string.cpap_erase)) assertSees(app.getString(button))
    }

    /** Read with no account and no internet, so none of it leaves. What opens the machine is a key of its own, which isn't the account's password and has a button of its own. */
    @Test
    fun `it tells of the CPAP that is read by Bluetooth, of its key, and where both are deleted`() {
        ask()
        val kept = texts().single { "CPAP AirSense 11 por Bluetooth" in it }
        for (part in listOf("as pausas na respiração", "a pressão", "o vazamento", "os ajustes da terapia", "A chave que abre o aparelho", "fora dos backups")) {
            assertTrue("no '$part' in: $kept", part in kept)
        }
        val erased = texts().single { it.startsWith("As noites do CPAP") }
        for (button in listOf(R.string.omron_forget, R.string.cpap_sign_out, R.string.cpap_erase)) assertTrue("no '${app.getString(button)}' in: $erased", app.getString(button) in erased)
    }

    /** They hold the measurements of everybody at home, and what opens them is a key that only this phone has. */
    @Test
    fun `it tells of the scale and the blood pressure monitor, of the others who use them, and where their key is deleted`() {
        ask()
        assertSees("da sua balança e do seu medidor de pressão")
        assertSees("As medidas de outras pessoas")
        assertSees("A chave que abre o aparelho")
        assertSees(app.getString(R.string.omron_forget))
    }

    /** The phone then listens with the app closed. The page names the switch as the page of the device does. */
    @Test
    fun `it tells that a device read by itself is waited for with the app closed`() {
        for (language in listOf("pt-rBR", "en-rUS")) {
            ask(language)
            assertSees("“${app.getString(R.string.omron_alone)}”")
        }
    }

    /** No health data, and still something that the app keeps, and something at home that gets a word from it. */
    @Test
    fun `it tells of the paired TVs, of what they get, and where they are removed`() {
        ask()
        assertSees("As TVs que você pareou")
        assertSees("Cada TV recebe só o nome do app e as teclas que você toca na pulseira")
        assertSees("na página ${app.getString(R.string.tv_title)}")
    }

    /** The one thing that goes out by itself, and nobody asked for it. */
    @Test
    fun `it tells of the daily question to GitHub, and where that is turned off`() {
        ask()
        assertSees("pergunta ao GitHub, onde ele é publicado, qual é a versão mais nova")
        assertSees("Dá para desligar em ${app.getString(R.string.tab_control)}, ${app.getString(R.string.upd_section)}.")
    }

    @Test
    fun `lying down, nothing is under the camera or under the buttons`() {
        ask(size = Size(1f, width = 832), height = 384)
        cover(Insets.of(0, 24, 48, 0), Insets.of(36, 0, 0, 0))
        val dp = page.resources.displayMetrics.density
        val written = nodes().filter { words(it).isNotEmpty() && it.layoutInfo.isPlaced }
        assertTrue("nothing is on screen", written.size > 3)
        for (text in written) {
            val at: Offset = text.positionInWindow / dp
            assertTrue("'${words(text)}' starts at ${at.x}", at.x >= 36f)
            assertTrue("'${words(text)}' ends at ${at.x + text.size.width / dp}", at.x + text.size.width / dp <= 832f - 48f)
        }
        assertTrue("the title is under the clock", written.minOf { it.positionInWindow.y / dp } >= 24f)
    }

    /** Who looks for it in the app finds it where the exchange with other apps is set. */
    @Test
    fun `the app opens it too`() {
        open()
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        tap(app.getString(R.string.hc_privacy_title))
        assertEquals(HealthPrivacyActivity::class.java.name, shadowOf(activity).nextStartedActivity?.component?.className)
    }

    @Test
    fun `the arrow closes it`() {
        ask()
        tap("Voltar")
        assertTrue("still there", page.isFinishing)
    }
}
