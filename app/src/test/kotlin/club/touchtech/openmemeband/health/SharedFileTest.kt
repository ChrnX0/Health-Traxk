package club.touchtech.openmemeband.health

import android.app.Application
import club.touchtech.openmemeband.data.isNoRoom
import club.touchtech.openmemeband.data.noRoomFor
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(ExperimentalCoroutinesApi::class)
class SharedFileTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val folder get() = File(app.cacheDir, "shared")

    private suspend fun whyNot(name: String): IOException? = try {
        RouteExport.sharedFile(app, name) { it.writeText("whole") }
        null
    } catch (e: IOException) {
        e
    }

    /** Two taps in a row. Whoever gets one of them reads a whole file. */
    @Test
    fun `a file that is asked for twice in a row is whole both times`() = runTest {
        val ready = CompletableDeferred<Unit>()
        val read = listOf("first", "second").map { who ->
            async {
                RouteExport.sharedFile(app, "asked.txt") {
                    it.writeText("$who, ")
                    ready.await()
                    it.appendText("whole")
                }.readText()
            }
        }
        runCurrent()
        ready.complete(Unit)
        assertEquals(listOf("first, whole", "second, whole"), read.awaitAll())
        assertEquals(listOf("asked.txt"), folder.list()!!.toList())
    }

    @Test
    fun `one that can't be made leaves the last one as it was, and nothing of itself`() = runTest {
        RouteExport.sharedFile(app, "asked.txt") { it.writeText("the last one") }
        noRoomFor(File(folder, "asked.txt.tmp"))
        assertTrue(whyNot("asked.txt")!!.isNoRoom())
        assertEquals("the last one", File(folder, "asked.txt").readText())
        // Something in the way of its name.
        File(folder, "taken.txt/x").mkdirs()
        assertTrue(whyNot("taken.txt") != null)
        assertEquals(setOf("asked.txt", "taken.txt"), folder.list()!!.toSet())
    }

    @Test
    fun `what was shared goes after an hour`() = runTest {
        RouteExport.sharedFile(app, "old.txt") { it.writeText("old") }.setLastModified(System.currentTimeMillis() - 3_700_000)
        RouteExport.sharedFile(app, "new.txt") { it.writeText("new") }
        assertEquals(listOf("new.txt"), folder.list()!!.toList())
    }
}
