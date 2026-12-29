package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.health.FirmwareAnswersStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepAdjustmentsStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What the pages of settings tell of the phone, the band and what was learned reads as a person would say it. */
class SettingsInWordsTest : RealApp() {
    private val zone = ZoneId.systemDefault()

    private fun night(back: Long): Pair<Long, Long> {
        val up = LocalDate.now().minusDays(back)
        val start = up.minusDays(1).atTime(23, 0).atZone(zone).toEpochSecond()
        val end = up.atTime(7, 0).atZone(zone).toEpochSecond()
        app.features.health.store.putSleep(
            HealthStore.Sleep(start, end, zone.rules.getOffset(Instant.ofEpochSecond(end)).totalSeconds, 90, 390, 0, 0, null, 55, 96, false),
            listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "file$start",
        )
        return start to end
    }

    /** The day of [millis], today or the one before, and its hour, as every page writes them. */
    private fun told(millis: Long, inside: Boolean = false): String {
        val at = Instant.ofEpochMilli(millis).atZone(zone)
        val day = if (at.toLocalDate() == LocalDate.now()) "Hoje" else "Ontem"
        return "${if (inside) day.lowercase() else day}, ${DateTimeFormatter.ofPattern("HH:mm").format(at)}"
    }

    /** The texts from [first] to [last], from the top of the page to its end. */
    private fun column(first: String, last: String): List<String> {
        assertSees(last)
        val all = parts().filter { SemanticsActions.GetTextLayoutResult in it.config }
        val from = all.indexOfFirst { words(it) == first }
        return all.subList(from, all.indexOfLast { words(it) == last } + 1).map(::words)
    }

    @Test
    fun `each thing that the band answers has a row, in the order of the names`() {
        val at = System.currentTimeMillis()
        val answers = mapOf(BandSupport.setting(SettingKind.STRESS) to true, BandSupport.SOS to false, BandSupport.setting(SettingKind.HEART_RATE) to true)
        FirmwareAnswersStore.record(app, "Band 10", "3.2.7", answers, at)
        open()
        go(Route.SettingsSub(SettingsPage.FIRMWARE_MAP))
        val said = told(at, inside = true)
        assertEquals(
            listOf("Band 10 · 3.2.7", "Estresse", "Respondeu · $said", "Frequência cardíaca", "Respondeu · $said", "SOS de emergência", "Recusou ou não respondeu · $said"),
            column("Band 10 · 3.2.7", "Recusou ou não respondeu · $said"),
        )
        assertTrue(nodes().single { words(it) == "Band 10 · 3.2.7" }.config.contains(SemanticsProperties.Heading))
    }

    @Test
    fun `the last connections have dates as the rest of the app does`() {
        open()
        ConnectionHistoryStore.record(app, connected = true)
        val at = ConnectionHistoryStore.list(app).single().timestampMillis
        go(Route.SettingsSub(SettingsPage.CONNECTION))
        assertSees("${told(at)} · Conectado")
    }

    /** The row has room for three lines: a drop of some seconds, whose hour is the same all along, takes no more of them than it has to tell. */
    @Test
    fun `no line of the last connections says what another has said`() {
        open()
        val minute = System.currentTimeMillis() / 60_000 * 60_000
        val hourAgo = minute - 3_600_000
        val newestFirst = listOf(minute + 30_000 to true, minute + 20_000 to false, minute + 10_000 to true, hourAgo to false)
        File(app.filesDir, "connection_history.json")
            .writeText(newestFirst.joinToString(",", "[", "]") { (at, on) -> """{"ts":$at,"connected":$on,"note":""}""" })
        go(Route.SettingsSub(SettingsPage.CONNECTION))
        assertSees("Conexões recentes")
        assertEquals(
            listOf("${told(minute)} · Conectado", "${told(minute)} · Desconectado", "${told(hourAgo)} · Desconectado"),
            written().dropWhile { it != "Conexões recentes" }.drop(1).take(3),
        )
    }

    @Test
    fun `what the phone keeps is counted in words`() {
        night(1)
        open()
        go(Route.SettingsSub(SettingsPage.DATA_BACKUPS))
        assertSees("0 arquivos · 1 período de sono · 0 treinos")
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        val tiles = parts().filter { SemanticsActions.GetTextLayoutResult in it.config }.map(::words)
        assertEquals(listOf("0", "arquivos", "0", "minutos", "1", "período de sono", "0", "treinos"), tiles.dropWhile { it != "0" }.take(8))
    }

    @Test
    fun `corrected nights and zones of one's own are counted, and none is said too`() {
        val (start, end) = night(1)
        open()
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        assertUnder("Noites que você corrigiu", "Nenhuma")
        assertUnder("Suas zonas por esporte", "Nenhum esporte")
        back()
        SleepAdjustmentsStore.save(app, start, end, start + 1_800, end)
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        assertUnder("Noites que você corrigiu", "1 noite")
    }
}
