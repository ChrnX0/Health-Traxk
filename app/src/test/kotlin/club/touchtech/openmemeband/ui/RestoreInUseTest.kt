package club.touchtech.openmemeband.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.backup.BackupEntries
import club.touchtech.openmemeband.backup.PreferencesTransfer
import club.touchtech.openmemeband.endProcess
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** A backup restored by hand, from its row to the app that opens again. JUnit 4, for Robolectric. */
class RestoreInUseTest : RealUse() {
    private val chosen = Uri.parse("content://files/chosen")
    private val copy by lazy { File(app.cacheDir, "copy.zip") }

    /** What the app keeps for a restore, by its name. */
    private fun waiting(name: String) = File(app.noBackupFilesDir, name)

    private fun choose(row: String) {
        shadowOf(app.contentResolver).registerInputStreamSupplier(chosen) { copy.inputStream() }
        go(Route.SettingsSub(SettingsPage.DATA_BACKUPS))
        tap(row)
        shadowOf(activity).receiveResult(shadowOf(activity).nextStartedActivityForResult.intent, Activity.RESULT_OK, Intent().setData(chosen))
    }

    /** Whether the last tap ends the app, which then opens again with what was restored. */
    private fun startsOver(tap: () -> Unit): Boolean {
        var ended = false
        val end = endProcess
        endProcess = { ended = true }
        try {
            tap()
        } finally {
            endProcess = end
        }
        return ended
    }

    /** Whoever restores it gives up what is here for it, and has to know that before. */
    @Test
    fun `a backup with a damaged history says so before it takes the place of the one here`() {
        app.features.health.store.putMinutes(0, List(5_000) { MinuteSample(1_790_000_100L + it * 60, steps = 7) })
        assertTrue(AppBackup.backup(app, Uri.fromFile(copy)) > 0)
        open()
        for (damaged in listOf(false, true)) {
            if (damaged) BackupEntries.damage(copy)
            choose("Restaurar backup")
            assertSees("Restaurar este backup?")
            assertEquals(damaged, sees("Uma parte do histórico deste backup está danificada. O que dá para ler volta, e alguma medida pode faltar."))
            tap("Agora não")
            assertGone("Restaurar este backup?")
        }
    }

    /** What was unpacked may have taken the last of the room. */
    @Test
    fun `the last tap of a restore asks for no room`() {
        app.getSharedPreferences("phone_gps", Activity.MODE_PRIVATE).edit().putBoolean("made", true).commit()
        open()
        val files = listOf(Triple("Restaurar backup", "restore", "Agora não"), Triple("Restaurar só os ajustes", "restore-preferences", "Cancelar"))
        for ((row, folder, back) in files) {
            if (folder == "restore") AppBackup.backup(app, Uri.fromFile(copy)) else PreferencesTransfer.export(app, Uri.fromFile(copy))
            choose(row)
            assertSees("Restaurar e reiniciar")
            Files.createSymbolicLink(waiting("$folder/.ready").toPath(), Path.of("/dev/full"))
            assertTrue(row, startsOver { tap("Restaurar e reiniciar") })
            assertTrue(row, waiting("$folder/.ready").isFile)
            // Pressed once more, there is nothing left to confirm.
            assertFalse(row, startsOver { tap("Restaurar e reiniciar") })
            assertSees("Não deu para restaurar. Nada mudou aqui.")
            tap(back)
            assertGone("Não deu para restaurar. Nada mudou aqui.")
        }
    }

    /** It has started over as if it had been restored. */
    @Test
    fun `a restore that couldn't be done says so as the app opens again`() {
        assertTrue(AppBackup.backup(app, Uri.fromFile(copy)) > 0)
        open()
        choose("Restaurar backup")
        assertTrue(startsOver { tap("Restaurar e reiniciar") })
        // A name that leads nowhere, where the folder for the files from before has to be.
        Files.createSymbolicLink(waiting("restore-rollback").toPath(), waiting("nowhere").toPath())
        closedByAndroid()
        open()
        assertSees("Não deu para restaurar. Nada mudou aqui.")
        assertFalse(waiting("restore").exists())
        AppBackup.undone.value = IOException("write failed", IOException("No space left on device"))
        assertSees("Sem espaço no celular para restaurar. Nada mudou aqui.")
        assertSees("Liberar espaço")
        assertGone("Sem espaço no celular para restaurar. Nada mudou aqui.")
        rotate()
        settle(3_000)
        assertFalse("it was told", sees("Sem espaço no celular para restaurar. Nada mudou aqui."))
    }
}
