package club.touchtech.openmemeband.ui.overview

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.today.ShortDate
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page of each part of the health: what it says first, its numbers with their days, and where each thing leads. */
class AreaScreenTest : RealOverview() {
    private fun openAreas() {
        life.whole()
        openTab()
    }

    @Test
    fun `each number has a card, and it opens the page that has all of it`() {
        openAreas()
        val alone = mutableListOf<String>()
        for (area in HealthArea.entries) {
            val names = NUMBERS[area].orEmpty()
            openArea(area)
            assertEquals("$area", names, nodes().filter { SemanticsActions.CustomActions in it.config }.map(::words))
            val numbers = overview!!.areas.first { it.area == area }.numbers
            for ((number, name) in numbers.zip(names)) {
                val page = number.page()
                if (page == null) alone += name else assertOpens(page, name) { tap(name) }
                assertEquals(name, page != null, pressable(name))
            }
            back()
        }
        assertEquals("numbers that have no page of their own", listOf("Esforço do dia", "Recuperação"), alone)
    }

    @Test
    fun `a finger held on the days of a number reads one of them, and a tap on what it reads opens that day`() {
        openAreas()
        openArea(HealthArea.SLEEP)
        assertEquals("Hoje · 7h 20m ›", held("Tempo de sono", 0.999f))
        val back = 9L
        val said = held("Tempo de sono", (55.5f - back) / 56)
        assertEquals("${named(back)} · 7h 43m ›", said)
        // It stays there for a while after the finger has gone.
        touch(said!!)
        assertEquals(Route.Sleep(LocalDate.now().minusDays(back)), top)
    }

    /** "Seg. 21 dez.", with the year where it isn't this one. */
    private fun named(back: Long) = LocalDate.now().let { today ->
        val day = today.minusDays(back)
        plain((if (day.year == today.year) ShortDate.WEEKDAY else ShortDate.WEEKDAY_YEAR).format(PORTUGUESE).format(day)).replaceFirstChar { it.uppercase(PORTUGUESE) }
    }

    @Test
    fun `a screen reader steps through the days and opens one`() {
        openAreas()
        openArea(HealthArea.MOVEMENT)
        val days = tips("Passos")
        // The eight weeks up to yesterday: today is still going on.
        assertEquals(56, days.size)
        assertEquals("Ontem · 6.201 ›", days.last())
        fun does(label: Int) = chart("Passos").config[SemanticsActions.CustomActions].first { it.label == app.getString(label) }.action()
        does(R.string.chart_open_value)
        assertTrue("$top", top is Route.MetricDetail)
    }

    @Test
    fun `what else measured the same is told apart, with the way to compare the two`() {
        openAreas()
        openArea(HealthArea.MOVEMENT)
        assertSees("De outras fontes")
        assertOpens(Route.OtherAppMetric("steps"), "the other app's steps") { tap("Passos com.watch") }
        assertOpens(Route.SettingsSub(SettingsPage.COMPARE_SOURCES), "side by side") { tap("Comparar fontes") }
    }

    @Test
    fun `what was measured long ago is there with its day, and what nobody ever told is named`() {
        openAreas()
        openArea(HealthArea.FOOD)
        assertSees("Traga de outro app pela Conexão Saúde.")
        assertSees("Alimentação, proteína e carboidratos. O que for registrado entra aqui sozinho.")
        assertOpens(Route.OtherAppMetric("water"), "an old record") { tap("Água") }
        assertOpens(Route.SettingsSub(SettingsPage.OTHER_APPS), "other apps") { tap("Dados de outros apps") }
    }

