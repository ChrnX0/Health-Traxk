package club.touchtech.openmemeband.ui

import android.net.Uri
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.backup.BackupEntries
import club.touchtech.openmemeband.backup.PreferencesTransfer
import club.touchtech.openmemeband.ui.settings.SettingsViewModel
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** What a check has built is published as it is, with another version in its manifest (tools/ci/renumber.py): only Android knows that one. */
class InstalledVersionTest : RealApp() {
    @Test
    fun `the app and its files say the version that Android has`() {
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).apply { versionName = "build.100999+abcdef0"; longVersionCode = 100_999 }
        assertEquals("build.100999+abcdef0", SettingsViewModel(app).appVersion)

        val file = File(app.cacheDir, "copy.zip")
        AppBackup.backup(app, Uri.fromFile(file))
        val whole = JSONObject(String(BackupEntries.of(file).getValue(BackupEntries.MANIFEST)))
        assertEquals("build.100999+abcdef0" to 100_999, whole.getString("versionName") to whole.getInt("versionCode"))

        PreferencesTransfer.export(app, Uri.fromFile(file))
        assertEquals("build.100999+abcdef0", JSONObject(String(BackupEntries.of(file).getValue("health-traxk-preferences.json"))).getString("versionName"))
    }

    @Test
    fun `nothing in the app takes the version it was built with`() {
        val code = File("src/main/kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue("no code in ${File("").absolutePath}", code.isNotEmpty())
        assertEquals("ask for Context.installed", emptyList<String>(), code.filter { "BuildConfig.VERSION" in it.readText() }.map { it.name })
    }
}
