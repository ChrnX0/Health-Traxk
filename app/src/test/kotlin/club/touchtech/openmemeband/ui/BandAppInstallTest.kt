package club.touchtech.openmemeband.ui

import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.noRoomFor
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.protocol.features.AppFile
import club.touchtech.openmemeband.ui.band.FacesAppsViewModel
import club.touchtech.openmemeband.ui.nav.Route
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** An app on its way to the band. Nobody has seen a band say that it is done with one: only its list tells. */
class BandAppInstallTest : RealUse() {
    private val job get() = app.features.files.job.value

    /** An app of some 40 kB, which no zip makes smaller: the band takes it in several pieces. */
    private fun timer(version: Int): Uri {
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use {
            it.putNextEntry(ZipEntry("manifest.json"))
            it.write("""{"package":"$TIMER","name":"Cronômetro","versionCode":$version}""".toByteArray())
            it.putNextEntry(ZipEntry("app.js"))
            it.write(ByteArray(40_000).also(Random(version.toLong())::nextBytes))
        }
        return Uri.parse("content://files/timer-$version").also { shadowOf(app.contentResolver).registerInputStream(it, zip.toByteArray().inputStream()) }
    }

    private fun install(version: Int) {
        ViewModelProvider(activity)[FacesAppsViewModel::class.java].installApp(timer(version), Route.FacesApps)
    }

    /** The time goes by with no news of the app. A second at once: what the band answers takes its time too. */
    private fun givesUp() {
        for (second in 1..120) {
            if (job !is FileJob.Working) return
            DelayClock.giveTime(1_000)
            settle(60)
        }
        fail("still at it: $job")
    }

    /** What the band has before comes before this: the page asks for its lists, and an answer that is on its way would still tell without it. */
    private fun start() {
        use()
        go(Route.FacesApps)
        assertSees("Apps da pulseira")
    }

    /** It used to wait 80 seconds for a word from the band, at 99 %. */
    @Test
    fun `an app is installed as soon as the band has it in its list`() {
        start()
        assertSees("Nenhum")
        val asked = DelayClock.now()
        install(version = 1)
        assertSees("App instalado: Cronômetro")
        val seconds = (DelayClock.now() - asked) / 1_000_000_000
        assertTrue("it took $seconds s", seconds < 20)
        assertEquals(listOf(TIMER to 1), band.apps.map { it.id to it.version })
        assertGone("Nenhum")
    }

    /** It is copied out of the app first. Any of the files in there will do: this one doesn't get as far as the band. */
    @Test
    fun `an app of ours says that the phone has no room for its copy`() {
        start()
        noRoomFor(File(app.cacheDir, "bandapps/worldclock_cities.tsv"))
        val ours = BundledApp("worldclock_cities.tsv", AppFile(TIMER, "Cronômetro", "1", 1))
        ViewModelProvider(activity)[FacesAppsViewModel::class.java].installBundled(ours, Route.FacesApps)
        assertSees("Sem espaço no celular. O app não foi para a pulseira.")
        assertSees("Liberar espaço")
        assertEquals(emptyList<String>(), File(app.cacheDir, "bandapps").list()!!.toList())
    }

    /** The old one is in the list all along. */
    @Test
    fun `a newer version is installed only once the band has that one`() {
        band.apps += SimulatedBand.QuickApp(TIMER, "Cronômetro", version = 1)
        start()
        band.miniApps.installMs = 12_000
        install(version = 2)
        assertTrue("$job", await { (job as? FileJob.Working)?.step == "Instalando na pulseira" })
        DelayClock.giveTime(9_000)
        assertTrue("$job", job is FileJob.Working)
        assertSees("App instalado: Cronômetro")
        assertEquals(listOf(TIMER to 2), band.apps.map { it.id to it.version })
    }

    /** The version that it had stays there. */
    @Test
    fun `an app that the band doesn't keep isn't said to be installed`() {
        band.apps += SimulatedBand.QuickApp(TIMER, "Cronômetro", version = 1)
        start()
        band.miniApps.keeps = false
        install(version = 2)
        givesUp()
        assertSees("Não foi possível instalar")
        assertSees("A pulseira não guardou o app")
    }

    /** It may have it or not. */
    @Test
    fun `an app isn't said to be installed when the band has gone quiet`() {
        start()
        install(version = 1)
        assertTrue("$job", await { (job as? FileJob.Working)?.step == "Instalando na pulseira" })
        band.reads = Answers.SILENCE
        givesUp()
        assertSees("Não foi possível instalar")
        assertSees("A pulseira não respondeu")
    }

    @Test
    fun `an app that the band turns down is not sent`() {
        start()
        band.miniApps.against = 3
        install(version = 1)
        assertSees("A pulseira recusou (código 3)")
        assertTrue("${band.commands}", "22/0" !in band.commands)
    }

    private companion object {
        const val TIMER = "com.example.timer"
    }
}
