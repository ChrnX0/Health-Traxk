package club.touchtech.openmemeband.ui.overview

import android.graphics.BitmapFactory
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.data.ShadowPdf
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.activity.Weights
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.fullDate
import java.time.Duration
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** What the tab says of the health as a whole, on paper for a doctor: read in the app first, then shared as a PDF. */
class OverviewReportTest : RealOverview() {
    private val portuguese = Locale.forLanguageTag("pt-BR")
    private fun day(back: Long) = LocalDate.now().minusDays(back)
    private fun date(back: Long) = plain(day(back).format(fullDate(portuguese)))

    /** Everything there is, with a fever today and what the user wrote down. */
    private fun everything() {
        life.whole()
        life.others(listOf(life.other("body_temp", 0, 38.6, time = "13:20")))
        WellbeingStore.save(app, Wellbeing.Symptom("a", "Enxaqueca", life.at(3, "15:30"), 4, 95, "Depois do almoço"))
        WellbeingStore.save(app, Wellbeing.Symptom("b", "Azia", life.at(12, "22:10"), 2, null))
        WellbeingStore.save(app, Wellbeing.Symptom("c", "Tontura", life.at(40, "09:00"), 3, null))
        SleepDiaryStore.save(app, life.day(11), SleepDiaryStore.Entry(quality = 2, factors = setOf(SleepDiaryStore.Factor.ILLNESS.key, SleepDiaryStore.Factor.CAFFEINE.key)))
        LifeModeStore.save(app, LifeModes.Period("trip", LifeMode.TRAVEL, life.day(36), life.day(33)))
    }

    /** The report as it is read before it is shared, asked for on the page that is open, after a tap on each of the [choices]. On paper nobody knows when "today" was. */
    private fun report(vararg choices: String, title: String = "Saúde geral"): String {
        tap("Relatório")
        choices.forEach(::tap)
        tap("Revisar relatório")
        return plain(reviewedReport(title)).also { said ->
            val days = Regex("(?i)\\b(hoje|ontem|anteontem|agora|(segunda|terça|quarta|quinta|sexta)-feira|sábado|domingo)\\b").findAll(said).map { it.value }.toList()
            assertEquals(said, emptyList<String>(), days)
        }
    }

    private fun titles(report: String) = report.split("\n\n").map { it.substringBefore('\n') }

    /** What stands under that title. */
    private fun part(report: String, title: String) = report.substringAfter("\n\n$title\n", "no $title in $report").substringBefore("\n\n")

    @Test
    @Config(shadows = [ShadowPdf::class])
    fun `it has all that the tab says, and then the numbers of each area`() {
        everything()
        openTab()
        val tab = said()
        val report = report()
        assertEquals(
            listOf(
                "Health-Traxk | Saúde geral", "Pressão arterial, movimento e temperatura corporal pedem atenção", "O que mudou", "O que se recomenda a todo adulto",
                "Pressão arterial", "Cada medida da pressão", "Movimento", "Glicose e temperatura", "Coração", "Peso e corpo", "Sono", "Respiração", "Condicionamento",
                "Estresse e recuperação", "Bem-estar", "Água e alimentação", "Sintomas", "Dias marcados como atípicos", "Como é calculado",
            ),
            titles(report),
        )
        val summary = part(report, "Pressão arterial, movimento e temperatura corporal pedem atenção").lines()
        assertEquals(listOf("10 de 11 áreas com dados · 3 mudaram", "Febre: Medida de ${date(0)}, 13:20: 38,6 °C"), summary.take(2))
        // Each area with the figure that the tab has at the end of its card, in the same order.
        val areas = summary.drop(2).map { it.substringBefore(": ") }
        assertEquals(HealthArea.entries.size, areas.size)
        val cards = areas.map { area -> tab.last { it.startsWith("$area, ") } }
        assertEquals(cards.sortedBy(tab::indexOf), cards)
        assertEquals(cards.map { it.substringAfterLast(", ") }, summary.drop(2).mapIndexed { i, line -> line.substringAfter(": ").substringBefore(states[i]).trim() })
        val told = part(report, "O que mudou").lines()
        assertEquals(tab[tab.indexOf("Ver todos os números comparados") - 1], told.last())
        tap("Compartilhar PDF")
        assertTrue(sharedPages() > 4)
    }

