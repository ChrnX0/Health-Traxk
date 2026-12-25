package club.touchtech.openmemeband.backup

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.impl.Processor
import androidx.work.impl.StartStopToken
import androidx.work.impl.WorkManagerImpl
import androidx.work.impl.model.WorkGenerationalId
import club.touchtech.openmemeband.backup.DriveBackup.Cause
import club.touchtech.openmemeband.data.KeyVault
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.RealApp
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import com.google.android.gms.auth.api.identity.AuthorizationClient
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.tasks.Tasks
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.exception.ZipException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * The automatic copy to Google Drive holds the whole history, 17 MB after one year and 85 after five, and new data comes in all day long.
 * It goes once a day, over Wi-Fi. JUnit 4, for Robolectric.
 */
class DriveBackupTest : RealApp() {
    @get:Rule val pretend = PretendDrive()
    private val realGoogle = DriveBackup.google
    private val prefs get() = app.getSharedPreferences("drive_backup", Context.MODE_PRIVATE)
    private val drive get() = DriveBackup.get(app)
    private val works get() = WorkManager.getInstance(app)

    /** Whether the Google account lets the app into its Drive. A new password of the account ends that. */
    private var authorized = true

    @Before
    fun signIn() {
        SoftwareKeyStore.install()
        DriveBackup.google = {
            Proxy.newProxyInstance(AuthorizationClient::class.java.classLoader, arrayOf(AuthorizationClient::class.java)) { _, method, _ ->
                check(method.name == "authorize") { method.name }
                val scopes = if (authorized) listOf("https://www.googleapis.com/auth/drive.appdata") else emptyList()
                Tasks.forResult(AuthorizationResult(null, "token".takeIf { authorized }, null, scopes, null, null))
            } as AuthorizationClient
        }
        works.cancelAllWork().result.get()
    }

    @After
    fun signOut() {
        works.cancelAllWork().result.get()
        prefs.edit().clear().commit()
        startAgain()
        DriveBackup.google = realGoogle
    }

    /** The app keeps one for as long as it runs. The next one reads the settings again. */
    private fun startAgain() {
        DriveBackup::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
    }

    /** The automatic copy is on, and the last one went so many minutes ago, if any did. */
    private fun turnedOn(copiedMinutesAgo: Long?) {
        prefs.edit().clear().putString("email", PretendDrive.EMAIL).putString("password", KeyVault.seal(PASSWORD)).putBoolean("automatic", true)
            .apply { copiedMinutesAgo?.let { putLong("last_upload", System.currentTimeMillis() - it * 60_000) } }.commit()
        startAgain()
    }

    /** Something to copy, stored before the app was looking. */
    private fun history() = app.features.health.store.putMinutes(0, listOf(MinuteSample(1_790_000_000L, heartRate = 60)))

    /** The band sends a minute. Twice, because the app looks at the second only once it is done with the first. */
    private fun newData() {
        val seen = app.getSharedPreferences("health_connect_sync", Context.MODE_PRIVATE)
        repeat(2) {
            val before = seen.getLong("generation", 0)
            history()
            app.features.health.store.notifyChanged()
            assertTrue("the app didn't notice the new data", await { seen.getLong("generation", 0) > before })
        }
    }

    /** The networks that the copies waiting to go are waiting for. */
    private fun waitingFor(): List<NetworkType> =
        works.getWorkInfosByTag(DriveBackupWorker::class.java.name).get().filter { it.state == WorkInfo.State.ENQUEUED }.map { it.constraints.requiredNetworkType }

    private fun <T> waitFor(action: suspend () -> T): T {
        val going = CoroutineScope(Dispatchers.IO).async { action() }
        assertTrue("it never ended", await { going.isCompleted })
        return runBlocking { going.await() }
    }

    /** Does what the waiting work would. False means that Android is to try again. */
    private fun upload(cause: Cause): Boolean = waitFor { drive.upload(cause) }

    /** What Android does with the copy asked for: it runs it, unless a try has just failed and it is too soon for the next. */
    private fun androidRunsIt() {
        val all = works as WorkManagerImpl
        val waiting = works.getWorkInfosForUniqueWork("drive-backup-asked").get().single { it.state == WorkInfo.State.ENQUEUED }
        var over = false
        val processor = Processor(app, Configuration.Builder().build(), all.workTaskExecutor, all.workDatabase)
        processor.addExecutionListener { _, _ -> over = true }
        assertTrue(waitFor { processor.startWork(StartStopToken(WorkGenerationalId(waiting.id.toString(), waiting.generation))) })
        assertTrue("the copy never ended", await { over })
    }

