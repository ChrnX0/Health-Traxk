package club.touchtech.openmemeband.backup

import android.content.Context
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import club.touchtech.openmemeband.backup.DriveBackup.Cause
import club.touchtech.openmemeband.data.KeyVault
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.RealApp
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import com.google.android.gms.auth.api.identity.AuthorizationClient
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.tasks.Tasks
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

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

    @Before
    fun signIn() {
        SoftwareKeyStore.install()
        DriveBackup.google = {
            Proxy.newProxyInstance(AuthorizationClient::class.java.classLoader, arrayOf(AuthorizationClient::class.java)) { _, method, _ ->
                check(method.name == "authorize") { method.name }
                Tasks.forResult(AuthorizationResult(null, "token", null, listOf("https://www.googleapis.com/auth/drive.appdata"), null, null))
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

    /** Does what the waiting work would. False means that Android is to try again. */
    private fun upload(cause: Cause): Boolean {
        val going = CoroutineScope(Dispatchers.IO).async { drive.upload(cause) }
        assertTrue("the copy never ended", await { going.isCompleted })
        return runBlocking { going.await() }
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
    }
}
