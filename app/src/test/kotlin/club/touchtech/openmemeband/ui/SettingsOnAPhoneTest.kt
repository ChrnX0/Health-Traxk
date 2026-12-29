package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.protocol.features.StoredVibration
import club.touchtech.openmemeband.protocol.features.VibrationSettings
import club.touchtech.openmemeband.ui.alerts.saysNothing
import club.touchtech.openmemeband.ui.band.zoneDifference
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.settings.isPhoneItself
import java.time.Instant
import java.time.ZoneId
import java.util.Collections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What was wrong on a real phone (an S25+) and no other test looked at. */
class SettingsOnAPhoneTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    @Test
    fun `patterns the band names alike are told apart`() {
        val settings = VibrationSettings(emptyList(), 10, listOf(4 to "vibrate4", 5 to "Mine", 6 to "Same", 7 to "Same").map { StoredVibration(it.first, it.second, null) }, null)
        assertEquals(listOf(true, false, true, true), settings.patterns.map { saysNothing(it, settings) })
    }

    @Test
    fun `steps Android counted by itself are the phone's`() {
        assertTrue(isPhoneItself("android"))
        assertTrue(isPhoneItself("com.android.healthconnect.phone.jd5bdd37e1a8d3667a05d0abebfc4a89e"))
        assertFalse(isPhoneItself("com.google.android.apps.fitness"))
    }

    @Test
    fun `the difference between two clocks isn't an hour of the day`() {
        val at = Instant.parse("2026-12-23T12:00:00Z")
        val home = ZoneId.of("America/Sao_Paulo")
        assertEquals("3\u00A0h" to true, zoneDifference(ZoneId.of("UTC"), home, at))
        assertEquals("8\u00A0h 30\u00A0min" to true, zoneDifference(ZoneId.of("Asia/Kolkata"), home, at))
        assertEquals("2\u00A0h" to false, zoneDifference(ZoneId.of("America/Chicago"), ZoneId.of("America/Halifax"), at))
        assertEquals(null, zoneDifference(home, home, at))
    }

    @Test
    fun `the language says it was sent when the phone's was already the band's`() {
        open()
        // As left by a version that didn't note how the sending went.
        app.features.update { it.copy(bandLanguage = app.features.bandSettings.phoneLanguage()) }
        band.connect()
        assertTrue(await { "language" in app.features.settingMemory.records.value.deliveries })
    }

    @Test
    fun `with notifications off the options say when they count`() {
        open()
        go(Route.Alerts)
        assertSees("As notificações estão desligadas")
        assertExactly("Nenhum app selecionado")
    }

    @Test
    fun `Health Connect isn't listed as a backup`() {
        open()
        go(Route.SettingsSub(SettingsPage.DATA_BACKUPS))
        val all = texts().toString()
        assertTrue(all, all.indexOf("Transferência") in 0 until all.indexOf("Conexão Saúde"))
    }

    @Test
    fun `everything to tap on a sheet has a name`() {
        open()
        go(Route.QrCodes)
        tap("Adicionar código")
        assertEquals(emptyList<String>(), unnamed())
    }

    @Test
    fun `a screen reader hears which data a new key shares`() {
        open()
        go(Route.SettingsSub(SettingsPage.SHARED_ACCESS))
        tap("Nova chave")
        fun boxes() = nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox }
            .associate { words(it) to it.config.getOrNull(SemanticsProperties.ToggleableState) }
        val before = boxes()
        assertEquals(before.toString(), 4, before.size)
        assertFalse(before.toString(), null in before.values)
        tap("Sono")
        assertTrue(await { boxes() != before })
    }

    @Test
    fun `one permission or one row isn't a plural`() {
        open()
        assertEquals("1 permissão ainda desligada", app.counted(R.plurals.hcx_missing_sub, 1))
        assertEquals("2 permissões ainda desligadas", app.counted(R.plurals.hcx_missing_sub, 2))
        assertEquals("1\u00A0linha lida", app.counted(R.plurals.traxk_share_rows, 1))
        assertEquals("0\u00A0linhas lidas", app.counted(R.plurals.traxk_share_rows, 0))
        assertEquals("12.345\u00A0linhas lidas", app.counted(R.plurals.traxk_share_rows, 12_345))
    }

    /** Each change is in line from the moment it is asked for. While a thread took each to the line, one in ten passed the one before it, and a switch put on and off stayed on. */
    @Test
    fun `changes made one right after the other are saved in that order`() {
        open()
        val saved = Collections.synchronizedList(mutableListOf<Int>())
        repeat(CHANGES) { n -> app.features.update { saved += n; it } }
        await { saved.size == CHANGES }
        assertEquals("saved before an earlier one", emptyList<Pair<Int, Int>>(), saved.zipWithNext().filter { (one, next) -> next < one })
        assertEquals(CHANGES, saved.size)
    }

    private companion object {
        const val CHANGES = 300
    }
}
