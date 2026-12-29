package club.touchtech.openmemeband.features

import android.app.Application
import android.graphics.Color
import club.touchtech.openmemeband.data.FaceFiles
import club.touchtech.openmemeband.data.FaceFiles.Look
import club.touchtech.openmemeband.data.noRoomFor
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class FacePreviewsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    /** Android says only that it isn't done. It was kept all the same, and shown cut for as long as the face stayed on the band. */
    @Test
    fun `a picture that found no room never takes the place of a whole one`() {
        val id = "365001234"
        val previews = FacePreviews(app, CoroutineScope(Job().apply { cancel() }))
        fun save(colour: Int) = previews.saveFace(id, FaceFiles.make(id, "Hands", Look("Hands", colour)))
        assertTrue(save(Color.RED))
        val kept = previews.faces.value.getValue(id)
        val before = kept.file.readBytes()
        noRoomFor(File(kept.file.path + ".tmp"))
        assertFalse(save(Color.BLUE))
        assertArrayEquals(before, kept.file.readBytes())
        assertEquals(kept, previews.faces.value.getValue(id))
        assertEquals(listOf(kept.file.name), kept.file.parentFile!!.listFiles { it: File -> it.name.startsWith(id) }!!.map { it.name })
        assertTrue(save(Color.BLUE))
        assertFalse(before.contentEquals(kept.file.readBytes()))
    }
}
