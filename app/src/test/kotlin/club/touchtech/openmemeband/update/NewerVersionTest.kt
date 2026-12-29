package club.touchtech.openmemeband.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** What update.json, as tools/ci/update_info.py writes it, offers to an app that has been installed for a while. */
class NewerVersionTest {
    private val commits = listOf(
        "aaaaaa1" to "A noite chega antes", "aaaaaa2" to null, "aaaaaa3" to "Bibliotecas atualizadas", "aaaaaa4" to "Um aviso novo", "aaaaaa5" to "Bibliotecas atualizadas",
        "aaaaaa6" to "O primeiro",
    )

    private fun told(
        code: Long = 100_290, url: String = "${Releases.AT}debug-${"a".repeat(40)}/Health-Traxk-debug.apk", sum: String = "0f".repeat(32), size: Long = 14_419_304,
        commits: List<Pair<String, String?>> = this.commits,
    ) = JSONObject().put("versionCode", code).put("versionName", "build.$code+aaaaaa1").put("url", url).put("sha256", sum).put("size", size)
        .put("commits", JSONArray(commits.map { (id, text) -> JSONObject().put("id", id).apply { text?.let { put("text", it) } } })).toString()

    private fun offered(text: String = told(), from: String = "aaaaaa4", code: Long = 100_283) = newerVersion(text, code, "build.$code+$from-debug")

    @Test
    fun `it tells what the installed one lacks and nothing older`() {
        val info = offered()!!
        assertEquals(listOf("A noite chega antes", "Bibliotecas atualizadas"), info.changes)
        assertEquals(100_290L, info.versionCode)
        assertEquals(14_419_304L, info.size)
        assertEquals("0f".repeat(32), info.sha256)
        assertEquals("${Releases.AT}debug-${"a".repeat(40)}/Health-Traxk-debug.apk", info.url)
    }

    @Test
    fun `what says the same twice is told once`() {
        assertEquals(listOf("A noite chega antes", "Bibliotecas atualizadas", "Um aviso novo"), offered(from = "aaaaaa6")!!.changes)
    }

    /** One that is hundreds of versions behind isn't in the list any more. */
    @Test
    fun `an app that the list doesn't reach is told all of it`() {
        assertEquals(4, offered(from = "bbbbbbb")!!.changes.size)
        assertEquals(4, newerVersion(told(), 100_001, "a name of its own")!!.changes.size)
    }

    @Test
    fun `the same version and an older one are no news`() {
        assertNull(offered(code = 100_290))
        assertNull(offered(code = 100_291))
    }

    /** Some publications only change tests or notes. Nobody would see a difference, and the app would close for nothing. */
    @Test
    fun `a version with the same app in it isn't offered`() {
        assertNull(offered(told(commits = commits.drop(1)), from = "aaaaaa3"))
        assertEquals(listOf("Bibliotecas atualizadas"), offered(told(commits = commits.drop(1)), from = "aaaaaa4")!!.changes)
    }

    @Test
    fun `only a whole release of ours is taken`() {
        for (url in listOf(
            "https://github.com/another/Health-Traxk/releases/download/debug-a/Health-Traxk-debug.apk", "http://github.com/ChrnX0/Health-Traxk/releases/download/a.apk",
            "${Releases.AT}../../../../another/app/releases/download/a.apk", "",
        )) assertThrows(IllegalArgumentException::class.java, { offered(told(url = url)) }, url)
        for (sum in listOf("", "0f", "0f".repeat(33), "zz".repeat(32))) assertThrows(IllegalArgumentException::class.java, { offered(told(sum = sum)) }, sum)
        for (size in listOf(0L, -1L, 201L * 1024 * 1024)) assertThrows(IllegalArgumentException::class.java, { offered(told(size = size)) }, "$size")
    }

    @Test
    fun `what is no news of a version at all is an error`() {
        for (text in listOf("", "<html>", "[]", "{}", """{"versionCode": 100290}""")) assertThrows(Exception::class.java, { offered(text) }, text)
    }

    /** The app keeps it: Android may end the app before anybody taps the card. */
    @Test
    fun `it reads back what it wrote down`() {
        val info = offered()!!
        assertEquals(info, UpdateInfo.of(JSONObject(info.toJson().toString())))
    }

    @Test
    fun `a text too long for a line of a list is cut`() {
        assertEquals(200, offered(told(commits = listOf("aaaaaa1" to "a".repeat(5_000), "aaaaaa4" to null)))!!.changes.single().length)
    }
}
