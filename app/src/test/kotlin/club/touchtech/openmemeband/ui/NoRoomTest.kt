package club.touchtech.openmemeband.ui

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.storage.StorageManager
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.backup.ChosenDocuments
import club.touchtech.openmemeband.backup.PreferencesTransfer
import club.touchtech.openmemeband.data.ShadowPdf
import club.touchtech.openmemeband.data.noRoomFor
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A phone without room for the file that was asked for. That it's this has to be said, and not that the backup is no backup or that the connection is
 * bad: only so does anyone know what to do. And what couldn't be finished goes: it holds the last of the room, under the name of a good file.
 */
class NoRoomTest : InTheMorning() {
    private val shared get() = File(app.cacheDir, "shared")

    private fun saysNoRoom(text: String) {
        assertSees(text)
        tap("Liberar espaço")
        assertTrue("nothing opened", await { generateSequence { shadowOf(app).nextStartedActivity }.any { it.action == StorageManager.ACTION_MANAGE_STORAGE } })
    }

    @Test
    fun `a file to share that finds no room says so, and none of it stays`() {
        noRoomFor(File(shared, "health-traxk-health-csv.zip.tmp"))
        noRoomFor(File(shared, "health-traxk-activity-files.zip.tmp"))
        open()
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        for (row in listOf("Exportar em CSV", "Compartilhar arquivos")) {
            tap(row)
            saysNoRoom("Sem espaço no celular. O arquivo não foi exportado.")
        }
        assertEquals(emptyList<String>(), shared.list().orEmpty().toList())
        // Anything else isn't put down to the room.
        File(shared, "health-traxk-health-csv.zip/x").mkdirs()
        tap("Exportar em CSV")
        assertSees("Não foi possível exportar o arquivo.")
        assertFalse(sees("Liberar espaço"))
    }

