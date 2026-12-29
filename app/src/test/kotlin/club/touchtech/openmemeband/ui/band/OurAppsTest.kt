package club.touchtech.openmemeband.ui.band

import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.carriedApps
import club.touchtech.openmemeband.protocol.features.AppFile
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A band app of this project gets to the band when the APK is built with it and the phone offers it. A place that forgets one says nothing: the app is just
 * not there for whoever installs. JUnit 4, for Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class OurAppsTest {
    /** The package of each one, by its folder in bandapp/. */
    private val project = File("../bandapp").listFiles().orEmpty().map { File(it, "src/manifest.json") }.filter(File::exists)
        .associate { it.parentFile!!.parentFile!!.name to JSONObject(it.readText()).getString("package") }

    private fun file(folder: String) = "bandapps/omb-$folder.rpk"

    @After
    fun forgetWhatIsCarried() = project.keys.forEach { carriedApps.remove(file(it)) }

    @Test
    fun `the phone offers each one of them, and out of its own file`() {
        project.forEach { (folder, name) -> carriedApps[file(folder)] = Result.success(BundledApp(file(folder), AppFile(name, folder, "1.0", 1))) }
        assertEquals(project.values.toSet(), OurApp.entries.map { it.packageName }.toSet())
        assertEquals(OurApp.entries.map { it.packageName }, OurApp.entries.map { it.carried(RuntimeEnvironment.getApplication())?.manifest?.packageName })
    }

    @Test
    fun `the APK is built with each one of them, and each is published beside it`() {
        val script = File("../tools/build-band-apps.sh").readText()
        assertEquals(project.keys, Regex("for band_app in (.*); do").find(script)!!.groupValues[1].split(' ').toSet())
        val publication = File("../.github/workflows/publish-apk.yml").readText()
        assertEquals("copied", project.keys, Regex("""bandapps/omb-\{(.*)}\.rpk dist/""").find(publication)!!.groupValues[1].split(',').toSet())
        for (step in listOf("sha256sum", "gh release create")) {
            val names = publication.lines().first { step in it && ".rpk" in it }.let { line -> Regex("""omb-(\w+)\.rpk""").findAll(line).map { it.groupValues[1] }.toSet() }
            assertEquals(step, project.keys, names)
        }
    }
}
