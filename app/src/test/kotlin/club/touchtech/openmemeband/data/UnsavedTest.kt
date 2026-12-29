package club.touchtech.openmemeband.data

import android.database.sqlite.SQLiteFullException
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What waits for room, and what the person is told of it. */
@OptIn(ExperimentalCoroutinesApi::class)
class UnsavedTest {
    private val full = IOException("write failed: ENOSPC (No space left on device)")

    /** Holds something until there is [room], and fails outright when even its file can't be read. */
    private inner class Something(private val unreadable: Boolean = false) : Unsaved.Keeper {
        var room = false
        var tries = 0

        override suspend fun write() {
            tries++
            if (unreadable) throw IOException("Unable to parse preferences proto.")
            if (room) Unsaved.written(this) else Unsaved.waits(this, full)
        }
    }

    private val made = mutableListOf<Something>()
    private fun something(unreadable: Boolean = false) = Something(unreadable).also { made += it }

    @After
    fun forget() = made.forEach(Unsaved::written)

    @Test
    fun `the reason may be in the error or in what caused it`() {
        assertTrue(full.isNoRoom())
        assertTrue(IOException("write failed", IllegalStateException("EDQUOT (Disk quota exceeded)")).isNoRoom())
        assertTrue(IllegalStateException(SQLiteFullException("database or disk is full (code 13 SQLITE_FULL)")).isNoRoom())
        assertFalse(IOException("Unable to rename the new file").isNoRoom())
        assertFalse(IOException().isNoRoom())
    }

    @Test
    fun `a full phone is told before any other reason, and nothing once all is written`() = runTest {
        assertNull(Unsaved.state.first())
        val (one, other) = something() to something()
        Unsaved.waits(one, IOException("Read-only file system"))
        assertEquals(Unsaved.State(noRoom = false), Unsaved.state.first())
        Unsaved.waits(other, full)
        assertEquals(Unsaved.State(noRoom = true), Unsaved.state.first())
        Unsaved.written(other)
        assertEquals(Unsaved.State(noRoom = false), Unsaved.state.first())
        Unsaved.written(one)
        assertNull(Unsaved.state.first())
    }

    @Test
    fun `one that cannot be written holds neither the others nor the next try`() = runTest {
        val broken = something(unreadable = true)
        val waiting = something()
        Unsaved.start(backgroundScope)
        Unsaved.waits(broken, full)
        Unsaved.waits(waiting, full)
        runCurrent()
        assertEquals("not at once: it has just failed", 0, waiting.tries)

        advanceTimeBy(61_000)
        assertEquals(listOf(1, 1), listOf(broken.tries, waiting.tries))
        waiting.room = true
        advanceTimeBy(60_000)
        assertEquals(listOf(2, 2), listOf(broken.tries, waiting.tries))
        assertEquals("only the broken one is left, and not for want of room", Unsaved.State(noRoom = false), Unsaved.state.first())

        Unsaved.written(broken)
        advanceTimeBy(600_000)
        assertEquals("nothing waits, so nobody is asked", listOf(2, 2), listOf(broken.tries, waiting.tries))
    }
}
