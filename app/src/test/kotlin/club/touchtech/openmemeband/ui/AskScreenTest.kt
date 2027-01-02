package club.touchtech.openmemeband.ui

import android.content.res.Configuration
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.OnPhone
import club.touchtech.openmemeband.health.OnPhoneAi
import club.touchtech.openmemeband.health.OnPhoneModel
import club.touchtech.openmemeband.protocol.ask.QuestionReader
import club.touchtech.openmemeband.protocol.ask.Understood
import club.touchtech.openmemeband.ui.ask.AskHistory
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.overview.MadeLife
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page where the history is asked in one's own words. */
class AskScreenTest : RealApp() {
    private val store get() = app.features.health.store

    private fun seed() {
        MadeLife(store).whole()
        store.notifyChanged()
    }

    private val answered get() = texts().count { it.startsWith("Entendi:") }

    private fun look(fontScale: Float, width: Int) {
        seed()
        open(height = 14_000, fontScale = fontScale, width = width)
        go(Route.Ask)
        assertTrue(texts().toString(), await { "Você pode perguntar, por exemplo" in texts() })
        tap("quanto dormi essa semana?")
        assertTrue(texts().toString(), await { answered == 1 })
        tap("e no mês passado?")
        assertTrue(texts().toString(), await { answered == 2 })
        // Every kind of answer that the suggestions and these lead to, on one page.
        for (question in listOf("como meu peso mudou este ano?", "o que me ajuda a dormir melhor?", "quanto foi minha pressão ontem?", "tenho apneia?", "quantos dias andei mais de 8000 passos este mês?")) {
            type("A sua pergunta", question)
            tap("Perguntar")
            assertTrue("$question in ${texts()}", await { question in texts() })
        }
        assertEquals("", (badTexts() + unreadTexts() + unnamed() + scraps()).joinToString("\n"))
    }

    @Test
    fun `a question gets an answer, and the next one leans on it`() = look(1f, 384)

    @Test
    fun `with the largest text on a narrow screen nothing is cut`() = look(2f, 320)

    @Test
    fun `what to do is answered with what the data asks for, and medicine is left to a professional`() {
        seed()
        open(height = 14_000, fontScale = 2f, width = 320)
        go(Route.Ask)
        assertTrue(texts().toString(), await { "Você pode perguntar, por exemplo" in texts() })
        type("A sua pergunta", "o que devo fazer hoje?")
        tap("Perguntar")
        assertTrue(texts().toString(), await { texts().any { it.startsWith("Pelo que o app mediu") || it.startsWith("Nada nos seus números") } })
        type("A sua pergunta", "devo tomar remédio?")
        tap("Perguntar")
        assertTrue(texts().toString(), await { texts().any { "são com um profissional" in it } })
        assertEquals("", (badTexts() + unreadTexts() + unnamed() + scraps()).joinToString("\n"))
    }

    @Test
    fun `an answer out of this app and another names both, each with its nights`() {
        seed()
        // Nights of another app from before this one had any.
        val zone = ZoneId.systemDefault()
        store.putExternal(
            (70L..80L).map { ago ->
                val end = LocalDate.now().minusDays(ago).atTime(7, 0).atZone(zone).toEpochSecond()
                ExternalRow("$ago", "sleep", end - 8 * 3_600, end, null, 480.0, null, null, app = "com.xiaomi.wearable")
            },
            1,
        )
        store.notifyChanged()
        open(height = 14_000, fontScale = 2f, width = 320)
        go(Route.Ask)
        assertTrue(texts().toString(), await { "Você pode perguntar, por exemplo" in texts() })
        type("A sua pergunta", "quanto dormi nos últimos três meses?")
        tap("Perguntar")
        assertTrue(texts().toString(), await { answered == 1 })
        val from = texts().single { it.startsWith("De:") }
        assertTrue(from, Regex("este app \\(\\d+\\snoites\\)").containsMatchIn(from.replace('\u00A0', ' ')) && "Mi Fitness (11 noites)" in from.replace('\u00A0', ' '))
        assertEquals("", (badTexts() + unreadTexts() + unnamed() + scraps()).joinToString("\n"))
    }

    @Test
    fun `a broad question about the health is answered with the four weeks, not with a pointer to another page`() {
        seed()
        open(height = 14_000, fontScale = 2f, width = 320)
        go(Route.Ask)
        assertTrue(texts().toString(), await { "Você pode perguntar, por exemplo" in texts() })
        type("A sua pergunta", "me dê um parecer da minha saude")
        tap("Perguntar")
        assertTrue(texts().toString(), await { "As quatro semanas até hoje." in texts() })
        val told = texts()
        assertTrue(told.toString(), told.any { it.startsWith("Sono (") })
        assertFalse(told.toString(), told.any { "Não conheço" in it })
        assertEquals("", (badTexts() + unreadTexts() + unnamed() + scraps()).joinToString("\n"))
    }

