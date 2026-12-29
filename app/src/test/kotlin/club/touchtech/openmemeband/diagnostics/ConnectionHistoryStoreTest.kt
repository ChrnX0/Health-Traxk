package club.touchtech.openmemeband.diagnostics

import android.content.Context
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The list of connections and drops. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ConnectionHistoryStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `one drop an older version wrote several times counts once`() {
        val old = listOf(90 to false, 80 to true, 70 to false, 60 to false, 50 to false, 40 to true, 30 to true, 20 to false)
        val file = File(context.filesDir, "connection_history.json")
        file.writeText(old.joinToString(",", "[", "]") { (ts, on) -> """{"ts":$ts,"connected":$on,"note":""}""" })
        assertEquals(listOf(90L, 80L, 50L, 40L, 30L, 20L), ConnectionHistoryStore.list(context).map { it.timestampMillis })

        // And the next event leaves the file itself without them.
        ConnectionHistoryStore.record(context, connected = true, note = "ready")
        assertEquals(7, Regex("\"ts\"").findAll(file.readText()).count())
    }

    @Test
    fun `only the newest are kept, and none older than asked`() {
        repeat(130) { ConnectionHistoryStore.record(context, connected = it % 2 == 0, note = "$it") }
        assertEquals((129 downTo 10).map(Int::toString), ConnectionHistoryStore.list(context).map { it.note })

        val file = File(context.filesDir, "connection_history.json")
        file.writeText("""[{"ts":300,"connected":true},{"ts":200,"connected":false},{"ts":100,"connected":true}]""")
        ConnectionHistoryStore.prune(context, oldest = 200)
        assertEquals(listOf(300L, 200L), ConnectionHistoryStore.list(context).map { it.timestampMillis })
        val written = file.readText()
        ConnectionHistoryStore.prune(context, oldest = 200)
        assertEquals(written, file.readText())
        ConnectionHistoryStore.clear(context)
        assertEquals(emptyList<Any>(), ConnectionHistoryStore.list(context))
    }
}
