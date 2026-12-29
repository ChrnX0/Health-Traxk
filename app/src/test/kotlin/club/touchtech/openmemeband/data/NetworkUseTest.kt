package club.touchtech.openmemeband.data

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Idea 084: the app has to work with the network off. This lists the files that may open a connection, each
 * for something the user turned on or asked for. Add one here only after checking that its failure leaves
 * syncing, history and reminders alone.
 */
class NetworkUseTest {
    @Test
    fun `only the known files open connections`() {
        val roots = listOf(File("src/main/kotlin"), File("../protocol/src/main/kotlin"))
        roots.forEach { assertTrue(it.isDirectory, "run from the app module: ${it.absolutePath}") }
        val opens = Regex("""\.openConnection\(|\b(Server)?Socket\(|OkHttpClient|\bWebView\(|DownloadManager""")
        val found = roots.flatMap { root -> root.walk().filter { it.extension == "kt" && opens.containsMatchIn(it.readText()) } }
            .map { it.name }.toSortedSet()
        assertEquals(KNOWN.toSortedSet(), found)
    }

    private companion object {
        val KNOWN = setOf("AppUpdater.kt", "DriveBackupApi.kt", "LanDial.kt", "MyAirClient.kt", "PhoneTransfer.kt", "SleepAssistant.kt", "SyncIntegrations.kt", "WeatherFeed.kt")
    }
}
