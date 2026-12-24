package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.PhotoFaces
import club.touchtech.openmemeband.protocol.features.PhotoTurns
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The face made of the person's photos, on its way to the band. Nobody has seen a real band with one yet. */
class PhotoFaceOnBandTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }
    private val made get() = app.features.photoFaces
    private var photos = 0

    /** The person's face as the band has it. */
    private val ours get() = band.faces.singleOrNull { it.id == PhotoFaces.ID }

    @After
    fun forget() {
        band.disconnect()
        listOf("photo-face", "face-previews").forEach { File(app.filesDir, it).deleteRecursively() }
    }

    private fun photo(colour: Int): Uri {
        val bitmap = Bitmap.createBitmap(300, 700, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }
        val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        return Uri.parse("content://photos/${photos++}").also { shadowOf(app.contentResolver).registerInputStreamSupplier(it) { bytes.inputStream() } }
    }

    private fun choose(vararg colours: Int) = runBlocking { assertEquals(0, made.add(colours.map(::photo))) }

    private fun use() {
        open()
        band.connect()
        settle(1500)
    }

    private fun job() = app.features.files.job.value

    private fun install(): FileJob.Finished {
        app.features.files.clearResult()
        app.features.installPhotoFace()
        assertTrue("${job()}", await { job() is FileJob.Finished })
        return job() as FileJob.Finished
    }

    private fun assertInstalled() = assertEquals("Mostrador instalado: Minhas fotos", install().let { (it as? FileJob.Done)?.message ?: "$it" })

    private fun assertRefused(why: String) = assertEquals(why, (install() as FileJob.Failed).message)

    @Test
    fun `the photos go to the band as a face, and it is put on`() {
        use()
        choose(Color.RED, Color.BLUE)
        made.change { it.copy(look = it.look.copy(turns = PhotoTurns.BY_HAND)) }
        assertInstalled()
        assertTrue(ours!!.current)
        assertEquals("Minhas fotos", ours!!.name)
        assertEquals(listOf("Foto 1", "Foto 2"), ours!!.styles)
        assertTrue("no picture of it", await { PhotoFaces.ID in app.features.files.previews.faces.value })
    }

    /** They come one after the other, and with a clock that was set back in between the second would be the older one. */
    @Test
    fun `a face made again takes the place of the one before, also of one that calls itself newer`() {
        use()
        choose(Color.RED)
        made.change { it.copy(look = it.look.copy(turns = PhotoTurns.BY_HAND)) }
        assertInstalled()
        choose(Color.BLUE)
        assertInstalled()
        assertEquals(listOf("Foto 1", "Foto 2"), ours!!.styles)
        band.faces -= ours!!
        band.faces += SimulatedBand.Face(PhotoFaces.ID, "Minhas fotos", current = true, removable = true, version = 2_000_000_000)
        choose(Color.GREEN)
        assertInstalled()
        assertEquals(listOf("Foto 1", "Foto 2", "Foto 3"), ours!!.styles)
        assertEquals(2_000_000_001, ours!!.version)
    }

    /** A face that brings the band down can end in its emergency screen, and one of the ways out from there erases what the phone doesn't have. */
    @Test
    fun `what the band keeps comes over before the first one, and not before the others`() {
        use()
        choose(Color.RED)
        val asked = band.commands.size
        assertInstalled()
        val sent = band.commands.drop(asked)
        assertTrue("$sent", sent.indexOf("8/1") in 0 until sent.indexOf("4/4"))
        app.features.settingMemory.proved(BandListKeys.PHOTO_FACE)
        assertTrue(await { BandListKeys.PHOTO_FACE in app.features.settingMemory.records.value.proven })
        val again = band.commands.size
        assertInstalled()
        assertFalse("${band.commands.drop(again)}", "8/1" in band.commands.drop(again))
    }

    private val notAllCame = "Nem tudo que a pulseira guardou chegou ao celular, e por isso nada foi instalado. Sincronize com as duas baterias carregadas e tente de novo."

    @Test
    fun `nothing is installed when the link falls before all that the band keeps has come`() {
        use()
        choose(Color.RED)
        band.deafTo += "8/1"
        app.features.installPhotoFace()
        assertTrue(await { "8/1" in band.commands })
        assertEquals(FileJob.Working("Trazendo antes o que a pulseira guardou"), job())
        band.disconnect()
        assertTrue("${job()}", await { job() is FileJob.Failed })
        assertEquals(notAllCame, (job() as FileJob.Failed).message)
        assertFalse("4/4" in band.commands)
    }

    /** With little battery the sync leaves the older files on the band. */
    @Test
    fun `nothing is installed while the band still keeps files for a day with more battery`() {
        band.memory.add(Instant.now().epochSecond - 3 * 86_400, BandMinute(steps = 100, heartRate = 70))
        band.battery = band.battery.copy(levelPercent = 5)
        use()
        app.features.health.syncer.batteryAdaptiveEnabled = true
        choose(Color.RED)
        assertRefused(notAllCame)
        assertFalse("4/4" in band.commands)
    }

    @Test
    fun `with no photo that can be read nothing is sent`() {
        use()
        app.features.settingMemory.proved(BandListKeys.PHOTO_FACE)
        choose(Color.RED)
        File(app.filesDir, "photo-face").deleteRecursively()
        assertRefused("Nenhuma das fotos pôde ser lida. Escolha outras.")
        assertFalse("4/4" in band.commands)
    }

    /** One that doesn't tell the version of what it has leaves the app to guess. */
    @Test
    fun `a band that stays with the old one says how to go on`() {
        use()
        band.faces += SimulatedBand.Face(PhotoFaces.ID, "Minhas fotos", current = false, removable = true, version = 2_000_000_000)
        band.tellsVersions = false
        choose(Color.RED)
        assertRefused("A pulseira não aceitou a versão nova no lugar da antiga. Apague “Minhas fotos” da pulseira e tente de novo.")
        assertTrue(ours!!.styles.isEmpty())
    }

    @Test
    fun `the face from before is remembered, and not mistaken for an earlier one of ours`() {
        use()
        choose(Color.RED)
        assertInstalled()
        assertEquals("101", made.former.value)
        assertInstalled()
        assertEquals("101", made.former.value)
        app.features.files.setCurrentFace(app.features.files.faces.value!!.first { it.id == "903" })
        assertTrue(await { band.faces.first { it.id == "903" }.current })
        assertTrue(await { job() is FileJob.Done })
        assertInstalled()
        assertEquals("903", made.former.value)
    }
}
