package club.touchtech.openmemeband.features

import android.app.Application
import club.touchtech.openmemeband.data.FaceFiles
import club.touchtech.openmemeband.data.FaceFiles.Look
import club.touchtech.openmemeband.protocol.features.FaceLook
import club.touchtech.openmemeband.protocol.features.WatchFace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the phone keeps to show of a face that came in a file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FacePreviewsTest {
    /** Tells of a change before the next one is made. */
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val previews = FacePreviews(RuntimeEnvironment.getApplication(), scope)

    @After
    fun stop() = scope.cancel()

    /** It turned into the picture of the whole file for a moment, whose file was being deleted just then. */
    @Test
    fun `a face that is deleted takes no other picture on its way out`() {
        runBlocking { scope.coroutineContext.job.children.toList().joinAll() }
        assertTrue(previews.saveFace(ID, FaceFiles.make(ID, "Hands", Look("Red", 0xFFFF0000.toInt()), Look("Blue", 0xFF0000FF.toInt()))))
        val blue = previews.styles.value.getValue(ID).single { it.style.name == "Blue" }.picture!!
        val onWrist = WatchFace(ID, "Hands", current = true, canRemove = true, look = FaceLook(style = "Blue", editable = true))
        val shown = mutableListOf<Picture?>()
        scope.launch { previews.asWorn(MutableStateFlow(listOf(onWrist)), scope).collect { shown += it[ID] } }
        previews.deleteFace(ID)
        assertEquals(listOf(blue, null), shown)
        assertTrue("its files are still there", blue.file.parentFile!!.parentFile!!.walk().none { it.isFile && ID in it.name })
    }

    private companion object {
        const val ID = "365001234"
    }
}
