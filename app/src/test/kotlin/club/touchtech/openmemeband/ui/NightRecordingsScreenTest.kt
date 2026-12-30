package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.data.BandRecordings
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.noRoomFor
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.RecordingSyncer
import club.touchtech.openmemeband.health.RecordingSyncer.Problem
import club.touchtech.openmemeband.health.recording
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The nights the band recorded, as the person sees them, takes them out of the app and deletes them. */
class NightRecordingsScreenTest : RealRecordings() {
    @After
    fun clockBack() {
        ScreenClock.millis = System::currentTimeMillis
    }

    // ------------------------------------------------------------------ All nights

    private class Slept(val ago: Int, val asleep: String, val awake: String, val zone: ZoneId)

    @Test
    fun `a night has the name it has on the sleep page`() {
        val nights = listOf(
            Slept(2, "23:40", "07:30", here),
            Slept(4, "01:10", "08:00", here),
            // Over before the day was.
            Slept(6, "14:00", "21:30", here),
            // By the clock of here it would be a night from one day to the next.
            Slept(8, "12:30", "19:00", ZoneId.of("Asia/Tokyo")),
        )
        for (n in nights) {
            kept(n.ago, n.asleep, n.awake, n.zone)
            slept(n.ago, n.asleep, n.awake, n.zone)
        }
        open()
        val names = nights.map {
            go(Route.Sleep(LocalDate.now().minusDays(it.ago.toLong())))
            assertTrue("no name: ${texts()}", await { nightNames().isNotEmpty() })
            nightNames().first().also { back() }
        }
        assertEquals("$names", names.size, names.distinct().size)
        go(Route.NightRecordings)
        assertSees("Noites gravadas")
        assertEquals(names, texts().mapNotNull { row -> names.firstOrNull { row.startsWith(it) } })
        assertSees("12:30 – 19:00")
    }

    @Test
    fun `a row says when the night was, how large its file is, and that the band has not closed it yet`() {
        kept(ago = 2)
        kept(ago = 1, finished = false)
        open()
        go(Route.NightRecordings)
        assertSees("Noites gravadas")
        val rows = texts().filter { "23:40 – 07:30" in it }.map { it.substring(it.indexOf("23:40")) }
        assertEquals(listOf("23:40 – 07:30 · 12 kB · pode faltar o fim", "23:40 – 07:30 · 12 kB"), rows)
    }

    @Test
    fun `a month has its name on the page once there is another one`() {
        fun month(ago: Long) = DateTimeFormatter.ofPattern("LLLL 'de' yyyy", Locale.forLanguageTag("pt-BR")).format(LocalDate.now().minusDays(ago)).replaceFirstChar(Char::titlecase)
        kept(ago = 1)
        open()
        go(Route.NightRecordings)
        assertSees("23:40 – 07:30")
        assertFalse(sees(month(1)))
        kept(ago = 40)
        assertSees(month(40))
        assertSees(month(1))
    }

    @Test
    fun `a recording with no pulse at all is left off the list, and the page says so`() {
        kept(ago = 1)
        // As a real Band 10 sent two: closed, whole, and not one stretch of ten minutes in it.
        kept(ago = 2, blocks = 0)
        // A night in which no light ever had the pulse is another thing: the band did record it.
        kept(ago = 3, seen = listOf(0, 0, 0))
        open()
        go(Route.NightRecordings)
        assertSees("1 gravação sem pulso nenhum ficou fora da lista")
        assertEquals("${texts()}", 2, texts().count { "23:40 – 07:30" in it })
        // Only the list leaves it out.
        assertEquals(3, nights().size)
        tap("Exportar todas as noites")
        assertEquals(3, shared().size)
    }

    @Test
    fun `with only empty recordings there is no night, and they can still be taken out`() {
        kept(ago = 1, blocks = 0)
        kept(ago = 2, blocks = 0)
        open()
        go(Route.NightRecordings)
        assertSees("2 gravações sem pulso nenhum ficaram fora da lista")
        assertSees("Nenhuma noite por enquanto")
        tap("Exportar todas as noites")
        assertEquals(2, shared().size)
    }

    @Test
    fun `without a night the page says when one comes`() {
        open()
        go(Route.NightRecordings)
        assertNull(emptyCard("Nenhuma noite por enquanto"))
        assertSees("A gravação chega na primeira sincronização depois de acordar")
        assertFalse(sees("Exportar"))
        // One that comes while the page is open is there at once.
        kept(ago = 1)
        assertSees("23:40 – 07:30")
        assertGone("Nenhuma noite por enquanto")
    }

    @Test
    fun `the switch has the band record, and is off until somebody turns it on`() {
        open()
        band.connect()
        go(Route.NightRecordings)
        assertSees("Gravar enquanto durmo")
        assertSees("em teste")
        assertNull("the band was told to record by itself", band.recordings.study)
        flip(0)
        assertTrue("the band was not told", await { band.recordings.study?.on == true })
        assertSees("Confirmado pela pulseira")
        flip(0)
        assertTrue("the band goes on recording", await { band.recordings.study?.on == false })
    }

    @Test
    fun `what else the band needs is asked for once it is to record`() {
        band.heartRate.value = Fields().bool(1, false).int(2, 1).bool(3, false).int(4, 120).message(5, Fields().bool(1, false)).encode()
        band.spo2.value = Fields().bool(1, true).int(2, 0).encode()
        open()
        band.connect()
        go(Route.NightRecordings)
        assertSees("Gravar enquanto durmo")
        settle(1200)
        assertFalse("it asks before there is a reason to", sees("Falta "))
        flip(0)
        assertSees("Falta o monitoramento avançado do sono")
        assertSees("Falta medir o oxigênio no sangue")
        tap("Abrir")
        assertSees("Monitoramento avançado")
        flip(0)
        assertSees("Confirmado pela pulseira")
        back()
        assertGone("Falta o monitoramento avançado do sono")
        tap("Abrir")
        assertSees("Oxigênio no sangue")
        flip(0)
        assertSees("Confirmado pela pulseira")
        back()
        assertGone("Falta ")
    }