    /** Whether the copy called [id] in the account opens with [password]. */
    private fun opens(id: String, password: String): Boolean {
        val there = File(app.cacheDir, "there.zip").apply { writeBytes(pretend.files.getValue(id)) }
        return try {
            AppBackup.stageRestoreEncrypted(app, there, password.toCharArray()) is AppBackup.RestoreResult.Staged
        } catch (_: ZipException) {
            false
        } finally {
            AppBackup.cancelStaged(app)
        }
    }

    private val notices get() = app.getSystemService(NotificationManager::class.java)

    /** The phone's notification that the copies stopped. */
    private fun notice(): Notification? =
        notices.activeNotifications.map { it.notification }.singleOrNull { it.extras.getString("android.title") == "Backup parado" }

    /** The last copy went yesterday. */
    private fun nextDay() {
        prefs.edit().putLong("last_upload", System.currentTimeMillis() - 25 * 3_600_000).remove("last_try").commit()
        startAgain()
    }

    @Test
    fun `new data soon after a copy asks for no other`() {
        turnedOn(copiedMinutesAgo = 5)
        newData()
        assertEquals(emptyList<NetworkType>(), waitingFor())
        assertTrue(upload(Cause.NEW_DATA))
        assertEquals(0, pretend.offered)
    }

    @Test
    fun `the day after it goes once and over wi-fi`() {
        turnedOn(copiedMinutesAgo = 25 * 60)
        newData()
        newData()
        assertEquals(listOf(NetworkType.UNMETERED), waitingFor())
        assertTrue(upload(Cause.NEW_DATA))
        assertEquals(1, pretend.files.size)
        works.cancelAllWork().result.get()
        newData()
        assertEquals(emptyList<NetworkType>(), waitingFor())
    }

    @Test
    fun `the first copy goes once there is something to copy`() {
        turnedOn(copiedMinutesAgo = null)
        assertTrue(upload(Cause.NEW_DATA))
        assertEquals(DriveBackup.Issue.EMPTY_HISTORY, drive.status.value.issue)
        newData()
        assertEquals(listOf(NetworkType.UNMETERED), waitingFor())
    }

    @Test
    fun `a copy the user asks for goes at once over any network`() {
        history()
        turnedOn(copiedMinutesAgo = 5)
        drive.enqueueNow()
        assertEquals(listOf(NetworkType.CONNECTED), waitingFor())
        assertTrue(upload(Cause.ASKED))
        assertTrue("a second tap", upload(Cause.ASKED))
        assertEquals(1, pretend.offered)
    }

    @Test
    fun `its page says when a copy goes and has a button for one now`() {
        turnedOn(copiedMinutesAgo = 5)
        open(fontScale = 2f)
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        assertSees("Uma cópia por dia, pelo Wi-Fi.")
        assertEquals(emptyList<String>(), badTexts() + unreadTexts())
        tap("Fazer backup agora")
        assertSees("Backup agendado.")
        assertEquals(listOf(NetworkType.CONNECTED), waitingFor())
    }

    @Test
    fun `a copy goes on coming back while the phone is turned`() {
        history()
        turnedOn(copiedMinutesAgo = null)
        assertTrue(upload(Cause.ASKED))
        val network = CountDownLatch(1)
        pretend.beforeDownload = { network.await(30, TimeUnit.SECONDS) }
        open()
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        tap("Restaurar do Drive")
        type("Senha do backup", PASSWORD)
        rotate()
        assertEquals("the password was lost", PASSWORD, typed("Senha do backup"))
        assertFalse("the password was written out", PASSWORD in savedState())
        tap("Conferir cópia")
        rotate()
        assertSees("Processando…")
        network.countDown()
        assertSees("Restaurar este backup?")
        rotate()
        assertSees("Restaurar este backup?")
        tap("Agora não")
        assertGone("Restaurar este backup?")
    }

