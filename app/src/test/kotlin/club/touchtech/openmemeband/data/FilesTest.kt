package club.touchtech.openmemeband.data

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file get() = File(folder.root, "picture")

    /** Android's own code catches what the file throws, and says at most that it isn't done. */
    @Test
    fun `what a drawer keeps to itself is thrown in the end`() {
        noRoomFor(file)
        for (said in listOf(true, false)) {
            val error = assertThrows(IOException::class.java) {
                file.drawn { out ->
                    runCatching { out.write(ByteArray(20_000)) }
                    said
                }
            }
            assertTrue("it said $said", error.isNoRoom())
        }
        // So little that nothing of it is written before the end.
        assertTrue(assertThrows(IOException::class.java) { file.drawn { out -> out.write(1).let { true } } }.isNoRoom())
    }

    @Test
    fun `what was drawn is all there`() {
        file.drawn { out ->
            out.write(7)
            out.write(byteArrayOf(0, 1, 2, 3), 1, 2)
            true
        }
        assertEquals(listOf<Byte>(7, 1, 2), file.readBytes().toList())
        assertThrows(IllegalStateException::class.java) { file.drawn { false } }
    }

    @Test
    fun `nothing stays of a file that couldn't be finished`() {
        assertThrows(IOException::class.java) {
            file.orNothing {
                it.writeText("half")
                throw IOException("full")
            }
        }
        assertFalse(file.exists())
        assertEquals("whole", file.orNothing { it.writeText("whole") }.readText())
    }

    @Test
    fun `a file has its folders, or says why it can't have them`() {
        val deep = File(folder.root, "a/b/c")
        repeat(2) { deep.withFolder().writeText("$it") }
        assertEquals("1", deep.readText())
        assertThrows(IOException::class.java) { File(deep, "d/e").withFolder() }
    }
}
