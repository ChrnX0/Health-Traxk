package club.touchtech.openmemeband.features

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import club.touchtech.openmemeband.protocol.features.FaceClock
import club.touchtech.openmemeband.protocol.features.FaceDesign
import club.touchtech.openmemeband.protocol.features.FaceExtra
import club.touchtech.openmemeband.protocol.features.FaceImage
import club.touchtech.openmemeband.protocol.features.FacePlace
import club.touchtech.openmemeband.protocol.features.FacePreview
import club.touchtech.openmemeband.protocol.features.FaceStyles
import club.touchtech.openmemeband.protocol.features.PhotoCrop
import club.touchtech.openmemeband.protocol.features.PhotoTurns
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The photos that the person chose for a watch face, from their pictures to the file that goes to the band. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "pt-rBR")
class PhotoFacesTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val folder get() = File(app.filesDir, "photo-face")
    private var chosen = 0

    private fun TestScope.faces() = PhotoFaces(app, backgroundScope, StandardTestDispatcher(testScheduler)).also { runCurrent() }

    /** A picture in the person's gallery. */
    private fun picture(bytes: ByteArray): Uri = Uri.parse("content://pictures/${chosen++}").also { shadowOf(app.contentResolver).registerInputStreamSupplier(it) { bytes.inputStream() } }

    /** A photo with its left half in one colour and the right half in another. */
    private fun halves(left: Int, right: Int, width: Int = 1200, height: Int = 900, kind: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(left, android.graphics.PorterDuff.Mode.SRC)
            drawRect(width / 2f, 0f, width.toFloat(), height.toFloat(), Paint().apply { color = right; xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC) })
        }
        return ByteArrayOutputStream().also { bitmap.compress(kind, 95, it) }.toByteArray()
    }

    /** What a phone writes in a photo beside the picture: how it was held, and where it was taken. */
    private fun ByteArray.takenAt(place: String, held: Int): ByteArray {
        val text = place.toByteArray() + 0
        val tiff = ByteBuffer.allocate(38 + text.size).apply {
            put("MM".toByteArray()).putShort(42).putInt(8).putShort(2)
            putShort(0x010E).putShort(2).putInt(text.size).putInt(38)
            putShort(0x0112).putShort(3).putInt(1).putShort(held.toShort()).putShort(0)
            putInt(0).put(text)
        }.array()
        val exif = "Exif".toByteArray() + byteArrayOf(0, 0) + tiff
        return copyOf(2) + ByteBuffer.allocate(4).putShort(0xFFE1.toShort()).putShort((exif.size + 2).toShort()).array() + exif + copyOfRange(2, size)
    }

    private fun FaceImage.at(x: Double, y: Double) = argb[(y * (height - 1)).toInt() * width + (x * (width - 1)).toInt()]

    private fun assertColour(expected: Int, got: Int) {
        val away = listOf(16, 8, 0).maxOf { abs((expected shr it and 0xFF) - (got shr it and 0xFF)) }
        assertTrue("%08x and not %08x".format(expected, got), got ushr 24 == 0xFF && away <= 12)
    }

    @Test
    fun `a photo is kept as it was seen, and without the place where it was taken`() = runTest {
        val faces = faces()
        assertTrue(faces.draft.value!!.photos.isEmpty())
        // Held on its side: what the file calls the top is the right side.
        val photo = halves(Color.RED, Color.BLUE).takenAt("home, 12 Main Street", held = 6)
        assertEquals(0, faces.add(listOf(picture(photo))))
        val kept = faces.draft.value!!.photos.single()
        assertEquals(900 to 1200, kept.width to kept.height)
        val seen = faces.cut(kept)!!
        assertEquals(FaceDesign.WIDTH to FaceDesign.HEIGHT, seen.width to seen.height)
        assertColour(Color.RED, seen.at(0.5, 0.2))
        assertColour(Color.BLUE, seen.at(0.5, 0.8))
        val file = folder.listFiles()!!.single()
        assertFalse("Main Street" in String(file.readBytes(), Charsets.ISO_8859_1))
    }

    @Test
    fun `a big photo is kept as small as the band can use, and a small one as it is`() = runTest {
        val faces = faces()
        faces.add(listOf(picture(halves(Color.RED, Color.BLUE, 4000, 3000)), picture(halves(Color.RED, Color.BLUE, 300, 200)), picture(halves(Color.RED, Color.BLUE, 6000, 900))))
        val (big, small, long) = faces.draft.value!!.photos
        assertEquals(2080 to 1560, big.width to big.height)
        assertEquals(300 to 200, small.width to small.height)
        assertTrue("${long.width} by ${long.height}", long.width * long.height <= 4_000_000 && abs(long.width / 6000.0 - long.height / 900.0) < 0.01)
    }

    @Test
    fun `what can be seen through is black`() = runTest {
        val faces = faces()
        faces.add(listOf(picture(halves(Color.TRANSPARENT, Color.GREEN, 400, 520, Bitmap.CompressFormat.PNG))))
        val seen = faces.cut(faces.draft.value!!.photos.single())!!
        assertColour(Color.BLACK, seen.at(0.1, 0.5))
        assertColour(Color.GREEN, seen.at(0.9, 0.5))
    }

    @Test
    fun `what isn't a photo, or has no room, stays out and is counted`() = runTest {
        val faces = faces()
        val photo = halves(Color.RED, Color.BLUE, 212, 520)
        assertEquals(2, faces.add(listOf(picture(photo), picture("no photo".toByteArray()), Uri.parse("content://pictures/gone"), picture(photo))))
        assertEquals(2, faces.draft.value!!.photos.size)
        assertEquals(1, faces.add(List(9) { picture(photo) }))
        assertEquals(10, faces.draft.value!!.photos.size)
        assertEquals("each has its own file", 10, folder.listFiles()!!.size)
    }

    @Test
    fun `what was made is there the next time`() = runTest {
        val faces = faces()
        faces.add(listOf(picture(halves(Color.RED, Color.BLUE)), picture(halves(Color.GREEN, Color.WHITE))))
        val crop = PhotoCrop(0.25, 0.5, 2.0)
        faces.change { draft ->
            draft.copy(
                photos = draft.photos.reversed().mapIndexed { i, photo -> if (i == 0) photo.copy(crop = crop) else photo },
                look = draft.look.copy(clock = FaceClock.BIG, place = FacePlace.TOP, colour = 0xFFFFD98A.toInt(), extras = setOf(FaceExtra.STEPS, FaceExtra.DATE), turns = PhotoTurns.DAY, asleep = false),
            )
        }
        val made = faces.draft.value!!
        advanceTimeBy(5_000)
        val again = faces()
        assertEquals(made, again.draft.value)
        assertColour(Color.GREEN, again.cut(again.draft.value!!.photos[0])!!.at(0.5, 0.5))
    }

    @Test
    fun `a photo that is taken out leaves nothing behind`() = runTest {
        val faces = faces()
        faces.add(listOf(picture(halves(Color.RED, Color.BLUE)), picture(halves(Color.GREEN, Color.WHITE))))
        val (first, second) = faces.draft.value!!.photos
        faces.change { it.copy(photos = it.photos - first) }
        advanceTimeBy(5_000)
        assertEquals(listOf(second.file), folder.list()!!.toList())
        assertNull(faces.cut(first))
        assertEquals("looking for it doesn't bring it back", listOf(second.file), folder.list()!!.toList())
        // One that came in and was never written down goes the next time.
        File(folder, "left.jpg").writeBytes(halves(Color.RED, Color.BLUE))
        assertEquals(listOf(second), faces().draft.value!!.photos)
        advanceTimeBy(5_000)
        assertEquals(listOf(second.file), folder.list()!!.toList())
    }

    @Test
    fun `what can't be read of the file costs only itself`() = runTest {
        faces().add(listOf(picture(halves(Color.RED, Color.BLUE))))
        advanceTimeBy(5_000)
        val name = folder.listFiles()!!.single().name
        File(app.filesDir, "photo_face.json").writeText(
            """{"photos":[{"file":"$name","width":1200,"height":900,"x":7,"y":0.5,"zoom":0},{"file":"gone.jpg","width":1200,"height":900},{"file":"../secret","width":1,"height":1},5],
                "clock":"HUGE","place":"TOP","turns":"DAY","extras":["STEPS","MOON"],"colour":"red"}""",
        )
        val draft = faces().draft.value!!
        assertEquals(listOf(name), draft.photos.map { it.file })
        draft.photos.single().crop.area(1200, 900).let { assertTrue("${it.left}, ${it.width}", it.left >= 0 && it.left + it.width <= 1200 && it.width > 0) }
        assertEquals(FacePlace.TOP to PhotoTurns.DAY, draft.look.place to draft.look.turns)
        assertEquals(setOf(FaceExtra.STEPS), draft.look.extras)
    }

    @Test
    fun `the file for the band has the photos, and always a higher version`() = runTest {
        val faces = faces()
        faces.add(listOf(picture(halves(Color.RED, Color.RED)), picture(halves(Color.BLUE, Color.BLUE))))
        // They take turns on one style, or each is a style.
        assertEquals(listOf("Foto 1"), FaceStyles.read(faces.file()!!).map { it.name })
        faces.change { it.copy(look = it.look.copy(turns = PhotoTurns.BY_HAND)) }
        val one = faces.file()!!
        val read = BandFilesFormat.face(one)!!
        assertEquals(PhotoFaces.ID, read.id)
        assertEquals("Minhas fotos", read.name)
        val styles = FaceStyles.read(one)
        assertEquals(listOf("Foto 1", "Foto 2"), styles.map { it.name })
        assertColour(Color.RED, FacePreview.decode(one)!!.at(0.5, 0.3))
        assertColour(Color.BLUE, FacePreview.decodeBlock(one, styles[1].preview)!!.at(0.5, 0.3))
        advanceTimeBy(1_000)
        assertTrue(BandFilesFormat.face(faces.file()!!)!!.version >= read.version)
        assertNotEquals(0, read.version)
    }

    @Test
    fun `the face from before is still known the next time`() = runTest {
        val faces = faces()
        assertNull(faces.former.value)
        faces.tookThePlaceOf("120917353403")
        assertEquals("120917353403", faces.former.value)
        runCurrent()
        // Nor does it go with the next change to the photos.
        faces.add(listOf(picture(halves(Color.RED, Color.BLUE))))
        advanceTimeBy(5_000)
        val again = faces()
        assertEquals("120917353403", again.former.value)
        assertEquals(1, again.draft.value!!.photos.size)
    }

    @Test
    fun `nothing is made of no photos`() = runTest {
        assertNull(faces().file())
    }
}
