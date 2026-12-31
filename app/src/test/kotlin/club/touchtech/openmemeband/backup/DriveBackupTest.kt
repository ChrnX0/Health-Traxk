package club.touchtech.openmemeband.backup

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import club.touchtech.openmemeband.backup.DriveBackup.Cause
import club.touchtech.openmemeband.data.KeyVault
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.LaidOut
import club.touchtech.openmemeband.health.LocalRecords
import club.touchtech.openmemeband.health.RecordKind
import club.touchtech.openmemeband.health.RecordTime
import club.touchtech.openmemeband.health.countOmron
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.omron.OmronEntry
import club.touchtech.openmemeband.omron.OmronReader
import club.touchtech.openmemeband.omron.PretendAir
import club.touchtech.openmemeband.omron.PretendOmron
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.ui.RealApp
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import com.google.android.gms.auth.api.identity.AuthorizationClient
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.tasks.Tasks
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.exception.ZipException
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * The automatic copy to Google Drive holds the whole history, 37 MB after one year of routes and 191 after five, and new data comes in all
 * day long. It goes once a day, over Wi-Fi, and one that was cut goes on from there. JUnit 4, for Robolectric.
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
        large.delete()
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

    /** Something large to copy, that no compression makes smaller, and that means nothing to the app. */
    private val large get() = File(app.filesDir, "face-previews/large.bin")

    private fun largeHistory() {
        history()
        large.apply { parentFile!!.mkdirs() }.writeBytes(Random(1).nextBytes(400_000))
    }

    /** Archives of copies that are in the phone. */
    private fun archives() = app.cacheDir.list()!!.filter { it.startsWith("drive-backup-") }

    /** The size of the one that is there, as the page writes it. */
    private fun archiveSize() = "${(File(app.cacheDir, archives().single()).length() / 1000.0).roundToInt()} kB"

    /** The copy of the day is cut in the middle. */
    private fun cutToday(copiedMinutesAgo: Long = 25 * 60) {
        history()
        turnedOn(copiedMinutesAgo)
        pretend.cutAfter = 3_000
        assertFalse(upload(Cause.NEW_DATA))
        assertEquals(1, archives().size)
    }

    /** The next copy is made anew, and doesn't finish the one before it. */
    private fun assertNextIsNew() {
        val before = System.currentTimeMillis()
        var inPhone = 0
        pretend.beforeOffer = { inPhone = archives().size }
        assertTrue(upload(Cause.NEW_DATA))
        assertTrue("it finished the one before it", drive.status.value.lastUpload!! >= before)
        assertEquals("with years of routes there is no room for two", 1, inPhone)
        assertEquals(emptyList<String>(), archives())
    }

    /** What waits to go was made so many minutes ago. */
    private fun madeMinutesAgo(minutes: Long) {
        val waiting = JSONObject(prefs.getString("unfinished", null)!!).put("made", System.currentTimeMillis() - minutes * 60_000)
        prefs.edit().putString("unfinished", waiting.toString()).commit()
        startAgain()
    }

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

    /** New data asks for no copy now. One may be waiting that was asked for before that. */
    private fun assertNewDataAsksForNone() {
        newData()
        works.cancelAllWork().result.get()
        newData()
        assertEquals(emptyList<NetworkType>(), waitingFor())
    }

    /** The networks that the copies waiting to go are waiting for. */
    private fun waitingFor(): List<NetworkType> =
        works.getWorkInfosByTag(DriveBackupWorker::class.java.name).get().filter { it.state == WorkInfo.State.ENQUEUED }.map { it.constraints.requiredNetworkType }

    /** Does what the waiting work would. False means that Android is to try again. */
    private fun upload(cause: Cause): Boolean = waitFor { drive.upload(cause) }

    /** The copy asked for. */
    private fun asked() = works.getWorkInfosForUniqueWork(ASKED).get().single { it.state != WorkInfo.State.SUCCEEDED }

    /** What Android does with the copy asked for: it runs it, unless a try has just failed and it is too soon for the next. */
    private fun androidRunsIt() = AtWork(ASKED).ends()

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
    private val noRoom = IOException("write failed: ENOSPC (No space left on device)")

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
        assertNewDataAsksForNone()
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
        assertSees("Última cópia")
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
        assertSees("Última cópia")
        pretend.files.clear()
        tap("Restaurar do Drive")
        assertSees("Nenhuma cópia encontrada nesta conta.")
        assertGone("Última cópia")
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
        assertSees("Última cópia")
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

    /** The copy is made here before it goes. Called a bad connection, nobody was told: that one mends itself. */
    @Test
    fun `a phone without room for the copy is told, and the copy goes once there is some`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        open()
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        pretend.beforeOffer = { throw noRoom }
        assertFalse("it isn't tried again", upload(Cause.NEW_DATA))
        val told = "Sem espaço no celular para preparar a cópia. Libere espaço para o próximo backup."
        assertSees(told)
        assertEquals(told, notice()?.extras?.getString("android.text"))
        pretend.beforeOffer = {}
        assertTrue(upload(Cause.NEW_DATA))
        assertGone(told)
        assertNull(notice())
    }

    @Test
    fun `a copy that finds no room as it comes back isn't called a bad one`() {
        history()
        turnedOn(copiedMinutesAgo = null)
        assertTrue(upload(Cause.ASKED))
        pretend.beforeDownload = { throw noRoom }
        open()
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        tap("Restaurar do Drive")
        type("Senha do backup", PASSWORD)
        tap("Conferir cópia")
        assertSees("Sem espaço no celular para restaurar. Nada mudou aqui.")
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
    fun `a copy cut in the middle goes on from there, also after the app was closed`() {
        largeHistory()
        turnedOn(copiedMinutesAgo = 25 * 60)
        pretend.cutAfter = 300_000
        assertFalse(upload(Cause.NEW_DATA))
        assertEquals(emptySet<String>(), pretend.files.keys)
        assertEquals(1, archives().size)
        pretend.overloaded = true
        assertFalse(upload(Cause.NEW_DATA))
        pretend.overloaded = false
        startAgain()
        assertTrue(upload(Cause.NEW_DATA))
        val (id, copy) = pretend.files.entries.single()
        assertTrue("${pretend.received} bytes sent for a copy of ${copy.size}", pretend.received < copy.size + PretendDrive.PIECE)
        assertTrue(opens(id, PASSWORD))
        assertEquals("the phone keeps what is in Drive", emptyList<String>(), archives())
    }

    @Test
    fun `a copy that took days to get there is told by when it was made, and the next one is due`() {
        cutToday(copiedMinutesAgo = 4 * 24 * 60)
        madeMinutesAgo(3 * 24 * 60)
        // Two days with no Wi-Fi: it goes over the phone's own network, and only what is left of it.
        assertTrue(upload(Cause.DAILY))
        assertTrue("it began again", pretend.received < pretend.files.values.single().size + PretendDrive.PIECE)
        repeat(2) {
            val days = (System.currentTimeMillis() - drive.status.value.lastUpload!!) / 86_400_000.0
            assertEquals("what came in since isn't in it", 3.0, days, 0.01)
            startAgain()
        }
        newData()
        assertEquals(listOf(NetworkType.UNMETERED), waitingFor())
    }

    @Test
    fun `after a week, when Drive has forgotten it, a copy that was cut isn't finished`() {
        cutToday()
        madeMinutesAgo(7 * 24 * 60)
        assertNextIsNew()
    }

    @Test
    fun `without its archive a copy that was cut is made anew, and isn't said to go on`() {
        cutToday()
        // Android empties the cache whenever it needs the room.
        File(app.cacheDir, archives().single()).delete()
        assertTrue(upload(Cause.NEW_DATA))
        assertTrue(opens(pretend.files.keys.single(), PASSWORD))
        cutToday()
        assertNotNull(drive.progress.value)
        File(app.cacheDir, archives().single()).delete()
        startAgain()
        assertNull(drive.progress.value)
    }

    @Test
    fun `how much went is noted a hundred times on the way, and not at each piece`() {
        history()
        large.apply { parentFile!!.mkdirs() }.writeBytes(Random(1).nextBytes(10_000_000))
        turnedOn(copiedMinutesAgo = 25 * 60)
        val noted = AtomicInteger()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == "unfinished") noted.incrementAndGet() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        assertTrue(upload(Cause.NEW_DATA))
        settle(500)
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
        assertTrue("$noted", noted.get() in 50..105)
    }

    @Test
    fun `a new password isn't left waiting for a copy that has the old one`() {
        history()
        turnedOn(copiedMinutesAgo = null)
        pretend.cutAfter = 3_000
        drive.enqueueNow()
        androidRunsIt()
        assertEquals(1, archives().size)
        waitFor { drive.enable(ANOTHER) }
        androidRunsIt()
        assertEquals(listOf(true), pretend.files.keys.map { opens(it, ANOTHER) })
    }

    @Test
    fun `what was erased doesn't go with a copy that was cut`() {
        val health = app.features.health
        val ways = listOf<suspend () -> Unit>(
            { LocalRecords(app, health.store).delete(RecordKind.SLEEP, RecordTime.ALL) },
            { health.others.forget() },
            { health.cpap.eraseNights() },
            { app.features.cycle.clearAll() },
            { somebodyElseOnTheScale() },
        )
        for (erase in ways) {
            cutToday()
            waitFor { erase() }
            assertEquals("the phone still has it", emptyList<String>(), archives())
            assertNextIsNew()
        }
    }

    /** The person says that they are another one on the scale, and what it measured of whoever they had picked before goes. */
    private suspend fun somebodyElseOnTheScale() = coroutineScope {
        val scale = PretendOmron(OmronModel.SCALE).apply { waitsForApp = true }
        repeat(2) { scale.weigh(it, LocalDateTime.now().minusDays(1), 61.0 + it) }
        val air = PretendAir(this).apply { calling += scale }
        val reader = OmronReader(OmronModel.SCALE, app, app.features.health.store, air, this)
        val who = reader.pair {} as OmronEntry.Who
        repeat(2) { assertNull(reader.choose(who, it)) }
        assertEquals("only what is of the second one", 1, app.features.health.store.countOmron(OmronModel.SCALE))
    }

    @Test
    fun `erased while a copy is going, it isn't there to go on with`() {
        largeHistory()
        turnedOn(copiedMinutesAgo = 25 * 60)
        pretend.stuckAt = 200_000
        drive.enqueueNow()
        val running = AtWork(ASKED)
        assertTrue(await { pretend.received > 100_000 })
        drive.onErased()
        running.stops()
        running.ends()
        assertEquals(emptyList<String>(), archives())
        pretend.stuckAt = null
        assertNextIsNew()
    }

    @Test
    fun `asked for again because it was cut, a copy goes on`() {
        largeHistory()
        turnedOn(copiedMinutesAgo = 25 * 60)
        pretend.cutAfter = 300_000
        drive.enqueueNow()
        androidRunsIt()
        assertEquals(DriveBackup.Issue.CONNECTION, drive.status.value.issue)
        drive.enqueueNow()
        androidRunsIt()
        assertTrue("it began again", pretend.received < pretend.files.values.single().size + PretendDrive.PIECE)
        assertEquals(null, drive.status.value.issue)
    }

    @Test
    fun `a copy asked for has all that came in until then`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        // The one of the day was cut. Then more came in, and someone about to change phones asks for a copy.
        pretend.cutAfter = 3_000
        assertFalse(upload(Cause.NEW_DATA))
        largeHistory()
        drive.enqueueNow()
        androidRunsIt()
        assertTrue("it lacks what came in", pretend.files.values.single().size > 400_000)
        // Neither does the one that was cut an hour ago do.
        large.delete()
        pretend.cutAfter = 3_000
        drive.enqueueNow()
        androidRunsIt()
        madeMinutesAgo(61)
        largeHistory()
        drive.enqueueNow()
        androidRunsIt()
        assertEquals(1, pretend.files.size)
        assertTrue("it lacks what came in", pretend.files.values.single().size > 400_000)
    }

    @Test
    fun `asked for while another try waits, a copy goes once`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        pretend.refusal = 503 to "backendError"
        drive.enqueueNow()
        androidRunsIt()
        pretend.refusal = null
        // New data and Wi-Fi came first. The one asked for has its next try minutes later.
        assertTrue(upload(Cause.NEW_DATA))
        prefs.edit().putLong("last_upload", System.currentTimeMillis() - 5 * 60_000).commit()
        startAgain()
        assertTrue(upload(Cause.ASKED))
        assertEquals(1, pretend.offered)
    }

    @Test
    fun `once Drive takes nothing more at an address the copy goes to another`() {
        largeHistory()
        turnedOn(copiedMinutesAgo = 25 * 60)
        pretend.cutAfter = 300_000
        assertFalse(upload(Cause.NEW_DATA))
        pretend.forgetSendings()
        assertFalse(upload(Cause.NEW_DATA))
        assertTrue(upload(Cause.NEW_DATA))
        val (id, copy) = pretend.files.entries.single()
        assertEquals(300_000L + copy.size, pretend.received)
        assertTrue(opens(id, PASSWORD))
    }

    @Test
    fun `a copy that Drive holds otherwise than it was sent doesn't count`() {
        history()
        turnedOn(copiedMinutesAgo = null)
        pretend.garbled = true
        assertTrue("all of it goes again and again", upload(Cause.NEW_DATA))
        assertEquals(null, drive.status.value.lastUpload)
        assertEquals(DriveBackup.Issue.CONNECTION, drive.status.value.issue)
        // Not before some hours went by.
        assertNewDataAsksForNone()
        pretend.garbled = false
        assertTrue(upload(Cause.NEW_DATA))
        assertTrue(drive.status.value.lastUpload != null)
        // It goes over the other, and nobody finds one that doesn't open.
        assertEquals(listOf(true), pretend.files.keys.map { opens(it, PASSWORD) })
    }

    @Test
    fun `a copy counts also when Drive doesn't say what it adds up to`() {
        history()
        turnedOn(copiedMinutesAgo = null)
        pretend.withoutSum = true
        assertTrue(upload(Cause.NEW_DATA))
        assertNotNull(drive.status.value.lastUpload)
    }

    @Test
    fun `Android stops a copy in the middle, and later it goes on`() {
        largeHistory()
        turnedOn(copiedMinutesAgo = 25 * 60)
        pretend.stuckAt = 200_000
        drive.enqueueNow()
        val running = AtWork(ASKED)
        assertTrue(await { pretend.received > 100_000 })
        running.stops()
        running.ends()
        assertTrue("its bytes still go", await { !pretend.busy })
        assertFalse(drive.status.value.busy)
        assertEquals("a stop is no failure", null, drive.status.value.issue)
        assertEquals(WorkInfo.State.ENQUEUED, asked().state)
        pretend.stuckAt = null
        assertTrue(upload(Cause.ASKED))
        val (id, copy) = pretend.files.entries.single()
        assertTrue("${pretend.received} bytes sent for a copy of ${copy.size}", pretend.received < copy.size + PretendDrive.PIECE)
        assertTrue(opens(id, PASSWORD))
    }

    private fun automatic() = nodes().single { words(it).startsWith("Backup automático") }.config[SemanticsProperties.ToggleableState] == ToggleableState.On

    /** "Desativar backup automático", "Desvincular conta" and "Fazer backup agora" had the arrow of a row that opens something, and did it at once. */
    @Test
    fun `only what opens something has an arrow on its page`() {
        turnedOn(copiedMinutesAgo = 25 * 60)
        open()
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        assertSees("Restaurar do Drive")
        val (opens, acts) = listOf("Escolher ou autorizar a conta novamente", "Restaurar do Drive") to listOf("Desvincular conta", "Fazer backup agora")
        val page = screen()
        // A line under a title may run to the edge of the card, where an arrow would stand: with an arrow, every text stops before it.
        fun arrow(title: String): Boolean {
            val row = rowSaying(title)
            val edge = row.boundsInRoot.right - 36 * row.layoutInfo.density.density
            return page.ink(title, -36, -16) > 0 && parts().none { SemanticsActions.GetTextLayoutResult in it.config && it.boundsInRoot.right > edge && it.boundsInRoot.center.y in row.boundsInRoot.top..row.boundsInRoot.bottom }
        }
        assertEquals("with an arrow", opens, (opens + acts).filter(::arrow))
        assertEquals("with a picture", opens + acts, (opens + acts).filter { page.ink(it, 16, 56) > 0 })
        assertTrue("the copy of each day is a switch, and it is on", automatic())
        // It explains, as the line under it does, and was larger and darker.
        val (scope, last) = listOf("O Drive guarda a cópia", "Última cópia").map { start -> texts().first { it.startsWith(start) } }
        assertEquals(colour(last), colour(scope))
        assertEquals(laid(last).layoutInput.style.fontSize, laid(scope).layoutInput.style.fontSize)
    }

    @Test
    fun `the copy of each day is turned on once it has a password`() {
        prefs.edit().clear().putString("email", PretendDrive.EMAIL).commit()
        startAgain()
        open()
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        assertSees("Backup automático")
        assertFalse(automatic())
        tap("Backup automático")
        assertSees("Ativar backup automático")
        tap("Cancelar")
        assertGone("Ativar backup automático")
        assertFalse("nobody gave a password", automatic())
    }

    @Test
    fun `its page tells how much went, and stops a copy that is going`() = stopped("Backup automático") { assertTrue("${texts()}", await { !automatic() }) }

    @Test
    fun `an account is let go while a copy goes to it`() = stopped("Desvincular conta") { assertSees("Vincular conta Google") }

    /** [button] ends a copy that is going, which the page then tells as [after] looks for. */
    private fun stopped(button: String, after: () -> Unit) {
        turnedOn(copiedMinutesAgo = 25 * 60)
        pretend.stuckAt = 200_000
        open()
        largeHistory()
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        tap("Fazer backup agora")
        val running = AtWork(ASKED)
        assertTrue(await { pretend.received > 100_000 })
        assertSees("Enviando: 197 kB de ${archiveSize()}")
        assertFalse("nothing was cut", sees("Já foram"))
        assertEquals(emptyList<String>(), badTexts() + unreadTexts())
        tap(button)
        // What WorkManager does with a work that is called off.
        assertTrue("it waits for the rest", await { works.getWorkInfosForUniqueWork(ASKED).get().single().state == WorkInfo.State.CANCELLED })
        running.stops()
        running.ends()
        after()
        assertGone("Enviando")
        assertGone("Processando…")
        assertEquals(emptyList<String>(), archives())
        assertEquals(emptySet<String>(), pretend.files.keys)
    }

    @Test
    fun `its page tells that a copy that was cut goes on`() {
        turnedOn(copiedMinutesAgo = 25 * 60)
        pretend.cutAfter = 200_000
        open(fontScale = 2f)
        largeHistory()
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        tap("Fazer backup agora")
        androidRunsIt()
        assertSees("Backup agendado.")
        val left = "Já foram 197 kB de ${archiveSize()}. O próximo envio continua daí."
        assertSees(left)
        assertFalse("nobody has to try again", sees("Não foi possível"))
        assertEquals(emptyList<String>(), badTexts() + unreadTexts())
        // The app that starts after this one was closed tells it too.
        startAgain()
        go(Tab.BAND)
        assertGone(left)
        go(Route.SettingsSub(SettingsPage.DRIVE_BACKUP))
        assertSees(left)
        tap("Fazer backup agora")
        androidRunsIt()
        assertGone("Já foram")
        assertSees("Última cópia")
    }

    @Test
    fun `turned off, or with another account, nothing of a copy that was cut is left`() {
        val another: suspend () -> Unit = { pretend.email = "another@example.com"; drive.connect(drive.authorize()) }
        for (end in listOf<suspend () -> Unit>({ drive.disable() }, { drive.disconnect() }, another)) {
            cutToday()
            waitFor { end() }
            assertEquals(emptyList<String>(), archives())
            assertEquals(null, prefs.getString("unfinished", null))
        }
    }

    @Test
    fun `what an app that was closed in the middle left behind goes away`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        File(app.cacheDir, "drive-backup-123.zip").writeText("of a version that kept none")
        assertTrue(upload(Cause.NEW_DATA))
        assertEquals(emptyList<String>(), archives())
    }

    @Test
    fun `a restored history doesn't finish the copy of the one before it`() {
        cutToday()
        DriveBackup.historyReplaced(app)
        startAgain()
        assertNextIsNew()
    }

    @Test
    fun `a full Drive isn't offered another copy at every change`() {
        history()
        turnedOn(copiedMinutesAgo = 25 * 60)
        pretend.full = true
        assertTrue(upload(Cause.NEW_DATA))
        assertEquals(DriveBackup.Issue.STORAGE_FULL, drive.status.value.issue)
        assertNull("none of it went", drive.progress.value)
        assertNewDataAsksForNone()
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
        /** The work of a copy asked for. */
        const val ASKED = "drive-backup-asked"
        const val PASSWORD = "a passphrase of the tests"
        const val ANOTHER = "another passphrase of theirs"
    }

    /** A history of some days, copied, and then one of its pages is damaged. The daily check finds it. */
    private fun copiedAndThenDamaged() {
        val store = app.features.health.store
        store.putMinutes(0, List(5_000) { MinuteSample(1_790_000_100L + it * 60, heartRate = 60 + it % 7) })
        turnedOn(copiedMinutesAgo = null)
        assertTrue(upload(Cause.ASKED))
        LaidOut(store).run { damage(rows("minutes").keys.elementAt(4)) }
        assertFalse(store.check())
        assertTrue(store.counts("minutes").values.single() in 4_000..4_999)
    }

    @Test
    fun `a history that lost something leaves alone the copy that still has it`() {
        copiedAndThenDamaged()
        val whole = pretend.files.getValue("new0")
        nextDay()
        assertTrue(upload(Cause.NEW_DATA))
        assertEquals(listOf("new0", "new1"), pretend.files.keys.toList())
        assertTrue("the only copy with the whole history is gone", whole.contentEquals(pretend.files.getValue("new0")))
        nextDay()
        assertTrue(upload(Cause.NEW_DATA))
        assertEquals("one more every day", listOf("new0", "new1"), pretend.files.keys.toList())
    }

    @Test
    fun `the damaged file goes with what the user erases`() {
        copiedAndThenDamaged()
        val aside = File(app.features.health.store.readableDatabase.path + ".damaged")
        assertTrue(aside.isDirectory)
        drive.onErased()
        assertFalse(aside.exists())
    }
}