    @Test
    fun `so does the file of a workout`() {
        val start = at("06:00", 1)
        val zone = java.time.ZoneId.systemDefault().rules.getOffset(Instant.now())
        store.writableDatabase.insertOrThrow("workouts", null, ContentValues().apply {
            for ((name, value) in listOf("start" to start, "end_ts" to start + 1_800, "tz" to zone.totalSeconds.toLong(), "sport" to 308L, "file_subtype" to 8L, "duration_s" to 1_800L)) put(name, value)
        })
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT).format(Instant.ofEpochSecond(start).atOffset(ZoneOffset.ofTotalSeconds(zone.totalSeconds)))
        noRoomFor(File(shared, "workout-$stamp.tcx.tmp"))
        open()
        go(Route.Workout(start))
        tap("Exportar GPX, TCX ou FIT")
        tap("TCX Compartilhar como TCX")
        tap("Compartilhar como TCX")
        saysNoRoom("Sem espaço no celular. O arquivo não foi exportado.")
        assertEquals(emptyList<String>(), shared.list().orEmpty().toList())
    }

    /** Its name has the second in which it was asked for. */
    @Test
    fun `so does the report of what the app did`() {
        open()
        go(Route.SettingsSub(SettingsPage.DIAGNOSTICS))
        val now = LocalDateTime.now()
        val name = DateTimeFormatter.ofPattern("'health-traxk-log-'yyyyMMdd-HHmmss'.txt.tmp'", Locale.ROOT)
        for (second in 0L..180) noRoomFor(File(shared, now.plusSeconds(second).format(name)))
        tap("Compartilhar relatório")
        saysNoRoom("Sem espaço no celular. O arquivo não foi exportado.")
    }

    /** It had nothing to do with the connection, which was what it told to look at. */
    @Test
    fun `a sleep report that wasn't shared doesn't blame the connection`() {
        night(0, "23:00" to "07:00")
        open()
        go(Route.Sleep())
        tap("Perguntar sobre esta noite")
        noRoomFor(File(shared, "health-traxk-sono.md.tmp"))
        tap("Exportar relatório para Codex ou Antigravity")
        assertSees("Sem espaço no celular. O arquivo não foi exportado.")
        assertEquals(emptyList<String>(), shared.list().orEmpty().toList())
        File(shared, "health-traxk-sono.md/x").mkdirs()
        tap("Exportar relatório para Codex ou Antigravity")
        assertSees("Não foi possível exportar o arquivo.")
        assertFalse(sees("Confira a conexão"))
    }

    /** The name of its file is drawn, so nothing can lie in the way of it: here it's the writing itself that fails. */
    @Test
    @Config(shadows = [ShadowPdf::class])
    fun `nor does a health report leave anyone guessing`() {
        night(0, "23:00" to "07:00")
        open()
        tap("Todas")
        tap("Relatório de saúde em PDF")
        tap("Revisar relatório")
        val told = listOf(
            IOException("write failed: ENOSPC (No space left on device)") to "Sem espaço no celular. O arquivo não foi exportado.",
            IOException("broken") to "Não foi possível criar ou compartilhar o PDF. Tente novamente.",
        )
        try {
            for ((refusal, text) in told) {
                ShadowPdf.refusal = refusal
                tap("Compartilhar PDF")
                assertSees(text)
            }
        } finally {
            ShadowPdf.refusal = null
        }
        assertEquals(emptyList<String>(), File(shared, "health-reports").list().orEmpty().toList())
    }

    private val chosen = Uri.parse("content://files/chosen")

    private fun choose(row: String) {
        tap(row)
        shadowOf(activity).receiveResult(shadowOf(activity).nextStartedActivityForResult.intent, Activity.RESULT_OK, Intent().setData(chosen))
    }

    /** Whoever reads that a good backup is none may well throw it away. */
    @Test
    fun `a good backup stays one on a phone without room for it`() {
        val copy = File(app.cacheDir, "copy.zip")
        assertTrue(AppBackup.backup(app, Uri.fromFile(copy)) > 0)
        app.getSharedPreferences("phone_gps", Context.MODE_PRIVATE).edit().putBoolean("made", true).commit()
        val settings = File(app.cacheDir, "settings.zip")
        assertTrue(PreferencesTransfer.export(app, Uri.fromFile(settings)) > 0)
        open()
        go(Route.SettingsSub(SettingsPage.DATA_BACKUPS))
        val files = listOf(
            Triple("Restaurar backup", copy, "restore/databases/health.db"),
            Triple("Restaurar só os ajustes", settings, "restore-preferences/shared_prefs/phone_gps.xml"),
        )
        for ((row, file, place) in files) {
            // It is unpacked in a folder that is made anew each time, before the file is opened.
            shadowOf(app.contentResolver).registerInputStreamSupplier(chosen) {
                noRoomFor(File(app.noBackupFilesDir, place))
                file.inputStream()
            }
            choose(row)
            saysNoRoom("Sem espaço no celular para restaurar. Nada mudou aqui.")
            assertFalse("$row left something behind", File(app.noBackupFilesDir, place.substringBefore('/')).exists())
        }
    }

    /** Cut short it can't be restored, and it lay there with the name and the day of a good one. */
    @Test
    fun `a backup that didn't fit isn't left there`() {
        val documents = ChosenDocuments.begin()
        open()
        go(Route.SettingsSub(SettingsPage.DATA_BACKUPS))
        for ((i, row) in listOf("Criar backup", "Exportar só os ajustes").withIndex()) {
            shadowOf(app.contentResolver).registerOutputStream(chosen, FileOutputStream("/dev/full"))
            choose(row)
            saysNoRoom("Sem espaço no celular. O backup não foi salvo.")
            assertEquals("$row: what is left", List(i + 1) { chosen }, documents.deleted)
        }
        // A folder of the internet's may let go in the middle of it.
        shadowOf(app.contentResolver).registerOutputStream(chosen, object : OutputStream() {
            override fun write(b: Int) = throw IOException("Broken pipe")
        })
        choose("Criar backup")
        assertSees("Não foi possível salvar o backup.")
        assertEquals(List(3) { chosen }, documents.deleted)
    }
}
