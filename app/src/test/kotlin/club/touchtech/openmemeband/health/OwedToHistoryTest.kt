package club.touchtech.openmemeband.health

import android.content.Context
import android.database.sqlite.SQLiteFullException
import club.touchtech.openmemeband.data.Unsaved
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OwedToHistoryTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val store = HealthStore(context)
    private val history = FullHistory(store)
    private val made = mutableListOf<Int>()

    @After
    fun tearDown() {
        Unsaved.written(store.owed)
        store.close()
    }

    private fun change(n: Int, after: () -> Unit = {}) = store.whenRoom {
        putRoute(0, listOf(HealthStore.Point(n.toLong(), -23.5, -46.6, null, 4.0)), source = 1)
        after()
        made += n
    }

    /** What the person is told of it. */
    private fun told() = runBlocking { Unsaved.state.first() }

    private fun waits() = told() != null

    @Test
    fun `with room a change is made at once`() {
        change(1)
        assertEquals(listOf(1), made)
        assertTrue(!waits())
    }

    @Test
    fun `on a full phone the changes wait, and are made once, in their order`() = runTest {
        history.fill()
        change(1)
        change(2)
        Unsaved.tryAgain()
        assertEquals("there was room", emptyList<Int>(), made)
        assertEquals(Unsaved.State(noRoom = true), told())
        history.makeRoom()
        change(3)
        assertEquals("a later one was made before them", listOf(1, 2, 3), made)
        assertTrue("the person is still told", !waits())
        Unsaved.tryAgain()
        assertEquals("made twice", listOf(1, 2, 3), made)
    }

    @Test
    fun `when the phone lets nobody write they wait too, and nobody is told that it is full`() = runTest {
        history.refuse()
        change(1)
        assertEquals(Unsaved.State(noRoom = false), told())
        history.makeRoom()
        Unsaved.tryAgain()
        assertEquals(listOf(1), made)
        assertTrue(!waits())
    }

    /** SQLite undoes by itself a change that found no room, and then says that there is nothing to undo. */
    @Test
    fun `a transaction tells why it couldn't be kept`() {
        history.fill()
        val point = HealthStore.Point(1, -23.5, -46.6, null, 4.0)
        assertThrows(SQLiteFullException::class.java) { store.putRoute(0, listOf(point), source = 1) }
        assertThrows(SQLiteFullException::class.java) { store.tx { store.putRoute(0, listOf(point), source = 1) } }
        history.makeRoom()
        assertThrows(IllegalStateException::class.java) { store.tx { store.putRoute(0, listOf(point), source = 1); error("no") } }
        assertEquals("half of it was kept", 0, store.route(0).size)
        store.tx { store.putRoute(0, listOf(point), source = 1) }
        assertEquals(1, store.route(0).size)
    }

    @Test
    fun `the app itself tries again, without a new change`() = runTest {
        history.fill()
        change(1)
        change(2)
        history.makeRoom()
        Unsaved.tryAgain()
        assertEquals(listOf(1, 2), made)
        assertTrue(!waits())
    }

    @Test
    fun `a change that is wrong is told to who makes it, and one that turned wrong as it waited holds nobody`() = runTest {
        assertThrows(IllegalStateException::class.java) { change(1) { error("wrong") } }
        assertTrue("it is tried for ever", !waits())
        history.fill()
        change(2) { error("wrong by now") }
        change(3)
        history.makeRoom()
        Unsaved.tryAgain()
        assertEquals(listOf(3), made)
        assertTrue(!waits())
    }
}
