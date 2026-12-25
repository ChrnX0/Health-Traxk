package club.touchtech.openmemeband.ui

import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SavedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
            .getDeclaredMethod("getBandDataStore", android.content.Context::class.java).apply { isAccessible = true }.invoke(null, app) as DataStore<Preferences>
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

    private companion object {
        const val CHECK = "Verificar ritmo irregular"
        const val TAKEN = "A pulseira aceitou, mas não devolve o valor"
    }
}