    @Test
    fun `a copy asked for is said to wait only while it does`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        open()
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        tap("Fazer backup agora")
        assertSees("Backup agendado.")
        androidRunsIt()
        assertEquals(1, pretend.files.size)
        assertGone("Backup agendado.")
        assertSees("Último envio")
    }

    @Test
    fun `a copy left waiting is still told when the page is opened again`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        drive.enqueueNow()
        open()
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        assertSees("Backup agendado.")
    }

    @Test
    fun `asked for again after a failure it goes at once`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        pretend.refusal = 503 to "backendError"
        drive.enqueueNow()
        androidRunsIt()
        assertEquals(DriveBackup.Issue.CONNECTION, drive.status.value.issue)
        pretend.refusal = null
        drive.enqueueNow()
        androidRunsIt()
        assertEquals("the page says to try again, and trying does nothing", 1, pretend.files.size)
        assertEquals(null, drive.status.value.issue)
    }

    @Test
    fun `the copy opens with the password chosen last`() {
        history()
        turnedOn(copiedMinutesAgo = null)
        assertTrue(upload(Cause.ASKED))
        assertTrue(opens("new0", PASSWORD))
        waitFor { drive.disable() }
        waitFor { drive.enable(ANOTHER) }
        androidRunsIt()
        assertEquals(setOf("new0"), pretend.files.keys)
        assertTrue("only the password that was given up opens it", opens("new0", ANOTHER))
    }

    @Test
    fun `without a network the copy with the new password goes with the next new data`() {
        history()
        turnedOn(copiedMinutesAgo = null)
        assertTrue(upload(Cause.ASKED))
        waitFor { drive.disable() }
        waitFor { drive.enable(ANOTHER) }
        works.cancelAllWork().result.get()
        newData()
        assertEquals(listOf(NetworkType.UNMETERED), waitingFor())
        assertTrue(upload(Cause.NEW_DATA))
        assertTrue(opens("new0", ANOTHER))
    }

    @Test
    fun `once the account is authorized again the copy goes`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        authorized = false
        open()
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        tap("Fazer backup agora")
        androidRunsIt()
        assertSees("Autorize o acesso ao Drive novamente para continuar.")
        authorized = true
        tap("Escolher ou autorizar a conta novamente")
        assertGone("Autorize o acesso ao Drive novamente para continuar.")
        assertSees("Backup agendado.")
        androidRunsIt()
        assertEquals(1, pretend.files.size)
    }

    @Test
    fun `authorized again, a copy that nobody asked for still waits for wi-fi`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        authorized = false
        assertTrue(upload(Cause.NEW_DATA))
        authorized = true
        waitFor { drive.connect(drive.authorize()) }
        assertEquals(listOf(NetworkType.UNMETERED), waitingFor())
    }

    @Test
    fun `a restored history leaves the copy of the one before it alone`() {
        history()
        turnedOn(copiedMinutesAgo = null)
        val older = File(app.cacheDir, "older.zip")
        assertTrue(AppBackup.backup(app, Uri.fromFile(older)) > 0)
        app.features.health.store.putMinutes(0, List(900) { MinuteSample(1_790_000_100L + it * 60, heartRate = 60 + it % 7) })
        assertTrue(upload(Cause.ASKED))
        val whole = pretend.files.getValue("new0")
        app.features.health.store.close()
        assertTrue(AppBackup.stageRestore(app, Uri.fromFile(older)) is AppBackup.RestoreResult.Staged)
        File(app.noBackupFilesDir, "restore/.ready").writeText("1")
        AppBackup.applyPending(app)
        nextDay()
        assertTrue(upload(Cause.NEW_DATA))
        assertEquals(listOf("new0", "new1"), pretend.files.keys.toList())
        assertTrue("the only copy with the whole history is gone", whole.contentEquals(pretend.files.getValue("new0")))
        nextDay()
        assertTrue(upload(Cause.NEW_DATA))
        assertEquals("one more every day", listOf("new0", "new1"), pretend.files.keys.toList())
    }

    @Test
    fun `a copy deleted in Drive is not said to be there`() {
        history()
        turnedOn(copiedMinutesAgo = null)
        assertTrue(upload(Cause.ASKED))
        open()
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        assertSees("Último envio")
        pretend.files.clear()
        tap("Restaurar do Drive")
        assertSees("Nenhuma cópia encontrada nesta conta.")
        assertGone("Último envio")
        assertEquals("another one goes", listOf(NetworkType.UNMETERED), waitingFor())
    }

    @Test
    fun `the copy of another phone isn't taken for the one of this phone`() {
        history()
        turnedOn(copiedMinutesAgo = null)
        assertTrue(upload(Cause.ASKED))
        pretend.files["of another phone"] = ByteArray(9)
        waitFor { drive.copies() }
        assertTrue(drive.status.value.lastUpload != null)
        pretend.files.remove("new0")
        waitFor { drive.copies() }
        assertEquals(null, drive.status.value.lastUpload)
        // Which one is its own the app no longer knows after a restored backup, nor of a copy that an old version made.
        turnedOn(copiedMinutesAgo = 5)
        waitFor { drive.copies() }
        assertTrue(drive.status.value.lastUpload != null)
    }

    @Test
    fun `why nothing can be brought back is told once`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        authorized = false
        assertTrue(upload(Cause.NEW_DATA))
        open()
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        tap("Restaurar do Drive")
        settle(500)
        assertGone("Processando…")
        assertEquals(1, texts().count { it == "Autorize o acesso ao Drive novamente para continuar." })
    }

    @Test
    fun `a copy that stopped is told outside its page`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        open()
        go(Route.SettingsSub(SettingsPage.DATA_BACKUPS))
        assertSees("Último envio")
        authorized = false
        assertTrue(upload(Cause.NEW_DATA))
        assertSees("Autorize o acesso ao Drive novamente para continuar.")
        go(Tab.BAND)
        tap("Conexão e dados")
        assertSees("O backup no Google Drive parou")
        assertEquals("Autorize o acesso ao Drive novamente para continuar.", notice()?.extras?.getString("android.text"))
        openFrom(shadowOf(notice()!!.contentIntent).savedIntent)
        assertSees("Escolher ou autorizar a conta novamente")
        // Swiped away, it doesn't come back with every new data for as long as nothing changes.
        notices.cancelAll()
        assertTrue(upload(Cause.NEW_DATA))
        assertEquals(null, notice())
    }

    @Test
    fun `a copy that goes again is not said to have stopped`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        open()
        authorized = false
        assertTrue(upload(Cause.NEW_DATA))
        assertTrue(notice() != null)
        go(Tab.BAND)
        tap("Conexão e dados")
        assertSees("O backup no Google Drive parou")
        authorized = true
        assertTrue(upload(Cause.NEW_DATA))
        assertEquals(null, notice())
        assertGone("O backup no Google Drive parou")
        // Neither is one that was turned off, or that waits for a better connection.
        pretend.full = true
        nextDay()
        assertTrue(upload(Cause.NEW_DATA))
        assertTrue(notice() != null)
        waitFor { drive.disable() }
        assertEquals(null, notice())
        pretend.full = false
        turnedOn(copiedMinutesAgo = 25 * 60)
        pretend.refusal = 503 to "backendError"
        assertEquals(false, upload(Cause.NEW_DATA))
        assertEquals(null, notice())
    }

    @Test
    fun `without wi-fi for two days any network will do`() {
        history()
        turnedOn(copiedMinutesAgo = 47 * 60)
        assertTrue(upload(Cause.DAILY))
        assertEquals(0, pretend.offered)
        turnedOn(copiedMinutesAgo = 49 * 60)
        assertTrue(upload(Cause.DAILY))
        assertEquals(1, pretend.offered)
    }

    @Test
    fun `a full Drive isn't offered another copy at every change`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        pretend.full = true
        assertTrue(upload(Cause.NEW_DATA))
        assertEquals(DriveBackup.Issue.STORAGE_FULL, drive.status.value.issue)
        newData()
        assertEquals(emptyList<NetworkType>(), waitingFor())
        prefs.edit().putLong("last_try", System.currentTimeMillis() - 7 * 3_600_000).commit()
        newData()
        assertEquals("some hours later", listOf(NetworkType.UNMETERED), waitingFor())
    }

    @Test
    fun `what an earlier version left waiting counts as the daily look`() {
        assertEquals(Cause.DAILY, Cause.of(Data.EMPTY))
        Cause.entries.forEach { assertEquals(it, Cause.of(it.data)) }
    }

    @Test
    fun `a large copy may take its time on a slow network`() {
        val client = PretendDrive.real
        assertEquals("a limit for the whole upload", 0, client.callTimeoutMillis)
        assertTrue("no limit for a network gone silent", client.writeTimeoutMillis in 1..120_000 && client.readTimeoutMillis in 1..120_000)
    }

    private companion object {
        const val PASSWORD = "a passphrase of the tests"
        const val ANOTHER = "another passphrase of theirs"
    }
}