    @Test
    fun `each area leads to what else the app has on it`() {
        openAreas()
        val pages = mapOf(
            HealthArea.SLEEP to listOf("Gravação da noite" to Route.NightRecordings, "Descobertas" to Route.Discoveries),
            HealthArea.PRESSURE to listOf("Medidor de pressão Omron" to Route.Omron(OmronModel.PRESSURE)),
            HealthArea.FITNESS to listOf("Recordes" to Route.Records, "Registro de força" to Route.StrengthLog, "Calendário de treino" to Route.TrainingCalendar),
            HealthArea.RECOVERY to listOf("Respiração guiada" to Route.Breathing),
            HealthArea.MIND to listOf("Diário de sintomas" to Route.Symptoms, "Traxk na pulseira" to Route.TraxkBand),
        )
        for ((area, links) in pages) {
            openArea(area)
            for ((name, page) in links) assertOpens(page, name) { tap(name) }
            back()
        }
    }

    @Test
    fun `the answer comes first and says why`() {
        openAreas()
        fun answer(area: HealthArea, until: String): List<String> {
            openArea(area)
            return said().let { it.subList(it.indexOf("Últimas 4 semanas") + 1, it.indexOfFirst { stop -> stop.startsWith(until) }) }.also { back() }
        }
        assertEquals(listOf("Mudou em 4 semanas", "Coração em repouso: 6 bpm a menos"), answer(HealthArea.HEART, "Coração em repouso, "))
        assertEquals(
            listOf("Dentro do recomendado", "Tempo de sono, 7 horas ou mais, 7h 39m", "Nada mudou com clareza em relação às 4 semanas anteriores."),
            answer(HealthArea.SLEEP, "Tempo de sono, 7h"),
        )
        assertEquals(
            listOf(
                "Pede atenção", "Minutos ativos por semana, 150 minutos ou mais, 25 min, Abaixo do recomendado, Média de 4 semanas. Um minuto intenso conta como dois.",
                "Passos: 2.200 a mais",
            ),
            answer(HealthArea.MOVEMENT, "Passos, "),
        )
        assertEquals(listOf("Ainda são poucos dias", "Cada número abaixo já mostra o que foi medido."), answer(HealthArea.METABOLISM, "Glicose no sangue, "))
    }

    @Test
    fun `the titles lead through a page`() {
        openAreas()
        openArea(HealthArea.MOVEMENT)
        assertEquals(
            listOf("Movimento", "Pede atenção", "De outras fontes", "Ainda sem dados", "Mais sobre isto"),
            nodes().filter { SemanticsProperties.Heading in it.config }.map(::words),
        )
    }

    @Test
    fun `an area without data says what brings it some`() {
        openTab()
        for (area in HealthArea.entries - HealthArea.BODY) {
            openArea(area)
            assertSees("Sem dados nas últimas 4 semanas")
            assertSees(plain(app.getString(area.bring)))
            assertNull("$area", nodes().firstOrNull { SemanticsActions.CustomActions in it.config })
            back()
        }
    }

    private companion object {
        val PORTUGUESE: Locale = Locale.forLanguageTag("pt-BR")

        val NUMBERS = mapOf(
            HealthArea.SLEEP to listOf(
                "Tempo de sono", "Sono profundo", "Sono REM", "Tempo acordado", "Início do sono", "Variação do horário de dormir", "Pontuação do sono", "Tempo para adormecer", "Movimento no sono",
            ),
            HealthArea.HEART to listOf("Coração em repouso", "Menor frequência da noite", "Variação do coração (VFC)", "Frequência média do dia"),
            HealthArea.PRESSURE to listOf("Primeiro número da pressão", "Segundo número da pressão"),
            HealthArea.BREATHING to listOf("Oxigênio no sangue", "Frequência respiratória", "Uso do CPAP", "Eventos por hora com o CPAP"),
            HealthArea.MOVEMENT to listOf("Passos", "Minutos ativos", "Horas em pé", "Distância", "Calorias ativas"),
            HealthArea.FITNESS to listOf("VO₂ máximo", "Esforço do dia", "Tempo de treino"),
            HealthArea.BODY to listOf("Peso", "Gordura corporal", "Metabolismo basal"),
            HealthArea.RECOVERY to listOf("Recuperação", "Estresse"),
            HealthArea.METABOLISM to listOf("Glicose no sangue"),
            HealthArea.MIND to listOf("Meditação e respiração"),
        )
    }
}