    /** What the tab says over the cards of [everything], for each of them. */
    private val states = List(3) { "Pede atenção" } + List(2) { "Mudou em 4 semanas" } + List(2) { "Dentro do recomendado" } + List(3) { "Nada se destaca" } + "Sem dados nas últimas 4 semanas"

    @Test
    fun `what is left out isn't there, and it says of what it is`() {
        everything()
        openTab()
        val report = report("Pressão arterial", "Movimento", "Glicose e temperatura", "Bem-estar", "Água e alimentação")
        assertEquals(
            listOf(
                "Health-Traxk | Saúde geral", "Em resumo", "O que mudou", "O que se recomenda a todo adulto", "Coração", "Peso e corpo", "Sono", "Respiração", "Condicionamento",
                "Estresse e recuperação", "Dias marcados como atípicos", "Como é calculado",
            ),
            titles(report),
        )
        assertTrue(report, "Só com estas partes: coração, peso e corpo, sono, respiração, condicionamento, estresse e recuperação." in report)
        for (out in listOf("136/86", "Passos", "Febre", "38,6", "Enxaqueca", "áreas com dados")) assertFalse("$out in $report", out in report)
    }

    @Test
    fun `one area alone is asked for on its page`() {
        everything()
        open(height = 9_000, width = 384)
        openArea(HealthArea.SLEEP)
        val sleep = report(title = "Sono")
        assertEquals(listOf("Health-Traxk | Sono", "O que se recomenda a todo adulto", "Sono", "Dias marcados como atípicos", "Como é calculado"), titles(sleep))
        assertFalse(sleep, "Só com estas partes" in sleep || "nota única" in sleep)
        assertEquals("the numbers, as many as on the page", 10, part(sleep, "Sono").lines().count { " Pulseira · média de " in it || " Do seu diário · " in it })
        dropScreen()
        open(height = 9_000, width = 384)
        openArea(HealthArea.METABOLISM)
        // With no first page before it, what can't wait is said here.
        assertEquals(listOf("Pede atenção", "Febre: Medida de ${date(0)}, 13:20: 38,6 °C"), part(report(title = "Glicose e temperatura"), "Glicose e temperatura").lines().take(2))
    }

    @Test
    fun `what the user wrote down is told by its day, of these weeks alone`() {
        everything()
        openTab()
        val report = report()
        assertEquals("${date(12)}: Azia 22:10 Intensidade 2 de 5\n${date(3)}: Enxaqueca 15:30 Intensidade 4 de 5 · 1h 35m\nDepois do almoço", part(report, "Sintomas"))
        assertFalse(report, "Tontura" in report)
        fun stretch(first: Long, last: Long) = plain(app.resources.dateRange(day(first), day(last), day(0), portuguese))
        assertEquals("one night of illness, without what doesn't make a day unusual", listOf("Viagem: ${stretch(36, 33)}", "Doença: "), part(report, "Dias marcados como atípicos").lines().map { if (it.startsWith("Doença")) it.take(8) else it })
    }

    @Test
    fun `each reading of the pressure is there, of the days that its average is of`() {
        everything()
        openTab()
        val each = part(report(), "Cada medida da pressão").lines()
        assertEquals("Média: 136/86 mmHg, de 28 medidas em 7 dias", each.first())
        assertEquals((7L downTo 1L).map { "${date(it)}: Média 136/86 mmHg, de 4 medidas: 07:10 134/84, pulso 62 · 07:12 136/86, pulso 62 · 19:10 136/86, pulso 62 · 19:12 138/88, pulso 62" }, each.takeLast(7))
    }

    /** How many dots of the shared pages are of a colour that no letter has. */
    private fun coloured(): Int {
        val all = BitmapFactory.decodeFile(sharedFile("pdf").path)
        val dots = IntArray(all.width * all.height).also { all.getPixels(it, 0, all.width, 0, 0, all.width, all.height) }
        return dots.count { dot -> listOf(dot shr 16 and 255, dot shr 8 and 255, dot and 255).let { it.max() - it.min() } > 80 }
    }

