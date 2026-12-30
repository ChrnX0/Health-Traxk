package club.touchtech.openmemeband.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.core.content.edit
import club.touchtech.openmemeband.airsense.AirSenseMemory
import club.touchtech.openmemeband.backup.AppBackup.RestoreResult
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.DamagedHistory
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.JsonFile
import club.touchtech.openmemeband.health.LaidOut
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.RealApp
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** What goes into a backup's file, and what is said of one that this version can't take. JUnit 4, for Robolectric. */
class BackupFileTest : RealApp() {
    private val copy by lazy { File(app.cacheDir, "copy.zip") }

    /** Everything in a backup made now, by name. */
    private fun backUp(): Map<String, ByteArray> {
        assertTrue(AppBackup.backup(app, Uri.fromFile(copy)) > 0)
        return BackupEntries.of(copy)
    }

    /** What the app makes of a backup with these [entries]. */
    private fun read(entries: Map<String, ByteArray>): RestoreResult {
        BackupEntries.write(copy, entries)
        val uri = Uri.fromFile(copy)
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { copy.inputStream() }
        return AppBackup.stageRestore(app, uri).also {
            unpacked = staging.walkTopDown().filter { it.isFile }.map { it.relativeTo(staging).invariantSeparatorsPath }.toSet()
            AppBackup.cancelStaged(app)
        }
    }

    /** What the last one read would have put on the phone. */
    private var unpacked = emptySet<String>()
    private val staging by lazy { File(app.noBackupFilesDir, "restore") }

    @Test
    fun `one that holds more than this version knows of is from a newer one`() {
        File(app.filesDir, "sport_zones.json").writeText("{}")
        val entries = backUp()
        assertTrue(read(entries) is RestoreResult.Staged)

        assertEquals(RestoreResult.TooNew, read(BackupEntries.with(entries, "files/made_later.json", "{}".toByteArray())))

        assertEquals("one of its files is missing", RestoreResult.NotABackup, read(entries - "files/sport_zones.json"))
        assertEquals("one of its files is another", RestoreResult.NotABackup, read(entries + ("files/sport_zones.json" to "[]".toByteArray())))
    }

    /** To be brought back it needs a second file, for all that can still be read. */
    @Test
    fun `a damaged one is no less a backup where there is no room to mend it`() {
        app.features.health.store.putMinutes(0, List(5_000) { MinuteSample(1_790_000_100L + it * 60, steps = 7) })
        backUp()
        BackupEntries.damage(copy)
        val uri = Uri.fromFile(copy)
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { copy.inputStream() }
        assertEquals(RestoreResult.NoRoom, AppBackup.stageRestore(app, uri) { 0L })
        assertFalse("nothing of it stays", staging.exists())
        assertTrue(AppBackup.stageRestore(app, uri) is RestoreResult.Staged)
        AppBackup.cancelStaged(app)
    }

    @Test
    fun `what is only in memory yet goes into the backup too`() {
        val zones = JsonFile("sport_zones.json")
        // The phone lets nobody write it for now: a folder is where its next copy goes.
        val inTheWay = File(app.filesDir, "sport_zones.json.new/x").apply { mkdirs() }.parentFile!!
        zones.edit(app) { it.put("a", 1) }
        assertFalse(File(app.filesDir, "sport_zones.json").exists())
        inTheWay.deleteRecursively()
        assertEquals("""{"a":1}""", backUp().getValue("files/sport_zones.json").decodeToString())
    }

    @Test
    fun `one that holds what the app no longer keeps is taken, and that is let go of`() {
        val name = "shared_prefs/star_nudge.xml"
        val entries = backUp()
        assertTrue("nobody keeps it any more", name !in entries)
        val older = BackupEntries.with(entries, name, "<map />".toByteArray())

        val taken = read(older)
        assertTrue("$taken", taken is RestoreResult.Staged)
        assertTrue("$unpacked", "databases/health.db" in unpacked && name !in unpacked)
        assertEquals("it came damaged, and so may the rest have", RestoreResult.NotABackup, read(older + (name to "<map".toByteArray())))
        assertEquals("it is missing", RestoreResult.NotABackup, read(older - name))
    }

    @Test
    fun `an app closed in the middle of a backup or of a restore leaves nothing behind`() {
        val left = listOf("backup-123/databases/health.db", "restore-archive-123.zip", "drive-restore-123.zip", "phone-move-123.zip")
            .map { File(app.cacheDir, it).apply { parentFile!!.mkdirs() }.apply { writeText("the whole history") } }
        // A copy on its way to Google Drive goes on.
        val going = File(app.cacheDir, "drive-backup-123.zip").apply { writeText("a copy") }
        AppBackup.applyPending(app)
        assertEquals(emptyList<File>(), left.filter { it.exists() })
        assertEquals(false, File(app.cacheDir, "backup-123").exists())
        assertTrue(going.delete())
    }

