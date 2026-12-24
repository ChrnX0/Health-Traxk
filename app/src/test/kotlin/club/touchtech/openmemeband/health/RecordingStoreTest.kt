package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.KeptRecording.Step
import club.touchtech.openmemeband.protocol.activity.StudyFile
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The night recordings on the phone's disk. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RecordingStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val folder get() = File(context.filesDir, "recordings")

    /** 23:40 of 23 December 2026, 3 hours west of UTC. */
    private val night = 1_798_080_000L
    private val woke = night + 8 * 3_600

    @Before
    fun empty() {
        folder.deleteRecursively()
    }

    private fun bytes(key: String) = File(folder, "$key.bin").readBytes()

    @Test
    fun `a recording is stored as it came and read back`() {
        assertEquals(emptyList<Any>(), RecordingStore.list(context))
        val file = recording(night, blocks = 2)
        val before = RecordingStore.changes.value
        val kept = RecordingStore.keep(context, file, now = woke + 60)
        assertEquals(before + 1, RecordingStore.changes.value)
        assertArrayEquals(file.raw, bytes(file.key))
        assertEquals(listOf(kept), RecordingStore.list(context))
        assertEquals(kept, RecordingStore.kept(context, file.id.key(band = 1)))
        assertEquals(file.id, kept.id)
        assertEquals(file.raw.size.toLong(), kept.size)
        assertEquals(woke + 60, kept.keptAt)
        assertEquals(woke, kept.head?.awake)
        assertFalse(kept.again)
        assertEquals(30_000, RecordingStore.read(context, kept.key)?.readings)
    }

    @Test
    fun `the newest night comes first, and what isn't a recording is left out`() {
        listOf(night - 86_400, night + 86_400, night).forEach { RecordingStore.keep(context, recording(it), now = woke) }
        File(folder, "notes.txt").writeText("not ours")
        File(folder, "zz.bin").writeText("too short")
        File(folder, "${recordingId(night - 2 * 86_400).key(band = 1)}.bin").writeBytes(recording(night).raw)
        assertEquals(listOf(night + 86_400, night, night - 86_400), RecordingStore.list(context).map { it.id.timestamp })
    }

    @Test
    fun `what isn't a recording gives way to the one that goes in its place`() {
        val file = recording(night)
        folder.mkdirs()
        for (damaged in listOf(ByteArray(0), ByteArray(StudyFile.MIN_SIZE - 1), ByteArray(20_000), recording(night - 86_400, blocks = 3).raw)) {
            File(folder, "${file.key}.bin").writeBytes(damaged)
            assertEquals(Step.CONFIRM, RecordingStore.keep(context, file, now = woke).next(woke))
            assertArrayEquals(file.raw, bytes(file.key))
        }
    }

    @Test
    fun `two bands that recorded from the same second don't mix`() {
        val mine = recording(night, blocks = 1, band = 1)
        val bench = recording(night, blocks = 2, band = 2)
        RecordingStore.keep(context, mine, now = woke)
        RecordingStore.keep(context, bench, now = woke)
        assertArrayEquals(mine.raw, bytes(mine.key))
        assertArrayEquals(bench.raw, bytes(bench.key))
        assertEquals(setOf(1, 2), RecordingStore.list(context).map { it.band }.toSet())
        assertEquals(30_000, RecordingStore.read(context, bench.key)?.readings)
        assertNull(RecordingStore.kept(context, mine.id.key(band = 3)))
    }

    @Test
    fun `the closed recording takes the place of the one from waking up`() {
        val early = RecordingStore.keep(context, recording(night, finished = false), now = woke + 60)
        assertEquals(Step.WAIT, early.next(woke + 600))
        val closed = recording(night, finished = true)
        val kept = RecordingStore.keep(context, closed, now = woke + 4_000)
        assertEquals(Step.CONFIRM, kept.next(woke + 4_000))
        assertArrayEquals(closed.raw, bytes(closed.key))
        assertEquals(listOf(kept), RecordingStore.list(context))
    }

    @Test
    fun `the same file once more changes nothing but when it came`() {
        val file = recording(night, finished = false)
        RecordingStore.keep(context, file, now = woke + 60)
        val before = RecordingStore.changes.value
        val again = RecordingStore.keep(context, file, now = woke + 4_000)
        assertTrue(again.again)
        assertEquals(before, RecordingStore.changes.value)
        assertEquals(woke + 4_000, RecordingStore.kept(context, file.id.key(band = 1))?.keptAt)
        assertEquals(Step.CONFIRM, RecordingStore.keep(context, file, now = woke + 90_000).next(woke + 90_000))
    }

    @Test
    fun `one the band closed with less of the night doesn't take the place of the fuller one, and the band can drop it`() {
        val full = recording(night, finished = false, blocks = 3)
        RecordingStore.keep(context, full, now = woke + 60)
        for (less in listOf(recording(night, blocks = 2), recording(night, blocks = 3, cut = 10), recording(night, blocks = 3, cut = 30_000))) {
            val kept = RecordingStore.keep(context, less, now = woke + 4_000)
            assertArrayEquals(full.raw, bytes(full.key))
            assertEquals(Step.CONFIRM, kept.next(woke + 4_000))
        }
    }

    @Test
    fun `an open recording never takes the place of a closed one`() {
        val closed = recording(night, finished = true)
        RecordingStore.keep(context, closed, now = woke + 4_000)
        RecordingStore.keep(context, recording(night, finished = false), now = woke + 5_000)
        assertArrayEquals(closed.raw, bytes(closed.key))
    }

    @Test
    fun `a file cut before the end of its head is kept, and gives way to anything that says more`() {
        val stub = recording(night, cut = 8)
        val kept = RecordingStore.keep(context, stub, now = woke + 60)
        assertNull("those bytes are the CRC", kept.head)
        assertEquals(listOf(kept), RecordingStore.list(context))
        assertNull(RecordingStore.read(context, kept.key))
        val whole = recording(night)
        RecordingStore.keep(context, whole, now = woke + 4_000)
        assertArrayEquals(whole.raw, bytes(whole.key))
        RecordingStore.keep(context, stub, now = woke + 5_000)
        assertArrayEquals(whole.raw, bytes(whole.key))
    }

    @Test
    fun `one that can't be stored is an error, and what was there stays`() {
        val early = recording(night, finished = false)
        RecordingStore.keep(context, early, now = woke + 60)
        val before = RecordingStore.changes.value
        // The new bytes go to a disk that is always full.
        Files.createSymbolicLink(File(folder, "${early.key}.part").toPath(), Path.of("/dev/full"))
        assertThrows(IOException::class.java) { RecordingStore.keep(context, recording(night), now = woke + 4_000) }
        assertArrayEquals(early.raw, bytes(early.key))
        assertEquals(before, RecordingStore.changes.value)
        assertEquals("half a night fills the disk even more", listOf("${early.key}.bin"), folder.list()?.toList())

        folder.deleteRecursively()
        folder.writeText("a file where the folder goes")
        assertThrows(IOException::class.java) { RecordingStore.keep(context, recording(night), now = woke + 4_000) }
        assertEquals(emptyList<Any>(), RecordingStore.list(context))
        folder.delete()
    }

    @Test
    fun `half a file from a time the app was killed is not a recording`() {
        val file = recording(night)
        folder.mkdirs()
        File(folder, "${file.key}.part").writeBytes(file.raw.copyOf(100))
        assertEquals(emptyList<Any>(), RecordingStore.list(context))
        assertNull(RecordingStore.kept(context, file.id.key(band = 1)))
        RecordingStore.keep(context, file, now = woke)
        assertArrayEquals(file.raw, bytes(file.key))
        assertEquals(1, folder.list()?.size)
    }

    @Test
    fun `a deleted recording is gone, and remembered so the band doesn't bring it back`() {
        val file = recording(night)
        val other = recording(night - 86_400)
        listOf(file, other).forEach { RecordingStore.keep(context, it, now = woke) }
        val before = RecordingStore.changes.value
        assertFalse(RecordingStore.isDeleted(context, file.id, band = 1))
        assertEquals(1, RecordingStore.delete(context, listOf(file.key, "never seen")))
        assertEquals(before + 1, RecordingStore.changes.value)
        assertTrue(RecordingStore.isDeleted(context, file.id, band = 1))
        assertFalse(RecordingStore.isDeleted(context, file.id, band = 2))
        assertFalse(RecordingStore.isDeleted(context, other.id, band = 1))
        assertEquals(listOf(other.key), RecordingStore.list(context).map { it.key })
        assertNull(RecordingStore.read(context, file.key))
        assertTrue("nothing of the night stays", folder.listFiles().orEmpty().filter { file.key in it.name }.all { it.length() == 0L })
        assertEquals(0, RecordingStore.delete(context, listOf(file.key)))
        assertEquals(before + 1, RecordingStore.changes.value)
    }

    @Test
    fun `a recording refused before it came counts as deleted, for its band alone`() {
        val id = recordingId(night)
        RecordingStore.refuse(context, id, band = 2)
        assertTrue(RecordingStore.isDeleted(context, id, band = 2))
        assertFalse(RecordingStore.isDeleted(context, id, band = 1))
        assertEquals(emptyList<Any>(), RecordingStore.list(context))
    }

    @Test
    fun `deleting a stretch of days takes the nights that began in it`() {
        val nights = listOf(night, night - 86_400, night - 2 * 86_400)
        nights.forEach { RecordingStore.keep(context, recording(it), now = woke) }
        // Asleep ten minutes after the recording began: a night counts from there, as in the sleep history.
        assertEquals(0, RecordingStore.deleteRange(context, night, night + 599))
        assertEquals(2, RecordingStore.deleteRange(context, night - 86_400 + 600, night + 600))
        assertEquals(listOf(night - 2 * 86_400), RecordingStore.list(context).map { it.id.timestamp })
    }
}
