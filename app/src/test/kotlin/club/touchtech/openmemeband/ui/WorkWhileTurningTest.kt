package club.touchtech.openmemeband.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.backup.PreferencesTransfer
import club.touchtech.openmemeband.health.ReadinessFeedbackStore
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.io.File
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** What the app is busy with when the phone is turned goes on, and what comes of it is told on the new screen. */
class WorkWhileTurningTest : RealApp() {
    @After
    fun nothingWaits() {
        AppBackup.cancelStaged(app)
        PreferencesTransfer.cancel(app)
    }

    /** [row] asks for a file, gets [file], and is still reading it when the phone is turned. The question that follows says [asks]. */
    private fun turnWhileReading(row: String, file: File, asks: String) {
        val picked = Uri.parse("content://files/1")
        val slow = CountDownLatch(1)
        shadowOf(app.contentResolver).registerInputStreamSupplier(picked) {
            slow.await(30, TimeUnit.SECONDS)
            file.inputStream()
        }
        go(Route.SettingsSub(SettingsPage.DATA_BACKUPS))
        tap(row)
        shadowOf(activity).receiveResult(shadowOf(activity).nextStartedActivityForResult.intent, Activity.RESULT_OK, Intent().setData(picked))
        settle(300)
        rotate()
        slow.countDown()
        assertSees(asks)
        rotate()
        assertSees(asks)
    }

    @Test
    fun `a backup that is still being read`() {
        open()
        val file = File(app.cacheDir, "backup.zip")
        AppBackup.backup(app, Uri.fromFile(file))
        turnWhileReading("Restaurar backup", file, asks = "Restaurar este backup?")
    }

    @Test
    fun `settings that are still being read`() {
        open()
        // With no setting changed there would be nothing in the file.
        ReadinessFeedbackStore.turnDown(app, LocalDate.now().toEpochDay())
        val file = File(app.cacheDir, "settings.zip")
        PreferencesTransfer.export(app, Uri.fromFile(file))
        turnWhileReading("Restaurar só os ajustes", file, asks = "Os ajustes do arquivo substituem os deste celular")
    }
}
