package club.touchtech.openmemeband.features

import android.app.Application
import club.touchtech.openmemeband.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The short names by which the wrist says the emojis that the band can't draw. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class EmojiNamesTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun speak(language: String) = RuntimeEnvironment.setQualifiers("+$language")

    /** Each name with its emojis, in [language]. */
    private fun names(language: String): List<Pair<String, List<String>>> {
        speak(language)
        return app.resources.openRawResource(R.raw.emoji_names).bufferedReader().readLines().filterNot { it.startsWith("#") }
            .map { line -> line.split('\t').let { (name, emojis) -> name to emojis.split(' ') } }
    }

    @Test
    fun `the wrist reads in the language of the app`() {
        speak("pt-rBR")
        assertEquals("Parabéns [bolo, balão, Brasil]", app.wristText.message("Parabéns 🎂🎈🇧🇷"))
        speak("en-rUS")
        assertEquals("Happy birthday [cake, balloon, Brazil]", app.wristText.message("Happy birthday 🎂🎈🇧🇷"))
    }

    @Test
    fun `both languages name the same emojis, each of them once`() {
        val (english, portuguese) = listOf("en-rUS", "pt-rBR").map { language -> names(language).flatMap { it.second }.sorted() }
        assertTrue("only ${english.size}", english.size > 1_000)
        assertEquals("twice", emptyList<String>(), english.groupBy { it }.filterValues { it.size > 1 }.keys.toList())
        assertEquals(english, portuguese)
    }

    @Test
    fun `a name is short and has only letters that the band draws`() {
        val word = "[A-Za-zÁÂÃÉÊÍÓÔÕÚÇáâãàéêíóôõúçñ’-]+"
        val fits = Regex("$word( $word)*")
        for (language in LANGUAGES) assertEquals(language, emptyList<String>(), names(language).map { it.first }.filterNot { it.length <= 24 && it.matches(fits) })
    }

    @Test
    fun `every name is said on the wrist`() {
        for (language in LANGUAGES) {
            val unsaid = names(language).flatMap { (name, emojis) -> emojis.filter { app.wristText.note(it) != "[$name]" } }
            assertEquals(language, emptyList<String>(), unsaid)
        }
    }

    @Test
    fun `each drawing of the band has a name or a letter that looks like it`() {
        val drawn = "❤ 😍 😘 😂 😊 😎 😉 💋 👍 🤣 💕 😀 😄 😭 🥺 ✨ 🙏 🥰 🤔 🔥 ✔ ♻ 😩 😔 😁 👌 😏 😅 🤍 💔 😌 😢 💙 💜 ⬅ 🎶 😳 💖 🙌 💯 🙈 ✌ 😋 😑 😴 😪 😜 😛 😝 😞 " +
            "😕 💗 👏 😐 👉 💛 💞 💪 🌹 💀 😱 💘 🤟 😡 📷 🌸 😈 👈 🎉 💁 🙊 💚 😫 😤 ✋ ✅ 💓 🌚 👇 ☀ ➡ 😇 👊 👑 😓 😻 🔴 😥 🤩 😚 ⚡ 😷 👋 💥 ⭐ 🤭 🌟 🥱 💩 🚀"
        for (language in LANGUAGES) {
            speak(language)
            assertEquals(language, emptyList<String>(), drawn.split(' ').filter { app.wristText.note(it) in setOf("", "[emoji]") })
        }
    }

    private companion object {
        val LANGUAGES = listOf("en-rUS", "pt-rBR")
    }
}