    /** Leaves the page and comes back to it [hours] from now. */
    private fun comeBackIn(hours: Long) {
        back()
        val real = System.currentTimeMillis()
        ScreenClock.millis = { real + hours * 3_600_000 }
        go(Route.NightRecordings)
        assertSees("Gravar enquanto durmo")
    }

    @Test
    fun `two days without a night say that this band may not record`() {
        kept(ago = 1)
        open()
        band.connect()
        go(Route.NightRecordings)
        assertSees("Gravar enquanto durmo")
        comeBackIn(hours = 60)
        assertFalse("nobody turned it on", sees("Nenhuma noite chegou"))
        ScreenClock.millis = System::currentTimeMillis
        flip(0)
        assertSees("Confirmado pela pulseira")
        comeBackIn(hours = 47)
        assertFalse("too soon to say", sees("Nenhuma noite chegou"))
        comeBackIn(hours = 49)
        assertSees("Nenhuma noite chegou até agora")
        // The one it recorded since then is the answer; the one of before wasn't.
        val now = System.currentTimeMillis() / 1000
        RecordingStore.keep(app, recording(now + 3_600), now)
        assertGone("Nenhuma noite chegou até agora")
    }

    @Test
    fun `a band that recorded a night before is not said to be one that may not`() {
        open()
        band.connect()
        go(Route.NightRecordings)
        flip(0)
        assertSees("Confirmado pela pulseira")
        app.features.settingMemory.proved(RecordingSyncer.PROOF)
        comeBackIn(hours = 49)
        assertFalse(sees("Nenhuma noite chegou"))
    }

    @Test
    fun `nights that had no way to come are not said to be late`() {
        band.spo2.value = Fields().bool(1, true).int(2, 0).encode()
        open()
        band.connect()
        go(Route.NightRecordings)
        flip(0)
        assertSees("Confirmado pela pulseira")
        comeBackIn(hours = 49)
        assertSees("Falta medir o oxigênio no sangue")
        assertFalse("the reason is another", sees("Nenhuma noite chegou"))

        // Another phone turned it off since then.
        band.recordings.study = band.recordings.study!!.copy(on = false)
        comeBackIn(hours = 50)
        assertGone("Falta medir o oxigênio no sangue")
        settle(1200)
        assertFalse("it isn't recording", sees("Nenhuma noite chegou"))
    }

    @Test
    fun `a night on its way and one that could not come are told at the top`() {
        band.recordings.study = BandRecordings.Study(number = 1, on = true, time = 0)
        open()
        band.connect()
        firstSync()
        go(Route.NightRecordings)
        coming(RecordingSyncer.State(receiving = recording(at("23:40", 1, "07:30")).id, percent = 40))
        assertSees("Recebendo a gravação da noite")
        assertSees("40% dela já está no celular")
        coming(RecordingSyncer.State(problem = Problem.NO_ANSWER))
        assertGone("Recebendo a gravação da noite")
        assertSees("A pulseira não disse quais noites gravou")
        coming(RecordingSyncer.State(problem = Problem.NO_SPACE))
        assertGone("A pulseira não disse quais noites gravou")
        assertSees("Não foi possível guardar uma gravação")
        val asked = band.commands.count { it == "8/72" }
        tap("Sincronizar")
        assertTrue("no new sync", await { band.commands.count { it == "8/72" } > asked })
        assertGone("Não foi possível guardar uma gravação")
    }

    @Test
    fun `all nights leave the app in one file`() {
        kept(ago = 1)
        kept(ago = 9, finished = false)
        open()
        go(Route.NightRecordings)
        tap("Exportar todas as noites")
        assertEquals(2, shared().size)
    }

    @Test
    fun `nights that find no room say so`() {
        kept(ago = 1)
        kept(ago = 9)
        open()
        go(Route.NightRecordings)
        noRoomFor(File(app.cacheDir, "shared/health-traxk-nights.zip.tmp"))
        tap("Exportar todas as noites")
        assertSees("Sem espaço no celular. O arquivo não foi exportado.")
        assertSees("Liberar espaço")
    }

    @Test
    fun `while the nights are being packed the page says so, and nobody asks twice`() {
        kept(ago = 1)
        open()
        go(Route.NightRecordings)
        assertSees("Exportar todas as noites")
        // Whoever reads a recording waits for this one to let go.
        synchronized(RecordingStore) {
            // Twice before the page has drawn that it heard the first.
            val export = find("Exportar todas as noites") { SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action!!
            repeat(2) { export() }
            assertSees("Exportando…")
            assertTrue("it can be asked again", SemanticsProperties.Disabled in find("Exportando…") { SemanticsActions.OnClick in it.config }.config)
        }
        assertSees("Exportar todas as noites")
        assertEquals(1, shared().size)
        settle(1200)
        assertNull("packed twice", shadowOf(app).nextStartedActivity)
    }

    // ------------------------------------------------------------------ Deleting

    @Test
    fun `whoever deletes their sleep deletes the recordings of those nights too`() {
        kept(ago = 1)
        val old = kept(ago = 60)
        open()
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        tap("Apagar os dados escolhidos")
        tap("Apagar deste celular")
        assertSees("Registros apagados: 1.")
        assertEquals("only the nights of the last 30 days", listOf(old.key), nights())
        tap("Tudo")
        tap("Apagar os dados escolhidos")
        tap("Apagar deste celular")
        assertTrue(await { nights().isEmpty() })
    }
}
