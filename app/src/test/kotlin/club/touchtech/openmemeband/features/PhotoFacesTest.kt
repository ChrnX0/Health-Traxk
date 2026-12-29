package club.touchtech.openmemeband.features

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import club.touchtech.openmemeband.data.halves
import club.touchtech.openmemeband.data.inGallery
import club.touchtech.openmemeband.data.noRoomFor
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
import club.touchtech.openmemeband.protocol.features.WatchFace
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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

    private fun TestScope.faces() = PhotoFaces(app, backgroundScope, StandardTestDispatcher(testScheduler)).also { runCurrent() }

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
        assertEquals(PhotoFaces.LeftOut(0), faces.add(listOf(inGallery(photo))))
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
        faces.add(listOf(inGallery(halves(Color.RED, Color.BLUE, 4000, 3000)), inGallery(halves(Color.RED, Color.BLUE, 300, 200)), inGallery(halves(Color.RED, Color.BLUE, 6000, 900))))
        val (big, small, long) = faces.draft.value!!.photos
        assertEquals(2080 to 1560, big.width to big.height)
        assertEquals(300 to 200, small.width to small.height)
        assertTrue("${long.width} by ${long.height}", long.width * long.height <= 4_000_000 && abs(long.width / 6000.0 - long.height / 900.0) < 0.01)
    }

    @Test
    fun `what can be seen through is black`() = runTest {
        val faces = faces()
        faces.add(listOf(inGallery(halves(Color.TRANSPARENT, Color.GREEN, 400, 520, Bitmap.CompressFormat.PNG))))
        val seen = faces.cut(faces.draft.value!!.photos.single())!!
        assertColour(Color.BLACK, seen.at(0.1, 0.5))
        assertColour(Color.GREEN, seen.at(0.9, 0.5))
    }

    @Test
    fun `what isn't a photo, or has no room, stays out and is counted`() = runTest {
        val faces = faces()
        val photo = halves(Color.RED, Color.BLUE, 212, 520)
        assertEquals(PhotoFaces.LeftOut(2), faces.add(listOf(inGallery(photo), inGallery("no photo".toByteArray()), Uri.parse("content://pictures/gone"), inGallery(photo))))
        assertEquals(2, faces.draft.value!!.photos.size)
        assertEquals(PhotoFaces.LeftOut(1), faces.add(List(9) { inGallery(photo) }))
        assertEquals(10, faces.draft.value!!.photos.size)
        assertEquals("each has its own file", 10, folder.listFiles()!!.size)
    }

    /** Android says only that it isn't done. That the photo stayed out was told, and not that there was something to be done about it. */
    @Test
    fun `a photo that finds no room stays out, and none of it stays`() = runTest {
        val faces = faces()
        val photo = halves(Color.RED, Color.BLUE, 212, 520)
        noRoomFor(File(folder, "next.tmp"))
        assertEquals(PhotoFaces.LeftOut(1, noRoom = true), faces.add(listOf(inGallery(photo))))
        assertTrue(faces.draft.value!!.photos.isEmpty())
        assertEquals(emptyList<String>(), folder.list()!!.toList())
        assertEquals(PhotoFaces.LeftOut(0), faces.add(listOf(inGallery(photo))))
    }

    @Test
    fun `what was made is there the next time`() = runTest {
        val faces = faces()
        faces.add(listOf(inGallery(halves(Color.RED, Color.BLUE)), inGallery(halves(Color.GREEN, Color.WHITE))))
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
        faces.add(listOf(inGallery(halves(Color.RED, Color.BLUE)), inGallery(halves(Color.GREEN, Color.WHITE))))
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
        faces().add(listOf(inGallery(halves(Color.RED, Color.BLUE))))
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
        faces.add(listOf(inGallery(halves(Color.RED, Color.RED)), inGallery(halves(Color.BLUE, Color.BLUE))))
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
        faces.add(listOf(inGallery(halves(Color.RED, Color.BLUE))))
        advanceTimeBy(5_000)
        val again = faces()
        assertEquals("120917353403", again.former.value)
        assertEquals(1, again.draft.value!!.photos.size)
    }

    /** How far two pictures of the same screen are from each other, from 0 to 255, whatever their sizes. The corners that the glass doesn't have don't count. */
    private fun apart(a: FaceImage, b: FaceImage): Double {
        val round = FaceDesign.WIDTH / 2.0
        fun onGlass(x: Double, y: Double) = (y * FaceDesign.HEIGHT).let { hypot(x * FaceDesign.WIDTH - round, it - it.coerceIn(round, FaceDesign.HEIGHT - round)) } < round - 3
        val places = (0 until 100).flatMap { y -> (0 until 40).map { x -> (x + 0.5) / 40 to (y + 0.5) / 100 } }.filter { (x, y) -> onGlass(x, y) }
        return places.map { (x, y) ->
            val (one, other) = a.at(x, y) to b.at(x, y)
            listOf(16, 8, 0).maxOf { abs((one shr it and 0xFF) - (other shr it and 0xFF)) }
        }.average()
    }

    @Test
    fun `what is seen here is what the band gets`() = runTest {
        val faces = faces()
        faces.add(listOf(inGallery(halves(Color.RED, Color.BLUE)), inGallery(halves(Color.GREEN, Color.WHITE))))
        faces.change { it.copy(look = it.look.copy(clock = FaceClock.BIG, turns = PhotoTurns.BY_HAND, extras = setOf(FaceExtra.STEPS, FaceExtra.BATTERY))) }
        val made = faces.draft.value!!
        val file = faces.file()!!
        val sent = FaceStyles.read(file).map { FacePreview.decodeBlock(file, it.preview)!! }
        val seen = made.photos.map { faces.seen(it, made.look) }
        assertEquals(FaceDesign.WIDTH to FaceDesign.HEIGHT, seen[0].width to seen[0].height)
        // The one that goes to the band is smaller, so the edges of its letters are softer.
        for (i in 0..1) assertTrue("photo $i is ${apart(sent[i], seen[i])} away", apart(sent[i], seen[i]) < 12)
        // Another photo, and the same one with the hour somewhere else, are not it.
        assertTrue("${apart(sent[0], seen[1])}", apart(sent[0], seen[1]) > 40)
        val moved = faces.seen(made.photos[0], made.look.copy(place = FacePlace.TOP))
        assertTrue("${apart(sent[0], moved)}", apart(sent[0], moved) > 40)
    }

    @Test
    fun `the clock is seen before there is any photo`() = runTest {
        val faces = faces()
        val look = faces.draft.value!!.look
        val seen = faces.seen(null, look)
        assertTrue("a letter in its colour", seen.argb.count { it == Color.WHITE } > 500)
        assertTrue("on something that isn't black", seen.at(0.5, 0.3) != Color.BLACK)
        assertTrue(faces.seen(null, look.copy(colour = Color.YELLOW)).argb.none { it == Color.WHITE })
    }

    /** The edge of the digits, on black and without the photo. */
    @Test
    fun `what stays when the band sleeps is the hour alone`() = runTest {
        val faces = faces()
        val look = faces.draft.value!!.look
        fun FaceImage.lit() = argb.count { it != Color.BLACK }
        val big = faces.asleep(look.copy(clock = FaceClock.BIG))
        val small = faces.asleep(look.copy(clock = FaceClock.SMALL))
        assertTrue("${big.lit()} and ${small.lit()} points", small.lit() > 100 && big.lit() > 2 * small.lit() && big.lit() < big.argb.size / 5)
        assertEquals("nothing stays", 0, faces.asleep(look.copy(asleep = false)).lit())
    }

    @Test
    fun `a photo that was put to rest is there again when it is asked for`() = runTest {
        val faces = faces()
        faces.add(listOf(inGallery(halves(Color.RED, Color.BLUE))))
        val photo = faces.draft.value!!.photos.single()
        assertColour(Color.RED, faces.cut(photo)!!.at(0.1, 0.5))
        faces.rest()
        runCurrent()
        assertColour(Color.BLUE, faces.cut(photo.copy(crop = PhotoCrop(0.9, 0.5, 1.0)))!!.at(0.5, 0.5))
    }

    /** The band looks only at whose it is, but it reads all of the file before that, and leaves it lying about afterwards. */
    @Test
    fun `what brings a face of the band back is a whole face, a small file and always the same`() = runTest {
        val faces = faces()
        val leather = WatchFace("120917355829", "", current = false, canRemove = true, version = 0x10000)
        val file = faces.standIn(leather)
        val read = BandFilesFormat.face(file)!!
        assertEquals(leather.id to leather.version, read.id to read.version)
        assertEquals("Relógio simples", read.name)
        assertEquals(1, FaceStyles.read(file).size)
        val seen = FacePreview.decode(file)!!
        assertEquals(setOf(Color.BLACK, Color.WHITE), seen.argb.toSet() intersect setOf(Color.BLACK, Color.WHITE))
        assertTrue("${file.size} bytes", file.size < 20_000)
        assertArrayEquals(file, faces.standIn(leather))
    }

    @Test
    fun `nothing is made of no photos`() = runTest {
        assertNull(faces().file())
    }
}
