package club.touchtech.openmemeband.protocol.backup

import java.io.File
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class RestoreFilesTest {
    @TempDir
    lateinit var root: File

    @Test
    fun `confirmed restore replaces only the managed data`() {
        val live = directory("live")
        val staging = directory("staging")
        File(live, "measurements").writeText("old")
        File(live, "local-key").writeText("keep")
        File(live, "outdated-settings").writeText("replace")
        File(staging, "measurements").writeText("new")
        File(staging, ".ready").writeText("1")

        val restore = RestoreFiles(live, staging, File(root, "rollback"), listOf("measurements", "outdated-settings"))
        assertEquals(RestoreFiles.Result.INSTALLED, restore.applyPending())
        assertEquals("new", File(live, "measurements").readText())
        assertEquals("keep", File(live, "local-key").readText())
        assertFalse(File(live, "outdated-settings").exists())
        assertEquals(RestoreFiles.Result.NONE, restore.applyPending())
    }

    @Test
    fun `restart after an interrupted install restores the complete original set`() {
        val live = directory("live")
        val staging = directory("staging")
        val rollback = directory("rollback")
        File(live, "measurements").writeText("partially replaced")
        File(live, "new-settings").writeText("partially installed")
        File(rollback, "measurements").writeText("original")
        File(rollback, ".prepared").writeText("1")
        File(staging, ".ready").writeText("1")

        val restore = RestoreFiles(live, staging, rollback, listOf("measurements", "new-settings"))
        assertEquals(RestoreFiles.Result.ROLLED_BACK, restore.applyPending())
        assertEquals("original", File(live, "measurements").readText())
        assertFalse(File(live, "new-settings").exists())
        assertFalse(rollback.exists())
    }

    @Test
    fun `restart after commit retains installed files`() {
        val live = directory("live")
        val staging = directory("staging")
        val rollback = directory("rollback")
        File(live, "measurements").writeText("installed")
        File(staging, ".ready").writeText("1")
        File(rollback, "measurements").writeText("old")
        File(rollback, ".prepared").writeText("1")
        File(rollback, ".committed").writeText("1")
        val restore = RestoreFiles(live, staging, rollback, listOf("measurements"))
        assertEquals(RestoreFiles.Result.INSTALLED, restore.applyPending())
        assertEquals("installed", File(live, "measurements").readText())
    }

    private fun directory(name: String) = File(root, name).apply { mkdirs() }
}
