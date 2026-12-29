package club.touchtech.openmemeband.ui

import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.BandFaces
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.FaceFiles
import club.touchtech.openmemeband.data.FaceFiles.Look
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.ui.band.FacesAppsViewModel
import club.touchtech.openmemeband.ui.nav.Route
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * A face on its way to the band. A Band 10 says when it is done with one (docs/protocol/spec-watchfaces-apps.md §1.5), and its list tells which
 * version it has. Nothing else is taken for an installed face.
 */
class BandFaceInstallTest : RealUse() {
    private val job get() = app.features.files.job.value

    /** The versions that the band has of the face in these tests, and whether that is the one on the wrist. */
    private val there get() = band.faces.filter { it.id == HANDS }.map { it.version to it.current }

    @After
    fun forget() {
        File(app.filesDir, "face-previews").deleteRecursively()
    }

    /** What the band has before comes before this: the page asks for its lists, and an answer that is on its way would still tell without it. */
    private fun start() {
        useAtRest()
        go(Route.FacesApps)
        assertSees("Mostradores")
    }

    private fun old(version: Int = 1) {
        band.faces += SimulatedBand.Face(HANDS, "Ponteiros", current = false, removable = true, version = version)
    }

    private fun install(version: Int = 3, vararg looks: Look = arrayOf(Look("Dourado", GOLD))) {
        val file = Uri.parse("content://files/hands-$version")
        shadowOf(app.contentResolver).registerInputStream(file, FaceFiles.make(HANDS, "Ponteiros", *looks, version = version).inputStream())
        ViewModelProvider(activity)[FacesAppsViewModel::class.java].installFace(file, Route.FacesApps)
    }

    /** The whole file is there, and the band is at it. */
    private fun allIsThere() = assertTrue("$job", await { (job as? FileJob.Working)?.step == "Instalando na pulseira" })

    /** The time goes by with no news of the face. A second at once: what the band answers takes its time too. */
    private fun ends(): FileJob {
        for (second in 1..120) {
            if (job is FileJob.Finished) return job
            DelayClock.giveTime(1_000)
            settle(60)
        }
        fail("still at it: $job")
        return job
    }

    private fun assertInstalled() = assertEquals("Mostrador instalado: Ponteiros", ends().let { (it as? FileJob.Done)?.message ?: "$it" })

    private fun assertNotInstalled(why: String) {
        assertEquals(why, ends().let { (it as? FileJob.Failed)?.message ?: "$it" })
        assertSees("Não foi possível instalar")
    }

    // ---------------------------------------------------------------- Installed

    /** It may be writing the face all that time: it is only asked for its list once its word is late. */
    @Test
    fun `a face is installed when the band says so, and nothing is asked of it until then`() {
        start()
        band.looks.installMs = 8_000
        install()
        allIsThere()
        val sent = band.commands.size
        for (second in 1..6) {
            DelayClock.giveTime(1_000)
            settle(60)
        }
        assertTrue("$job", job is FileJob.Working)
        assertEquals(emptyList<String>(), band.commands.drop(sent).filter { it.startsWith("4/") })
        assertInstalled()
        assertEquals(listOf(3 to true), there)
    }

    /** It used to wait 80 seconds at 99 %. */
    @Test
    fun `a face is installed as soon as the band has it in its list, when it never says so`() {
        start()
        band.looks.word = null
        val asked = DelayClock.now()
        install()
        assertInstalled()
        val seconds = (DelayClock.now() - asked) / 1_000_000_000
        assertTrue("it took $seconds s", seconds < 25)
        assertEquals(listOf(3 to true), there)
    }

    @Test
    fun `the word that got lost with the connection isn't missed once the band is back`() {
        start()
        band.looks.word = null
        install()
        allIsThere()
        band.carryAway()
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
        band.turnOn()
        assertInstalled()
        connected()
    }

    @Test
    fun `a band whose list is a moment behind its word has the face, and has it on`() {
        start()
        band.looks.lagMs = 1_500
        install()
        assertInstalled()
        assertEquals(listOf(3 to true), there)
        band.looks.wear("101")
        install()
        assertEquals("O mostrador já estava na pulseira e agora é o atual", (ends() as? FileJob.Done)?.message ?: "$job")
        assertEquals(listOf(3 to true), there)
    }

    /** Then nothing in the list tells the old one from the new one. */
    @Test
    fun `a band that tells no versions is taken at its word`() {
        old()
        band.tellsVersions = false
        start()
        install()
        assertInstalled()
    }

    // ---------------------------------------------------------------- Not installed

    /** The old one is in the list all along. */
    @Test
    fun `a newer version isn't said to be installed while the band has the old one`() {
        old()
        start()
        band.looks.keeps = false
        install()
        assertNotInstalled("A pulseira não guardou o mostrador")
        band.looks.word = null
        install()
        assertNotInstalled("A pulseira não guardou o mostrador")
        assertEquals(listOf(1 to false), there)
    }

    @Test
    fun `a face isn't said to be installed when the band has gone quiet`() {
        start()
        band.looks.word = null
        install()
        allIsThere()
        band.reads = Answers.SILENCE
        assertNotInstalled("A pulseira não respondeu")
    }

    @Test
    fun `nor when a band that tells no versions doesn't say what became of the new one`() {
        old()
        band.tellsVersions = false
        start()
        band.looks.word = null
        band.looks.keeps = false
        install()
        assertNotInstalled("A pulseira não respondeu")
    }

    /** The number of a busy band is another thing here: trying again later wouldn't help. */
    @Test
    fun `a face that the band couldn't install isn't put down to a busy band`() {
        start()
        band.looks.keeps = false
        band.looks.word = BandFaces.FAILED
        install()
        assertNotInstalled("A pulseira não conseguiu instalar o mostrador (código 1)")
    }

    // ---------------------------------------------------------------- There already

    @Test
    fun `a face that is there already is only called the one in use when it is`() {
        old(version = 3)
        start()
        band.refuses += "4/1"
        install()
        assertEquals("O mostrador já estava na pulseira, mas ela não confirmou a troca", (ends() as? FileJob.Done)?.message ?: "$job")
        assertEquals(listOf(3 to false), there)
        band.refuses -= "4/1"
        install()
        assertEquals("O mostrador já estava na pulseira e agora é o atual", (ends() as? FileJob.Done)?.message ?: "$job")
        assertEquals(listOf(3 to true), there)
    }

    /** The picture and the styles are read from the file, and the band goes on with the newer face. */
    @Test
    fun `an older file doesn't change how the newer face on the band is shown`() {
        start()
        install(version = 3, Look("Dourado", GOLD), Look("Azul", BLUE))
        assertInstalled()
        val previews = app.features.files.previews
        assertTrue(await { previews.faces.value[HANDS] != null })
        val before = previews.faces.value[HANDS] to previews.styles.value[HANDS]
        assertNotNull(before.first)
        install(version = 2, Look("Azul", BLUE))
        assertTrue("$job", ends() is FileJob.Done)
        settle(1_000)
        assertEquals(before, previews.faces.value[HANDS] to previews.styles.value[HANDS])
    }

    private companion object {
        const val HANDS = "365001234"
        val GOLD = 0xFFC0A020.toInt()
        val BLUE = 0xFF2040C0.toInt()
    }
}