    @Test
    @Config(shadows = [ShadowPdf::class])
    fun `the days of each number are drawn, unless that is turned off`() {
        everything()
        openTab()
        val drawn = report()
        assertTrue(drawn, "Cada desenho mostra os dias das últimas 8 semanas." in drawn && "Linha tracejada" in drawn)
        assertSees("No PDF, cada número também tem o desenho dos dias dele.")
        tap("Compartilhar PDF")
        val dots = coloured()
        assertTrue("$dots", dots > 5_000)
        tap("Editar")
        tap("Desenhos dia a dia")
        tap("Revisar relatório")
        val bare = plain(reviewedReport("Saúde geral"))
        assertFalse(bare, "desenho" in bare || "Linha tracejada" in bare)
        assertGone("No PDF, cada número também tem o desenho dos dias dele.")
        tap("Compartilhar PDF")
        assertEquals(0, coloured())
    }

    @Test
    fun `there is no report of nothing`() {
        open(height = 9_000, width = 384)
        openArea(HealthArea.SLEEP)
        assertFalse("${said()}", pressable("Relatório"))
        app.features.update { it.copy(profile = null, weights = Weights()) }
        go(Tab.HEALTH)
        assertSees("Nada medido ainda")
        assertFalse("${said()}", pressable("Relatório"))
        life.others(listOf(life.other("glucose", 1, 92.0), life.other("water", 1, 700.0)))
        store.notifyCopied()
        assertTrue(await { pressable("Relatório") })
        tap("Relatório")
        fun off() = SemanticsProperties.Disabled in find("Revisar relatório") { it.config.contains(SemanticsActions.OnClick) }.config
        assertFalse(off())
        tap("Glicose e temperatura")
        assertFalse(off())
        tap("Água e alimentação")
        assertTrue("nothing is chosen", off())
    }

    /** It says how someone is: the words are never written to disk, but what was chosen for them is kept. */
    @Test
    fun `it stays as it was read, while the phone turns and while something new is measured`() {
        everything()
        openTab()
        tap("Relatório")
        tap("Sono")
        tap("Desenhos dia a dia")
        type("Observações (opcional)", "Tomo um remédio à noite.\nDurmo mal?")
        tap("Revisar relatório")
        val report = reviewedReport("Saúde geral")
        assertEquals("Tomo um remédio à noite.\nDurmo mal?", part(plain(report), "Contexto informado pela pessoa"))
        assertFalse("136/86" in savedState())
        rotate()
        assertEquals(report, reviewedReport("Saúde geral"))
        life.others(listOf(life.other("body_temp", 0, 39.9, time = "13:50")))
        store.notifyCopied()
        pass(Duration.ofSeconds(5))
        assertTrue("the tab behind it has the new one", await { overview!!.areas.any { view -> view.numbers.any { it.value == 39.9 } } })
        settle(600)
        assertEquals(report, reviewedReport("Saúde geral"))
        tap("Editar")
        rotate()
        val off = inFront().filter { it.config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.Off }.map { plain(words(it)) }
        assertEquals(listOf("Sono", "Desenhos dia a dia As últimas 8 semanas de cada número"), off)
        assertSees("Durmo mal?")
        tap("Revisar relatório")
        assertTrue("39,9 °C" in plain(reviewedReport("Saúde geral")))
    }

    @Test
    fun `it is written in English too`() {
        everything()
        openTab("en-rUS")
        tap("Report")
        tap("Review report")
        assertSees("Review before sharing")
        val said = inFront().filter { it.config.contains(SemanticsProperties.Heading) }.map(::words)
        assertEquals(
            listOf(
                "PDF report", "Health-Traxk | General health", "Blood pressure, movement, and body temperature need attention", "What changed", "What every adult is advised",
                "Blood pressure", "Every blood pressure reading", "Movement", "Glucose and temperature", "Heart", "Weight and body", "Sleep", "Breathing", "Fitness", "Stress and recovery",
                "Well-being", "Water and food", "Symptoms", "Days marked as unusual", "How this is worked out",
            ),
            said,
        )
        val all = inFront().map { plain(words(it)) }
        assertEquals(emptyList<String>(), all.filter { Regex("(?i)\\b(today|yesterday)\\b").containsMatchIn(it) })
        assertTrue("$all", all.any { it.startsWith("Weight and body: 78.0 kg") && "down 2.3 kg in 29 days" in it })
    }

    @Test
    fun `days that follow each other are told as one stretch`() {
        assertEquals(emptyList<LongRange>(), stretches(emptyList()))
        assertEquals(listOf(3L..3L, 5L..7L, 9L..9L), stretches(listOf(9, 5, 7, 3, 6)))
    }
}
