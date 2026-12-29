package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.WeeklyExerciseStore
import club.touchtech.openmemeband.health.importBatch
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.RestingVo2.Exercise
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.monthFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

/** The page of the VO₂ max: the latest value and those before it, how they stand for the person's age and sex, and the estimate at rest of who has none. */
class Vo2ScreenTest : RealApp() {
    private val store get() = app.features.health.store
    private val today = LocalDate.now()

    private fun at(day: LocalDate, hour: Int): Long = day.atTime(hour, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    private fun noon(daysAgo: Long) = at(today.minusDays(daysAgo), 12)

    private fun month(back: Int): YearMonth = YearMonth.from(today).minusMonths(back.toLong())

    /** On the first day of the month so many [back], this one being 0. */
    private fun first(back: Int, hour: Int = 0): Long = at(month(back).atDay(1), hour)

    /** "Dez. 2026" */
    private fun name(back: Int) = monthFormat(Locale.forLanguageTag("pt-BR"), short = true).format(month(back)).replace('\u00a0', ' ').replaceFirstChar(Char::titlecase)

    private fun run(at: Long, vo2: Int, sport: Int = RUN) = store.putDone(at, sport, seconds = 1_800, metres = 5_000, vo2 = vo2)

    /** A man of 45, 178 cm tall and of 78 kg, if nothing else is said. No birthday is near. */
    private fun person(age: Long = 45, sex: Int = 1, cm: Int = 178, kg: Float = 78f) =
        app.features.update { it.copy(profile = UserProfile(cm, kg, today.minusYears(age).minusDays(100), sex, 8_000, 400)) }

    private fun says(amount: Exercise, day: LocalDate = today) = WeeklyExerciseStore.say(app, amount, day)

    private fun show() {
        open(height = 6000)
        go(Route.Vo2Max)
    }

    private fun pages() = ViewModelProvider(activity)[Navigator::class.java].stack.toList()

    /** The text that begins with [start], whole: what a row or a card says. */
    private fun row(start: String): String {
        assertTrue("nothing begins with '$start': ${texts().distinct().take(80)}", await { texts().any { it.startsWith(start) } })
        return texts().first { it.startsWith(start) }
    }

    /** What the table says of each rating, the best first. */
    private fun table(): List<String> {
        await { heard().any { it.startsWith(RATINGS.first()) } }
        return heard().filter { it.substringBefore(',') in RATINGS }
    }

    @Test
    fun `the latest value says how it stands for the person's age, and opens its workout`() {
        person()
        run(noon(20), vo2 = 39)
        run(noon(1), vo2 = 46)
        show()
        assertEquals("O mais recente Ontem Corrida ao ar livre 46 ml/kg/min Bom para sua idade", row("O mais recente"))
        tap("O mais recente")
        assertEquals(Route.Workout(noon(1)), pages().last())
    }

    @Test
    fun `a value that came from Mi Fitness has no workout to open`() {
        person()
        store.importBatch { it.vo2(noon(1), 46, 4) }
        show()
        assertEquals("O mais recente Ontem Importação do Mi Fitness 46 ml/kg/min Bom para sua idade", row("O mais recente"))
        assertTrue(nodes().none { it.config.getOrNull(SemanticsActions.OnClick) != null && "O mais recente" in words(it) })
    }

    @Test
    fun `the table is that of the person's sex and age, and marks where the latest value stands`() {
        person()
        run(noon(1), vo2 = 46)
        show()
        assertSees("Homens de 40 a 49 anos")
        assertEquals(listOf("Superior, 53 ou mais", "Excelente, 47 a 52", "Bom, Você está aqui, 43 a 46", "Regular, 39 a 42", "Baixo, Até 38"), table())
        assertFalse(sees("A tabela vai"))
    }

    @Test
    fun `who is younger than anyone in the table sees the nearest group, and is told so`() {
        person(age = 19, sex = 2)
        run(noon(1), vo2 = 40)
        show()
        assertSees("Mulheres de 20 a 29 anos")
        assertSees("A tabela vai dos 20 aos 79 anos, e esta é a faixa mais perto da sua idade.")
    }

    @Test
    fun `the values of twelve months have a chart, and all there are a list`() {
        person()
        run(first(14), vo2 = 39)
        run(first(3), vo2 = 41)
        run(first(0), vo2 = 46)
        run(first(0, hour = 2), vo2 = 44, sport = TREADMILL)
        show()
        assertSees("Nos últimos 12 meses")
        assertExactly("41 a 46 ml/kg/min")
        val told = tips("VO₂ máximo por mês")
        assertEquals(12, told.size)
        assertEquals("${name(3)} · 41 ml/kg/min", told[8])
        assertEquals("${name(1)} · nenhum valor", told[10])
        assertEquals("${name(0)} · média de 45 ml/kg/min em 2 valores", told[11])
        assertSees("Todos os valores")
        val rows = written().dropWhile { it != "Todos os valores" }
        assertEquals(listOf("44", "46", "41", "39"), rows.filter { it.toIntOrNull() != null }.take(4))
        assertEquals(listOf("Corrida na esteira", "Corrida ao ar livre"), rows.filter { it.startsWith("Corrida") }.distinct())
    }

    @Test
    fun `a long list is shown a part at a time`() {
        person()
        for (back in 1L..31L) run(noon(back), vo2 = 40)
        show()
        assertSees("Todos os valores")
        fun listed() = texts().count { it.startsWith("Corrida ao ar livre") }
        assertEquals(30, listed())
        fun wide(name: String) = find(name) { SemanticsActions.OnClick in it.config }.boundsInRoot.width
        assertEquals("the button beside the list", wide("Corrida ao ar livre"), wide("Mostrar mais"))
        tap("Mostrar mais")
        assertTrue("${listed()}", await { listed() == 31 })
        assertFalse(sees("Mostrar mais"))
    }

    @Test
    fun `a long list stands under all the rest, which it would push out of reach`() {
        person()
        for (back in 1L..31L) run(noon(back), vo2 = 40)
        store.putExternal(listOf(ExternalRow("v", "vo2", noon(2), noon(2), null, 41.5, app = "com.other")), 1)
        show()
        assertSees("Todos os valores")
        assertSees("De outros apps")
        val words = written()
        val list = words.indexOf("Todos os valores")
        for (above in listOf("Estimativa em repouso", "De outros apps", "Como é calculado")) assertTrue("$above: ${words.indexOf(above)}, list: $list", words.indexOf(above) in 0 until list)
    }

    @Test
    fun `a single value has neither a chart nor a list`() {
        person()
        run(noon(1), vo2 = 46)
        show()
        assertSees("O mais recente")
        assertFalse(sees("Nos últimos 12 meses"))
        assertFalse(sees("Todos os valores"))
    }

    @Test
    fun `without any value there is the estimate at rest, as a range, and what it is made of`() {
        person()
        store.putResting(58)
        says(Exercise.UP_TO_AN_HOUR, today.minusDays(1))
        show()
        assertEquals(
            "Estimativa em repouso 35 a 45 ml/kg/min De baixo a bom para sua idade Em cerca de 2 de cada 3 pessoas, o valor medido no esforço máximo fica nessa faixa.",
            row("Estimativa em repouso"),
        )
        assertEquals(
            listOf("Superior, 53 ou mais", "Excelente, 47 a 52", "Bom, Dentro da sua estimativa, 43 a 46", "Regular, Dentro da sua estimativa, 39 a 42", "Baixo, Dentro da sua estimativa, Até 38"),
            table(),
        )
        assertEquals("Perfil e metas 45 anos · homem · 178 cm · 78,0 kg", row("Perfil e metas"))
        assertEquals("Frequência em repouso 58 bpm", row("Frequência em repouso"))
        assertEquals("Exercício em uma semana comum 20 a 60 minutos por semana · resposta de ontem", row("Exercício em uma semana comum"))
        tap("Perfil e metas")
        assertEquals(Route.SettingsSub(SettingsPage.PROFILE), pages().last())
    }

    @Test
    fun `with no value and no profile it says what may bring one, and asks for the profile first`() {
        open(height = 6000)
        app.features.update { it.copy(profile = null) }
        go(Route.Vo2Max)
        assertSees("Ainda sem número")
        assertSees("A pulseira pode dar esse número depois de uma corrida, caminhada, trilha, pedalada ou esteira. Nenhum treino seu trouxe um ainda.")
        assertSees("O app também estima em repouso. Falta o seu perfil: idade, sexo, altura e peso.")
        assertFalse(sees(" anos"))
        tap("Preencher o perfil")
        assertEquals(Route.SettingsSub(SettingsPage.PROFILE), pages().last())
    }

    @Test
    fun `the answer about exercise brings the estimate at once, and can be changed`() {
        person()
        store.putResting(58)
        show()
        assertSees("O app também estima em repouso. Falta dizer quanto exercício você faz em uma semana comum.")
        tap("Responder")
        tap("20 a 60 minutos por semana")
        assertSees("35 a 45 ml/kg/min")
        assertEquals(WeeklyExerciseStore.Answer(Exercise.UP_TO_AN_HOUR, today), WeeklyExerciseStore.answer(app))
        assertEquals("Exercício em uma semana comum 20 a 60 minutos por semana · resposta de hoje", row("Exercício em uma semana comum"))
        tap("Exercício em uma semana comum")
        tap("Pouco ou nenhum exercício")
        assertSees("31 a 42 ml/kg/min")
    }

    @Test
    fun `it says what the estimate still lacks, and what it can't be made of`() {
        person()
        says(Exercise.NONE)
        show()
        assertSees("O app também estima em repouso. Falta a frequência em repouso, que vem de uma noite com a pulseira.")
        assertFalse("nothing to press brings a night", sees("Responder") || sees("Preencher o perfil"))
        assertEquals("Frequência em repouso Vem de uma noite com a pulseira", row("Frequência em repouso"))
        person(age = 75)
        assertSees("O app também estima em repouso. A conta só vale dos 20 aos 70 anos.")
        person(cm = 100, kg = 200f)
        store.putResting(58)
        store.notifyChanged()
        assertSees("O app também estima em repouso. A conta não serve para a altura e o peso do seu perfil.")
    }

    @Test
    fun `beside a value the estimate waits folded, with what it is made of`() {
        person()
        run(noon(1), vo2 = 46)
        store.putResting(58)
        says(Exercise.UP_TO_AN_HOUR)
        show()
        assertEquals("Estimativa em repouso 35 a 45 ml/kg/min", row("Estimativa em repouso"))
        assertFalse(sees("Frequência em repouso"))
        tap("Estimativa em repouso")
        assertEquals("Frequência em repouso 58 bpm", row("Frequência em repouso"))
        assertSees("Em cerca de 2 de cada 3 pessoas, o valor medido no esforço máximo fica nessa faixa.")
    }

    @Test
    fun `beside a value the answer about exercise is asked for where the estimate waits`() {
        person()
        run(noon(1), vo2 = 46)
        store.putResting(58)
        show()
        assertEquals("Estimativa em repouso Falta dizer quanto exercício você faz em uma semana comum", row("Estimativa em repouso"))
        tap("Estimativa em repouso")
        assertFalse("there is nothing yet to say it of", sees("2 de cada 3"))
        assertEquals("Exercício em uma semana comum Toque para responder", row("Exercício em uma semana comum"))
        tap("Exercício em uma semana comum")
        tap("Pouco ou nenhum exercício")
        assertSees("Pouco ou nenhum exercício · resposta de hoje")
        assertEquals("Estimativa em repouso 31 a 42 ml/kg/min", row("Estimativa em repouso"))
    }

    @Test
    fun `a value without a profile stands alone, with the way to fill it in`() {
        run(noon(1), vo2 = 46)
        open(height = 6000)
        app.features.update { it.copy(profile = null) }
        go(Route.Vo2Max)
        assertSees("Com o seu perfil, o app diz como esse número fica entre as pessoas da sua idade e do seu sexo.")
        assertEquals("O mais recente Ontem Corrida ao ar livre 46 ml/kg/min", row("O mais recente"))
        tap("Preencher o perfil")
        assertEquals(Route.SettingsSub(SettingsPage.PROFILE), pages().last())
    }

    @Test
    fun `it tells what the numbers are, where they fail, and by whose study`() {
        person()
        run(noon(1), vo2 = 46)
        show()
        tap("Como é calculado")
        for (text in listOf("1.863 pessoas", "Cooper Institute", "metade das pessoas", "5,6%", "Não é diagnóstico")) assertSees(text)
    }

    @Test
    fun `what other apps measured is a tap away, once there is any`() {
        person()
        run(noon(1), vo2 = 46)
        show()
        assertSees("O mais recente")
        assertFalse(sees("De outros apps"))
        store.putExternal(listOf(ExternalRow("v", "vo2", noon(2), noon(2), null, 41.5, app = "com.other")), 1)
        store.notifyChanged()
        tap("De outros apps")
        assertEquals(Route.OtherAppMetric("vo2"), pages().last())
    }

    @Test
    fun `its card in the history opens the page, alone or beside another`() {
        run(noon(1), vo2 = 46)
        open(height = 6000)
        go(Tab.TRENDS)
        tap("VO₂ máximo")
        assertEquals(Route.Vo2Max, pages().last())
        back()
        val midnight = today.atStartOfDay(ZoneId.systemDefault()).toOffsetDateTime()
        // Told just now: of hours told at midnight none is left in the evening.
        store.putSummary(DailySummary(midnight.toEpochSecond(), midnight.offset.totalSeconds, recoveryHours = 18), Instant.now().epochSecond)
        store.notifyChanged()
        assertSees("Tempo de recuperação")
        tap("VO₂ máximo")
        assertEquals(Route.Vo2Max, pages().last())
        back()
        tap("Sobre VO₂ máximo")
        assertSees("consumo máximo de oxigênio")
    }

    @Test
    fun `the tab of the workouts leads to it, with the latest value`() {
        open(height = 6000)
        go(Tab.WORKOUTS)
        assertEquals("VO₂ máximo Faixa da sua idade e estimativa em repouso", row("VO₂ máximo"))
        run(noon(1), vo2 = 46)
        store.notifyChanged()
        assertSees("46 ml/kg/min · ontem")
        tap("VO₂ máximo")
        assertEquals(Route.Vo2Max, pages().last())
    }

    private companion object {
        val RATINGS = listOf("Superior", "Excelente", "Bom", "Regular", "Baixo")
        const val RUN = 1
        const val TREADMILL = 3
    }
}