    /** One page with minutes of [store] is damaged, and nobody has read it since. How many minutes were on it. */
    private fun damage(store: HealthStore): Int {
        store.putMinutes(0, List(5_000) { MinuteSample(1_790_000_100L + it * 60, steps = 7) })
        val laid = LaidOut(store)
        val (page, minutes) = laid.rows("minutes").entries.elementAt(4)
        laid.damage(page)
        return minutes
    }

    @Test
    fun `a damaged page that nobody has met yet doesn't go into a backup`() {
        val lost = damage(app.features.health.store)
        val copied = File(app.cacheDir, "copied.db").apply { writeBytes(backUp().getValue("databases/health.db")) }
        assertTrue("the backup is as damaged as the history", DamagedHistory.sound(copied))
        val minutes = SQLiteDatabase.openDatabase(copied.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT count(*) FROM minutes", null).use { it.moveToFirst(); it.getInt(0) }
        }
        assertEquals(5_000 - lost, minutes)
    }

    @Test
    fun `a restored backup leaves nothing of a damaged history`() {
        val whole = backUp()
        // Where a restore puts the history. The app's own store may still have the place of the test before this one.
        val store = HealthStore(app)
        val aside = File(app.getDatabasePath("health.db").path + ".damaged")
        damage(store)
        assertEquals(false, store.check())
        assertTrue(store.counts("minutes").values.single() > 4_000)
        assertTrue("the damaged file is kept", aside.isDirectory)
        assertEquals(DamagedHistory.State.SOME_LOST, HealthStore(app).damaged.state.value)
        store.close()

        BackupEntries.write(copy, whole)
        assertTrue(AppBackup.stageRestore(app, Uri.fromFile(copy)) is RestoreResult.Staged)
        File(app.noBackupFilesDir, "restore/.ready").writeText("1")
        AppBackup.applyPending(app)
        assertEquals(false, aside.exists())
        assertEquals(null, HealthStore(app).damaged.state.value)
        assertEquals(false, HealthStore(app).damaged.reread)
    }

    /** It may be all that there is of those days: the page costs what was on it, and not the rest. */
    @Test
    fun `one made of a damaged history gives back all that can be read, and says that something is missing`() {
        app.features.health.store.putMinutes(0, List(5_000) { MinuteSample(1_790_000_100L + it * 60, steps = 7) })
        backUp()
        val lost = BackupEntries.damage(copy)
        val read = AppBackup.stageRestore(app, Uri.fromFile(copy))
        assertTrue("$read", read is RestoreResult.Staged && read.summary.lacks)
        File(app.noBackupFilesDir, "restore/.ready").writeText("1")
        AppBackup.applyPending(app)
        val restored = HealthStore(app)
        assertEquals(5_000 - lost, restored.counts("minutes").values.sum())
        assertEquals(DamagedHistory.State.SOME_LOST, restored.damaged.state.value)
        assertTrue("the band's own files may have it", restored.damaged.reread)
        assertTrue("the last copy on Drive may be better", restored.damaged.lacking)
        restored.close()
    }

    /** What the CPAP or myAir told since that backup is no longer here, and neither of them tells the same thing twice by itself. */
    @Test
    fun `the nights of the CPAP that a restored backup lacks are asked for again`() {
        val whole = backUp()
        val myAir = app.getSharedPreferences("myair", Context.MODE_PRIVATE)
        myAir.edit { putLong("read_day", 20_000); putLong("tried_at", 1_790_000_000) }
        AirSenseMemory(product = "AirSense 11 AutoSet", from = 1_790_000_000, readAt = 1_790_000_000, first = 20_000).keep(app)
        // At a start nobody has opened the history yet.
        app.features.health.store.close()
        try {
            BackupEntries.write(copy, whole)
            assertTrue(AppBackup.stageRestore(app, Uri.fromFile(copy)) is RestoreResult.Staged)
            File(app.noBackupFilesDir, "restore/.ready").writeText("1")
            AppBackup.applyPending(app)
            assertEquals(emptySet<String>(), myAir.all.keys)
            assertEquals(AirSenseMemory(product = "AirSense 11 AutoSet", first = 20_000), AirSenseMemory.of(app))
        } finally {
            myAir.edit { clear() }
            AirSenseMemory.clear(app)
        }
    }
}
