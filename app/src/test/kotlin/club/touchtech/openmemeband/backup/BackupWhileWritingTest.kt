package club.touchtech.openmemeband.backup

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The app writes settings all day long, as each sync ends for one, and a copy can be made at any moment. Android writes them over by putting
 * the old file aside as ".bak" until the new one is complete. JUnit 4, for Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class BackupWhileWritingTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val archive get() = File(context.cacheDir, "copy.zip")

    private fun live(path: String) = File(context.dataDir, path).apply { parentFile?.mkdirs() }

    /** What the copy in [archive] has under [path]. */
    private fun copied(path: String): String? = ZipFile(archive).use { zip -> zip.getEntry(path)?.let { zip.getInputStream(it).readBytes().decodeToString() } }

    @Test
    fun `settings that are being written go into the backup as they were`() {
        live("$SYNCED.bak").writeText(WHOLE)
        AppBackup.backup(context, Uri.fromFile(archive))
        assertEquals("the new file isn't there yet", WHOLE, copied(SYNCED))
        for (written in listOf("", WHOLE.take(60))) {
            live(SYNCED).writeText(written)
            AppBackup.backup(context, Uri.fromFile(archive))
            assertEquals("only '$written' is there yet", WHOLE, copied(SYNCED))
        }
        live("$SYNCED.bak").delete()
        live(SYNCED).writeText(NEWER)
        AppBackup.backup(context, Uri.fromFile(archive))
        assertEquals("the new file is complete", NEWER, copied(SYNCED))
        assertNull(copied("$SYNCED.bak"))
    }

    @Test
    fun `and into the file of settings`() {
        live("$PLAN.bak").writeText(WHOLE)
        PreferencesTransfer.export(context, Uri.fromFile(archive))
        assertEquals(WHOLE, copied(PLAN))
        live(PLAN).writeText(WHOLE.take(60))
        PreferencesTransfer.export(context, Uri.fromFile(archive))
        assertEquals(WHOLE, copied(PLAN))
        live("$PLAN.bak").delete()
        live(PLAN).delete()
        live("files/days_off.json").writeText("{}")
        PreferencesTransfer.export(context, Uri.fromFile(archive))
        assertNull("there are no such settings", copied(PLAN))
    }

    @Test
    fun `no copy is without them, however often they are written`() {
        val settings = context.getSharedPreferences("band_sync_plan", Context.MODE_PRIVATE)
        settings.edit().apply { repeat(200) { putLong("time$it", it.toLong()) } }.commit()
        val over = AtomicBoolean()
        val writer = thread { var times = 0; while (!over.get()) settings.edit().putInt("times", ++times).commit() }
        val found = List(300) {
            runCatching {
                PreferencesTransfer.export(context, Uri.fromFile(archive))
                copied(PLAN)?.let { if ("time199" in it && it.trim().endsWith("</map>")) "whole" else "cut" } ?: "left out"
            }.getOrElse { "no copy: ${it.javaClass.simpleName}" }
        }
        over.set(true)
        writer.join()
        assertEquals(mapOf("whole" to 300), found.groupingBy { it }.eachCount())
    }

    private companion object {
        const val SYNCED = "shared_prefs/activity_sync.xml"
        const val PLAN = "shared_prefs/band_sync_plan.xml"
        const val WHOLE = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <long name=\"last_sync\" value=\"1790000000\" />\n</map>\n"
        val NEWER = WHOLE.replace("1790000000", "1790000600")
    }
}
