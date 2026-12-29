package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.data.noRoomFor
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JsonFileTest {
    private val context = RuntimeEnvironment.getApplication()
    private val file = JsonFile("any.json")
    private val disk = File(context.filesDir, "any.json")

    private fun full() = noRoomFor(File(disk.path + ".new"))

    /** Android takes away a new copy that it meets as it reads, so the phone is full only from then on. */
    private fun put(key: String, value: Int, room: Boolean = true) = file.edit(context) {
        if (!room) full()
        it.put(key, value)
    }

    private fun there(): String = file.read(context).run { keys().asSequence().sorted().joinToString { "$it=${get(it)}" } }

    private fun onDisk(): String = JSONObject(disk.readText()).run { keys().asSequence().sorted().joinToString { "$it=${get(it)}" } }

    private fun waiting() = runBlocking { Unsaved.state.first() }

    @After
    fun nothingIsLeft() {
        file.delete(context)
        assertNull(waiting())
    }

    @Test
    fun `what a full phone has no room for goes on in memory, and is written once there is room`() {
        put("a", 1)
        val told = file.changes.value
        put("b", 2, room = false)
        assertEquals("a=1, b=2", there())
        assertTrue("an open page doesn't hear of it", file.changes.value > told)
        assertEquals("a=1", onDisk())
        assertEquals("the user isn't told why", Unsaved.State(noRoom = true), waiting())
        runBlocking { Unsaved.tryAgain() }
        assertEquals("a=1, b=2", onDisk())
        assertEquals("a=1, b=2", there())
        assertNull(waiting())
        // As a restored backup does.
        disk.writeText("""{"c":3}""")
        assertEquals("what waited once still leads", "c=3", there())
    }

    @Test
    fun `it waits for as long as there is no room`() {
        put("a", 1, room = false)
        repeat(3) {
            full()
            runBlocking { Unsaved.tryAgain() }
        }
        assertFalse(disk.exists())
        assertNotNull(waiting())
        assertEquals("a=1", there())
    }

    @Test
    fun `the next change takes along what waited`() {
        put("a", 1, room = false)
        put("b", 2, room = false)
        put("c", 3)
        assertEquals("a=1, b=2, c=3", onDisk())
        assertNull(waiting())
    }

    @Test
    fun `whoever is given what waits can't change it`() {
        put("a", 1, room = false)
        file.read(context).put("a", 9)
        assertEquals("a=1", there())
    }

    @Test
    fun `what is worked out of it follows what waits`() {
        val sum = file.kept { root -> root.keys().asSequence().sumOf { root.getInt(it) } }
        put("a", 1)
        assertEquals(1, sum(context))
        put("b", 2, room = false)
        assertEquals(3, sum(context))
    }

    @Test
    fun `what is deleted doesn't come back with the room`() {
        put("a", 1, room = false)
        file.delete(context)
        runBlocking { Unsaved.tryAgain() }
        assertEquals("", there())
        assertFalse(disk.exists())
    }

    @Test
    fun `a phone that refuses for another reason isn't called full`() {
        // A folder where the file goes.
        File(disk.path + ".new/x").mkdirs()
        put("a", 1)
        assertEquals("a=1", there())
        assertEquals(Unsaved.State(noRoom = false), waiting())
        File(disk.path + ".new").deleteRecursively()
        runBlocking { Unsaved.tryAgain() }
        assertEquals("a=1", onDisk())
    }

    @Test
    fun `a damaged file is set aside whole, also over an older one`() {
        listOf("{ first", "{ second").forEach { damage ->
            disk.writeText(damage)
            assertEquals("", there())
            assertFalse(disk.exists())
            assertEquals(damage, File(disk.path + ".damaged").readText())
        }
        put("a", 1)
        assertEquals("a=1", onDisk())
    }

    @Test
    fun `a file that is only a list keeps it`() {
        val file = File(context.filesDir, "bare_list.json").apply { writeText("""[{"a":1},{"a":2}]""") }
        val kept = JsonFile("bare_list.json")
        assertEquals(listOf(1, 2), kept.read(context).objects(JsonFile.LIST) { it.getInt("a") })
        kept.edit(context) { it.put("b", 3) }
        assertEquals("""{"list":[{"a":1},{"a":2}],"b":3}""", file.readText())
    }
}
