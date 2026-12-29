package club.touchtech.openmemeband.update

import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A download on a phone: the network falls, comes back, and falls again. */
class ReleasesTest {
    @get:Rule
    val github = PretendReleases()

    @get:Rule
    val folder = TemporaryFolder()

    private val url = "${Releases.AT}debug-a/Health-Traxk-debug.apk"
    private val apk = Random(1).nextBytes(100_000)
    private val file by lazy { File(folder.root, "100290.apk") }
    private val heard = CopyOnWriteArrayList<Long>()

    private suspend fun bring() = Releases.bring(url, file, apk.size.toLong()) { heard += it }

    private suspend fun failure(what: suspend () -> Unit): IOException = try {
        what()
        throw AssertionError("it worked")
    } catch (e: IOException) {
        e
    }

    @Test
    fun `it brings the whole file and tells how much of it is there`() = runTest {
        github.files[url] = apk
        bring()
        assertArrayEquals(apk, file.readBytes())
        assertEquals(listOf("Health-Traxk-debug.apk"), github.asked)
        assertEquals(heard.sorted(), heard)
        assertEquals(100_000L, heard.last())
    }

    @Test
    fun `cut again and again, it goes on from where it was`() = runTest {
        github.files[url] = apk
        github.cuts += listOf(30_000L, 1L, 20_000L, 9L)
        bring()
        assertArrayEquals(apk, file.readBytes())
        assertEquals(listOf("", " from 30000", " from 30001", " from 50001", " from 50010").map { "Health-Traxk-debug.apk$it" }, github.asked)
    }

    /** Android may have ended the app during the download, days ago. */
    @Test
    fun `what an earlier try left is there already`() = runTest {
        github.files[url] = apk
        file.writeBytes(apk.copyOf(70_000))
        bring()
        assertArrayEquals(apk, file.readBytes())
        assertEquals(listOf("Health-Traxk-debug.apk from 70000"), github.asked)
        github.asked.clear()
        bring()
        assertEquals("asked again for a file that is whole", emptyList<String>(), github.asked)
    }

    @Test
    fun `one that begins again is taken from the start`() = runTest {
        github.files[url] = apk
        github.fromTheStart = true
        file.writeBytes(ByteArray(70_000))
        bring()
        assertArrayEquals(apk, file.readBytes())
    }

    @Test
    fun `without internet it gives up after a few tries and keeps what is there`() = runTest {
        github.files[url] = apk
        github.away = true
        file.writeBytes(apk.copyOf(70_000))
        failure { bring() }
        assertEquals(3, github.asked.size)
        assertEquals(70_000L, file.length())
    }

    @Test
    fun `a busy server is asked again, and one that doesn't have the file is not`() = runTest {
        github.refusal = 503
        assertEquals(503, (failure { bring() } as Releases.Refused).status)
        assertEquals(3, github.asked.size)
        github.asked.clear()
        github.refusal = null
        assertEquals(404, (failure { bring() } as Releases.Refused).status)
        assertEquals(1, github.asked.size)
    }

    /** Longer or shorter than what was promised, and the beginning of it on the phone is of no use either. */
    @Test
    fun `another file isn't taken for ours`() = runTest {
        for ((there, bytes) in listOf(0 to apk + 1, 0 to apk.copyOf(99_999), 70_000 to apk + 1, 70_000 to apk.copyOf(80_000), 70_000 to apk.copyOf(60_000))) {
            github.files[url] = bytes
            file.writeBytes(apk.copyOf(there))
            val told = failure { bring() }
            assertTrue("${bytes.size} bytes, $there of them there: $told", told is Releases.AnotherFile)
            assertFalse("${bytes.size} bytes, $there of them there", file.exists())
        }
    }

    /** The next one may begin at once, and two must never write in the same file. */
    @Test
    fun `given up, nothing writes any more once it has ended`() = runTest {
        github.files[url] = apk
        github.stuckAt = 40_000
        val download = CoroutineScope(Dispatchers.Default).launch { bring() }
        while (heard.none { it > 0 }) Thread.sleep(2)
        download.cancelAndJoin()
        val there = file.length()
        github.stuckAt = null
        Thread.sleep(50)
        assertEquals(there, file.length())
        bring()
        assertArrayEquals(apk, file.readBytes())
    }

    @Test
    fun `it reads what the newest version is`() = runTest {
        github.newest = """{"versionCode": 100290}"""
        assertEquals(github.newest, Releases.newest())
        github.newest = null
        assertEquals(404, (failure { Releases.newest() } as Releases.Refused).status)
        github.newest = "a".repeat(2_000_000)
        assertTrue(failure { Releases.newest() } is Releases.AnotherFile)
    }
}