    @Test
    fun `with nothing to explain, nothing is offered to be sent`() {
        val online = OnPhoneAi.online
        OnPhoneAi.online = { true }
        try {
            open(height = 14_000)
            go(Route.Ask)
            assertTrue(texts().toString(), await { "Você pode perguntar, por exemplo" in texts() })
            tap("Explicar com IA")
            type("A sua pergunta", "como está minha saúde?")
            tap("Perguntar")
            assertTrue(texts().toString(), await { "Ainda não há dados das quatro semanas até hoje." in texts() })
            assertFalse(texts().toString(), "Explicar com o Claude" in texts())
        } finally {
            OnPhoneAi.online = online
        }
    }

    /** Off until turned on; then the button opens all that would leave, and nothing leaves without a key. */
    private fun explain(fontScale: Float, width: Int) {
        val online = OnPhoneAi.online
        OnPhoneAi.online = { true }
        try {
            seed()
            open(height = 14_000, fontScale = fontScale, width = width)
            go(Route.Ask)
            assertTrue(texts().toString(), await { "Você pode perguntar, por exemplo" in texts() })
            tap("quanto dormi essa semana?")
            assertTrue(texts().toString(), await { answered == 1 })
            assertFalse(texts().toString(), "Explicar com o Claude" in texts())
            tap("Explicar com IA")
            assertTrue(texts().toString(), await { "Explicar com o Claude" in texts() })
            tap("Explicar com o Claude")
            assertTrue(texts().toString(), await { "O que sai do celular" in texts() })
            val sent = { texts().first { it.startsWith("Perguntei: quanto dormi essa semana?") && "Entendi:" in it } }
            // No date leaves unless asked: each day goes as how long ago it was.
            val month = Regex("\\d\\s(de\\s)?(jan|fev|mar|abr|mai|jun|jul|ago|set|out|nov|dez)", RegexOption.IGNORE_CASE)
            assertFalse(sent(), month.containsMatchIn(sent()))
            assertTrue(sent(), "hoje" in sent() || "há " in sent())
            // Each night goes, not the average alone, and what was counted is said.
            assertTrue(sent(), sent().lines().count { (it.startsWith("há") || it.startsWith("hoje")) && ": " in it } >= 3)
            assertTrue(sent(), Regex("\\d\\s(noite|noites)").containsMatchIn(sent()))
            tap("Enviar também as datas")
            assertTrue(texts().toString(), await { month.containsMatchIn(sent()) })
            assertEquals("", (badTexts() + unreadTexts() + unnamed() + scraps()).joinToString("\n"))
        } finally {
            OnPhoneAi.online = online
        }
    }

    @Test
    fun `what the AI would get is shown before it leaves`() = explain(1f, 384)

    @Test
    fun `what the AI would get is whole with the largest text on a narrow screen`() = explain(2f, 320)

    @Test
    fun `without internet the phone's own model explains, and nothing is shown to be sent`() {
        val model = OnPhoneAi.model
        val online = OnPhoneAi.online
        var given = ""
        OnPhoneAi.model = object : OnPhoneModel {
            override suspend fun status() = OnPhone.READY

            override suspend fun download() = Unit

            override suspend fun write(prompt: String): String {
                given = prompt
                return "Você dormiu pouco."
            }
        }
        OnPhoneAi.online = { false }
        try {
            seed()
            open(height = 14_000, fontScale = 2f, width = 320)
            go(Route.Ask)
            assertTrue(texts().toString(), await { "Você pode perguntar, por exemplo" in texts() })
            tap("quanto dormi essa semana?")
            assertTrue(texts().toString(), await { answered == 1 })
            tap("Explicar com IA")
            assertTrue(texts().toString(), await { "Explicar no celular" in texts() })
            assertFalse(texts().toString(), "Explicar com o Claude" in texts())
            tap("Explicar no celular")
            assertTrue(texts().toString(), await { "Você dormiu pouco." in texts() })
            assertTrue(texts().toString(), "Gemini Nano, no celular" in texts())
            assertTrue(given, "Perguntei: quanto dormi essa semana?" in given)
            assertEquals("", (badTexts() + unreadTexts() + unnamed() + scraps()).joinToString("\n"))
        } finally {
            OnPhoneAi.model = model
            OnPhoneAi.online = online
        }
    }

    @Test
    fun `every question that the page offers is one that it reads`() {
        seed()
        for (language in listOf("en", "pt")) {
            val context = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) })
            val history = AskHistory(app, store, null, 190, emptyList(), LocalDate.now(), ZoneId.systemDefault())
            val reader = QuestionReader(language).knowing(history.names)
            var before: Understood.Asked? = null
            listOf(
                R.string.ask_q_sleep, R.string.ask_next_week, R.string.ask_next_month, R.string.ask_next_year,
                R.string.ask_q_steps, R.string.ask_q_weight, R.string.ask_q_run, R.string.ask_q_causes,
            ).forEach { id ->
                val text = context.getString(id)
                val read = reader.read(text, history.now, before)
                assertTrue("$text is refused", read is Understood.Asked)
                assertEquals(text, emptyList<String>(), read.unknown)
                before = read as Understood.Asked
            }
        }
    }
}
