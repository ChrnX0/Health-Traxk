package club.touchtech.openmemeband.ui

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.core.content.edit
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.backup.BackupEntries
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SavedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthIngest
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.before18
import club.touchtech.openmemeband.health.breathing
import club.touchtech.openmemeband.health.hrv
import club.touchtech.openmemeband.health.nightFile
import club.touchtech.openmemeband.health.putRaw
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers

/** The app's backup put back on another phone, or on this one after more was done here. */
class RestoredPhoneTest : RealUse() {
    private val copy by lazy { File(app.cacheDir, "copy.zip") }
    private lateinit var paired: SavedBand

    private fun backUp() {
        assertTrue(AppBackup.backup(app, Uri.fromFile(copy)) > 0)
    }

    /** The backup is chosen and confirmed, and the app starts again: on this phone, or on [another] where it has just been installed. */
    private fun restore(another: Boolean) {
        paired = runBlocking { app.bandManager.settings.settings.first().band!! }
        val uri = Uri.fromFile(copy)
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { copy.inputStream() }
        closedByAndroid {
            app.features.health.store.close()
            // The app that starts now opens the database of its own files. The store there is may be that of an earlier test, with a file elsewhere.
            ReflectionHelpers.setStaticField(HealthStore::class.java, "instance", null)
            if (another) freshlyInstalled()
            val read = AppBackup.stageRestore(app, uri)
            assertTrue("$read", read is AppBackup.RestoreResult.Staged)
            File(app.noBackupFilesDir, "restore/.ready").writeText("1")
            // Android keeps what it has read of the settings for as long as the process lives, and this one goes on.
            ReflectionHelpers.setStaticField(Class.forName("android.app.ContextImpl"), "sSharedPrefsCache", null)
        }
    }

    private fun freshlyInstalled() {
        startEmpty()
        app.features.health.store.close()
        File(app.dataDir, "shared_prefs").listFiles()?.forEach { it.delete() }
        @Suppress("UNCHECKED_CAST")
        val saved = Class.forName("club.touchtech.openmemeband.data.BandSettingsRepositoryKt")
            .getDeclaredMethod("getBandDataStore", Context::class.java).apply { isAccessible = true }.invoke(null, app) as DataStore<Preferences>
        runBlocking { saved.edit { it.clear() } }
    }

    /** What the restored app asks for: which band it is, and its key. */
    private fun setTheBandUp() {
        open(width = 384)
        runBlocking { app.bandManager.settings.saveBand(paired) }
        go(Route.Setup)
        type("Cole ou digite a chave", "00112233445566778899aabbccddeeff")
        tap("Salvar e conectar")
        connected()
    }

    private fun check() = find(CHECK) { it.config.contains(SemanticsProperties.ToggleableState) }

    private fun isOn() = check().config[SemanticsProperties.ToggleableState] == ToggleableState.On

    private fun flipTheCheck() {
        check().config[SemanticsActions.OnClick].action!!()
        settle(600)
        assertSees(TAKEN)
    }

    /** 1 once the band checks, 2 once it was told not to. */
    private fun checks() = Message(band.heartRate.inUse).int(10)

    @Test
    fun `the check for an irregular rhythm comes along to another phone`() {
        useAtRest()
        go(Route.SettingsSub(SettingsPage.HEART_RATE))
        flipTheCheck()
        assertEquals(1, checks())
        backUp()
        restore(another = true)
        setTheBandUp()
        go(Route.SettingsSub(SettingsPage.HEART_RATE))
        assertSees(CHECK)
        assertTrue("the band goes on checking: ${texts().distinct().take(60)}", await { isOn() })
        assertSees(TAKEN)
        assertEquals(1, checks())
    }

    /** From before the app looked at what it copied. What the band sent is in the backup too, and has most of what was on the page. */
    @Test
    fun `a backup with a damaged page comes back, and the band's files fill the gap`() {
        val now = System.currentTimeMillis() / 60_000 * 60
        for (at in now - 2 * 86_400..now step 60) band.memory.minutes[at] = BandMinute(steps = 12, heartRate = 71)
        useAtRest()
        val minutes = { app.features.health.store.counts("minutes").values.sum() }
        assertTrue(await { minutes() > 2_000 })
        settle(5_000)
        val whole = minutes()
        backUp()
        assertTrue(BackupEntries.damage(copy) > 0)
        restore(another = true)
        open()
        assertSees("O seu histórico foi recuperado")
        assertTrue("${minutes()} of $whole", await { minutes() == whole })
    }

    @Test
    fun `an older backup does not bring back what was turned off since`() {
        useAtRest()
        go(Route.SettingsSub(SettingsPage.HEART_RATE))
        flipTheCheck()
        backUp()
        flipTheCheck()
        assertTrue(await { checks() == 2 })
        restore(another = false)
        open(width = 384)
        connected()
        go(Route.SettingsSub(SettingsPage.HEART_RATE))
        assertSees(CHECK)
        settle(2_000)
        assertFalse("the band was told to stop", isOn())
        assertEquals(2, checks())
    }

    /** Makes the copy the one that a version with schema 17 would have written: its database is as it was then. */
    private fun fromBefore18() {
        val name = "databases/health.db"
        val entries = BackupEntries.of(copy)
        val database = File(app.cacheDir, "older.db").apply { writeBytes(entries.getValue(name)) }
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.before18()
            it.version = 17
        }
        val older = database.readBytes()
        val manifest = JSONObject(entries.getValue(BackupEntries.MANIFEST).decodeToString()).put("databaseVersion", 17)
        manifest.getJSONObject("sha256").put(name, BackupEntries.sha256(older))
        BackupEntries.write(copy, entries + mapOf(name to older, BackupEntries.MANIFEST to manifest.toString().toByteArray()))
    }

    @Test
    fun `the nights of an older backup come back with their own breathing and variability, not with what once passed for them`() {
        useAtRest()
        val once = app.getSharedPreferences("activity_sync", Context.MODE_PRIVATE)
        assertTrue(await { once.getBoolean(WORKED_OUT, false) })
        val start = System.currentTimeMillis() / 1000 - 30 * 3_600
        val file = nightFile(start, moves = listOf(3_600)) { 14.0 }
        app.features.health.store.putRaw(file)
        HealthIngest(app.features.health.store).ingest(file)
        fun variability() = app.features.health.store.hrv(0, Long.MAX_VALUE).map { it.rmssd }
        val varied = variability()
        assertEquals(1, varied.size)
        once.edit(commit = true) { remove(WORKED_OUT) }
        backUp()
        fromBefore18()
        // This phone has worked out the breathing of its nights since.
        once.edit(commit = true) { putBoolean(WORKED_OUT, true) }
        restore(another = false)
        open(width = 384)
        fun nights() = app.features.health.store.breathing(0, Long.MAX_VALUE)
        val right = await { nights().singleOrNull()?.let { abs(it.rate - 14.0) < 0.3 } == true }
        assertTrue("${nights()}", right)
        val alike = await { variability() == varied }
        assertTrue("${variability()}, not $varied", alike)
    }

    private companion object {
        const val WORKED_OUT = "breathing_from_beats"
        const val CHECK = "Verificar ritmo irregular"
        const val TAKEN = "A pulseira aceitou, mas não devolve o valor"
    }
}
