package club.touchtech.openmemeband.ui

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.data.BandRecordings
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.RecordingSyncer
import club.touchtech.openmemeband.health.RecordingSyncer.Problem
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.recording
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.StudyFile
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.zip.ZipFile
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The nights the band recorded, as the person sees them, takes them out of the app and deletes them. */
class NightRecordingsScreenTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }
    private val zone = ZoneId.systemDefault()

    @After
    fun clockBack() {
        ScreenClock.millis = System::currentTimeMillis
    }

    /** [time] of the night that ended [ago] days ago; before the hour it ended at, it is of that same day. */
    private fun at(time: String, ago: Int, end: String): Long {
        val hour = LocalTime.parse(time)
        return LocalDate.now().minusDays(if (hour > LocalTime.parse(end)) ago + 1L else ago.toLong()).atTime(hour).atZone(zone).toEpochSecond()
    }

    /** A night that ended [ago] days ago is on the phone. */
    private fun kept(ago: Int, asleep: String = "23:40", awake: String = "07:30", finished: Boolean = true, seen: List<Int> = listOf(600, 600, 600)): StudyFile {
        val woke = at(awake, ago, awake)
        return recording(at(asleep, ago, awake) - 600, finished, awake = woke, seen = seen).also { RecordingStore.keep(app, it, woke) }
    }

    /** The band's sleep of the same night. */
    private fun slept(ago: Int, asleep: String = "23:40", awake: String = "07:30") {
        val start = at(asleep, ago, awake)
        val end = at(awake, ago, awake)
        app.features.health.store.putSleep(
            HealthStore.Sleep(start, end, zone.rules.getOffset(Instant.ofEpochSecond(end)).totalSeconds, 0, ((end - start) / 60).toInt(), 0, 0, null, 55, 96, false),
            listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "night$start",
        )
    }

    private fun nights(): List<String> = RecordingStore.list(app).map { it.key }

    /** What the last sync says of the recordings. */
    private fun coming(state: RecordingSyncer.State) {
        val flow = RecordingSyncer::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(app.features.health.recordings)
        @Suppress("UNCHECKED_CAST")
        (flow as MutableStateFlow<RecordingSyncer.State>).value = state
        settle(300)
    }

    /** The folders of the ZIP that was handed to Android to be shared. Before that it may still be half written. */
    private fun shared(): List<String> {
        var file: File? = null
        assertTrue("nothing was shared: ${texts()}", await {
            val chooser = generateSequence { shadowOf(app).nextStartedActivity }.firstOrNull { it.action == Intent.ACTION_CHOOSER }
            val name = chooser?.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.getStringExtra(Intent.EXTRA_SUBJECT)
            file = name?.let { File(app.cacheDir, "shared/$it") }
            file != null
        })
        return ZipFile(file).use { zip -> zip.entries().asSequence().map { it.name }.filter { it.endsWith("/recording.bin") }.map { it.substringBefore('/') }.toList() }
    }

    // ------------------------------------------------------------------ All nights

    @Test
    fun `a night has the name it has on the sleep page`() {
        // One from the evening on, one that began after midnight, and one that was over before the day was.
        val nights = listOf(Triple(2, "23:40", "07:30"), Triple(4, "01:10", "08:00"), Triple(6, "14:00", "21:30"))
        for ((ago, asleep, awake) in nights) {
            kept(ago, asleep, awake)
            slept(ago, asleep, awake)
        }
        open()
        val names = nights.map { (ago) ->
            go(Route.Sleep(LocalDate.now().minusDays(ago.toLong())))
            assertTrue("no name: ${texts()}", await { texts().any { it.startsWith("Noite de ") || it.startsWith("Sono de ") } })
            texts().first { it.startsWith("Noite de ") || it.startsWith("Sono de ") }.also { back() }
        }
        assertEquals("$names", 3, names.distinct().size)
        go(Route.NightRecordings)
        assertSees("Noites gravadas")
        assertEquals(names, texts().mapNotNull { row -> names.firstOrNull { row.startsWith(it) } })
    }

    @Test
    fun `a row says when the night was, how large its file is, and that the band has not closed it yet`() {
        kept(ago = 2)
        kept(ago = 1, finished = false)
        open()
        go(Route.NightRecordings)
        assertSees("Noites gravadas")
        val rows = texts().filter { "23:40 – 07:30" in it }.map { it.substring(it.indexOf("23:40")) }
        assertEquals(listOf("23:40 – 07:30 · 12 kB · ainda sem o fim da noite", "23:40 – 07:30 · 12 kB"), rows)
    }

    @Test
    fun `without a night the page says when one comes`() {
        open()
        go(Route.NightRecordings)
        assertSees("Nenhuma noite por enquanto.")
        assertFalse(sees("Exportar"))
        // One that comes while the page is open is there at once.
        kept(ago = 1)
        assertSees("23:40 – 07:30")
        assertGone("Nenhuma noite por enquanto.")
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

    @Test
    fun `two days without a night say that this band may not record`() {
        kept(ago = 1)
        open()
        band.connect()
        fun after(hours: Long) {
            back()
            val real = System.currentTimeMillis()
            ScreenClock.millis = { real + hours * 3_600_000 }
            go(Route.NightRecordings)
            assertSees("Gravar enquanto durmo")
        }
        go(Route.NightRecordings)
        assertSees("Gravar enquanto durmo")
        after(hours = 60)
        assertFalse("nobody turned it on", sees("Nenhuma noite chegou"))
        ScreenClock.millis = System::currentTimeMillis
        flip(0)
        assertSees("Confirmado pela pulseira")
        after(hours = 47)
        assertFalse("too soon to say", sees("Nenhuma noite chegou"))
        after(hours = 49)
        assertSees("Nenhuma noite chegou até agora")
        // The one it recorded since then is the answer; the one of before wasn't.
        val now = System.currentTimeMillis() / 1000
        RecordingStore.keep(app, recording(now + 3_600), now)
        assertGone("Nenhuma noite chegou até agora")
    }

    @Test
    fun `a night on its way and one that could not come are told at the top`() {
        band.recordings.study = BandRecordings.Study(number = 1, on = true, time = 0)
        open()
        band.connect()
        // The sync that every connection begins with would tell its own end over what this test puts there.
        assertTrue(await { "8/72" in band.commands && !app.features.health.syncer.status.value.running })
        go(Route.NightRecordings)
        coming(RecordingSyncer.State(receiving = recording(at("23:40", 1, "07:30")).id, percent = 40))
        assertSees("Recebendo a gravação da noite")
        assertSees("40% dela já está no celular.")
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
    fun `while the nights are being packed the page says so, and nobody asks twice`() {
        kept(ago = 1)
        open()
        go(Route.NightRecordings)
        assertSees("Exportar todas as noites")
        // Whoever reads a recording waits for this one to let go.
        synchronized(RecordingStore) {
            tap("Exportar todas as noites")
            assertSees("Exportando…")
            assertTrue("it can be asked again", SemanticsProperties.Disabled in find("Exportando…") { SemanticsActions.OnClick in it.config }.config)
        }
        assertSees("Exportar todas as noites")
        assertEquals(1, shared().size)
    }

    // ------------------------------------------------------------------ Deleting

    @Test
    fun `whoever deletes their sleep deletes the recordings of those nights too`() {
        kept(ago = 1)
        val old = kept(ago = 60)
        open()
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        tap("Apagar dados selecionados")
        tap("Apagar localmente")
        assertSees("Registros locais removidos: 1.")
        assertEquals("only the nights of the last 30 days", listOf(old.key), nights())
        tap("Tudo")
        tap("Apagar dados selecionados")
        tap("Apagar localmente")
        assertTrue(await { nights().isEmpty() })
    }
}
