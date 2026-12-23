package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putMotion
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.NightMotion
import club.touchtech.openmemeband.ui.discoveries.ExplorerViewModel
import club.touchtech.openmemeband.ui.discoveries.Measure
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The Explorer: any two of the user's numbers, each as its own screen says it, and only those two read. */
class ExplorerScreenTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()
    private val store get() = app.features.health.store

    private fun ago(days: Int) = today.minusDays(days.toLong())
    private fun at(date: LocalDate, hour: Int, minute: Int = 0) = date.atTime(hour, minute).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    /** The band on from 8:00 to 22:00, with [walked] minutes of a brisk walk and marks for [stood] hours. */
    private fun day(date: LocalDate, walked: Int, stood: Int = 0) {
        store.putMinutes(offset(at(date, 8)), (8..21).flatMap { h -> (0..50 step 10).map { MinuteSample(at(date, h, it), heartRate = 70, intensity = 7) } })
        store.putMinutes(offset(at(date, 9)), (0 until walked).map { MinuteSample(at(date, 9) + it * 60, steps = 110, heartRate = 95, intensity = 3) })
        store.putSummary(DailySummary(at(date, 0), offset(at(date, 0)), standingMask = (1 shl stood) - 1), at(date, 23))
    }

    /** The night into [date]: in bed at 23:00 and asleep [wait] minutes later, until 7:00. */
    private fun night(date: LocalDate, wait: Int) {
        val bed = at(date.minusDays(1), 23)
        store.putSleep(HealthStore.Sleep(bed + wait * 60, at(date, 7), offset(bed), 90, 300, 60, 0, null, null, null, false, inBed = bed), emptyList(), "night$date")
    }

    /** Thirty days: the more one walked, the sooner sleep came. */
    private fun aMonth() = repeat(30) { i ->
        val walked = 10 + i * 7 % 30 * 2
        day(ago(i + 1), walked, stood = 4 + i * 11 % 30 / 5)
        night(ago(i), wait = 45 - walked / 2)
    }

    private fun show(language: String = "pt-rBR", fontScale: Float = 1f) {
        open(language, height = 7000, fontScale = fontScale, width = 384)
        go(Route.Explorer)
    }

    /** Opens the field that says [now] and takes [wanted] from its list. */
    private fun choose(now: String, wanted: String) {
        tap(now)
        tap(wanted)
    }

    private fun read(): Set<Measure> = ViewModelProvider(activity)[ExplorerViewModel::class.java].data.value?.values?.keys.orEmpty()

    @Test
    fun `the numbers of the day are in one group and those of the night in another`() {
        val ofDay = listOf("Passos", "Minutos ativos", "Horas em pé", "Esforço do dia", "Estresse")
        val ofNight = listOf("Sono", "Tempo para adormecer", "Movimento no sono", "Repouso", "Menor frequência da noite", "VFC", "Respiração", "SpO₂")
        show()
        tap("Comparar Passos")
        assertSees("Escolha um número")
        val said = texts()
        assertEquals(
            listOf("Escolha um número", "Do dia") + ofDay + "Da noite" + ofNight,
            said.subList(said.indexOf("Escolha um número"), said.indexOf(ofNight.last()) + 1),
        )
        assertEquals("the one in use is marked", listOf("Passos"), nodes().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map(::words).filter { it in ofDay + ofNight })
    }

    @Test
    fun `what a day brought is held against the night after it`() {
        aMonth()
        show()
        choose("Comparar Passos", "Minutos ativos")
        choose("Com Sono", "Tempo para adormecer")
        assertSees("Um sobe, o outro desce")
        assertSees("Tempo para adormecer no dia seguinte:")
        assertSees("Minutos ativos: 10 min – 68 min")
        assertSees("Tempo para adormecer: 11 min – 40 min")
        val said = texts()
        assertEquals("on the ten days with the most activity", "16 min", said[said.indexOf("Minutos ativos em alta") + 1])
        assertEquals("on the ten with the least", "36 min", said[said.indexOf("Minutos ativos em baixa") + 1])
        val tips = tips("Minutos ativos em cima, Tempo para adormecer embaixo, dia a dia")
        assertEquals("every day has both", 30, tips.count { it.contains(Regex("· \\d+ min · \\d+ min$")) })
        tap("Como é calculado")
        assertSees(WHOLE_DAYS)
    }

    @Test
    fun `only the numbers asked for are read`() {
        aMonth()
        show()
        assertTrue("${read()}", await { read() == setOf(Measure.STEPS, Measure.SLEEP) })
        choose("Com Sono", "Horas em pé")
        assertSees("Horas em pé: 4 h – 9 h")
        assertEquals(setOf(Measure.STEPS, Measure.SLEEP, Measure.STANDING), read())
        choose("Comparar Passos", "Esforço do dia")
        assertTrue("${read()}", await { Measure.EFFORT in read() })
    }

    @Test
    fun `what a sync brings is counted`() {
        aMonth()
        show()
        choose("Comparar Passos", "Minutos ativos")
        assertSees("Minutos ativos: 10 min – 68 min")
        day(ago(3), walked = 90)
        store.notifyChanged()
        assertSees("Minutos ativos: 10 min – 90 min")
    }

    @Test
    fun `a number that is zero every day is said as it is`() {
        repeat(30) { i ->
            day(ago(i + 1), walked = 0)
            night(ago(i), wait = i)
        }
        show()
        choose("Com Sono", "Minutos ativos")
        choose("Comparar Passos", "Tempo para adormecer")
        tap("No mesmo dia")
        assertSees("Nenhuma ligação clara")
        assertSees("Minutos ativos: 0 min")
        assertFalse(sees("NaN"))
        assertFalse("they are told apart from a day not measured", sees("Sem dados"))
    }

    @Test
    fun `that short days are left out is said only of the numbers it is so for`() {
        fun how() {
            if (!sees("Compara o terço de dias mais alto")) tap("Como é calculado")
            assertSees("Compara o terço de dias mais alto")
        }
        aMonth()
        show()
        how()
        assertFalse("steps and sleep have no such rule", sees(WHOLE_DAYS))
        for (name in listOf("Minutos ativos", "Horas em pé", "Esforço do dia")) {
            choose("Comparar", name)
            assertSees("$name: ")
            how()
            assertSees(WHOLE_DAYS)
        }
        choose("Comparar", "Passos")
        choose("Com Sono", "Horas em pé")
        assertSees("Horas em pé: ")
        how()
        assertSees(WHOLE_DAYS)
    }

    @Test
    fun `effort with no zones to count it in says so, for no wait would bring it`() {
        aMonth()
        show()
        val profile = app.features.state.value.profile
        app.features.update { it.copy(profile = null) }
        choose("Com Sono", "Esforço do dia")
        assertSees("o app precisa das suas zonas de frequência cardíaca")
        assertFalse(sees("Ainda faltam dias"))
        choose("Comparar Passos", "Esforço do dia")
        assertSees("Com Passos")
        assertSees("o app precisa das suas zonas de frequência cardíaca")
        tap("Preencher o perfil")
        assertSees("Definir perfil e metas")
        app.features.update { it.copy(profile = profile) }
        back()
        assertSees("Esforço do dia: ")
        assertFalse(sees("Preencher o perfil"))
    }

    @Test
    fun `choosing the number the other side has swaps the two`() {
        show()
        choose("Com Sono", "Passos")
        assertSees("Comparar Sono")
        assertSees("Com Passos")
        choose("Comparar Sono", "Passos")
        assertSees("Comparar Passos")
        assertSees("Com Sono")
    }

    @Test
    fun `each number is said the way its own screen says it`() {
        repeat(20) { i ->
            day(ago(i + 1), walked = 20, stood = 6)
            night(ago(i), wait = 10)
            val asleep = at(ago(i + 1), 23, 10)
            val awake = at(ago(i), 7)
            store.putMinutes(offset(asleep), (asleep until awake step 600).map { MinuteSample(it, heartRate = if (it < asleep + 3_600) 50 else 60) })
            store.putMotion(HealthStore.Motion(asleep, awake, offset(asleep), NightMotion(28_000, 300, 47, 3_000), null), "night${ago(i)}")
        }
        show()
        for ((name, said) in listOf("Minutos ativos" to "20 min", "Horas em pé" to "6 h", "Esforço do dia" to "\\d+ pontos", "Tempo para adormecer" to "10 min", "Movimento no sono" to "6 vezes por hora", "Menor frequência da noite" to "50 bpm")) {
            choose("Comparar", name)
            assertTrue("$name: ${texts().filter { it.startsWith(name) }}", await { texts().any { Regex("$name: $said").matches(it) } })
        }
    }

    @Test
    fun `each name is right above its own line`() {
        aMonth()
        show()
        choose("Comparar Passos", "Minutos ativos")
        choose("Com Sono", "Horas em pé")
        assertSees("Horas em pé: 4 h – 9 h")
        val chart = nodes().first { words(it) == "Minutos ativos em cima, Horas em pé embaixo, dia a dia" }.boundsInRoot
        fun top(start: String) = nodes().first { words(it).startsWith(start) }.boundsInRoot.top
        assertTrue("both have the same colour: only the place tells them apart", top("Horas em pé: ") > chart.top + chart.height / 3)
        assertTrue(top("Minutos ativos: ") < chart.top + chart.height / 3)
    }

    @Test
    fun `the finger's line is in both charts and not through the words`() {
        aMonth()
        show()
        choose("Com Sono", "Tempo para adormecer")
        val name = "Passos em cima, Tempo para adormecer embaixo, dia a dia"
        val before = picture(name)
        assertNotNull("nothing is said at the last days", touched(name, 0.95f))
        val after = picture(name)
        val rows = (0 until after.height).filter { y -> (0 until after.width).any { x -> before.getPixel(x, y) != after.getPixel(x, y) } }
        val top = nodes().first { words(it) == name }.boundsInRoot.top
        val said = listOf("Passos: ", "Tempo para adormecer: ").map { start -> nodes().first { words(it).startsWith(start) }.boundsInRoot.translate(0f, -top) }
        assertEquals("a line under each name", listOf(true, true), said.map { t -> rows.count { it > t.bottom && it < t.bottom + 100 } > 80 })
        assertEquals("the names stay whole", 0, rows.count { y -> said.any { y > it.top && y < it.bottom } })
    }

    @Test
    fun `what is said under the finger hides neither the names nor the choice of days`() {
        aMonth()
        for (fontScale in listOf(1f, 1.5f)) {
            if (fontScale > 1f) dropScreen()
            show(fontScale = fontScale)
            val dp = activity.resources.displayMetrics.density
            val said = checkNotNull(touched("Passos em cima, Sono embaixo, dia a dia", 0.95f)) { "nothing is said at the last days, at $fontScale" }
            // The words have 5 dp of the bubble around them.
            val bubble = nodes().last { words(it) == said }.boundsInRoot.inflate(5 * dp)
            fun place(start: String) = nodes().last { words(it).startsWith(start) }.boundsInRoot
            // The rim of the choice, and as much again free.
            assertEquals("dp under the choice of days, at $fontScale", 8f, (bubble.top - place("1 ano").bottom) / dp, 1f)
            assertTrue("the first name, at $fontScale", bubble.bottom <= place("Passos: ").top)
        }
    }

    @Test
    fun `the two fields are as tall as each other, however long a name is`() {
        show()
        choose("Com Sono", "Menor frequência da noite")
        fun tall(field: String) = nodes().first { words(it) == field }.boundsInRoot.height
        assertEquals(tall("Com Menor frequência da noite"), tall("Comparar Passos"), 0.5f)
    }

    @Test
    fun `nothing is cut or broken, whatever is chosen`() {
        aMonth()
        for ((language, fontScale) in listOf("pt-rBR" to 1.5f, "en" to 1.5f)) {
            show(language, fontScale)
            val english = language == "en"
            tap(if (english) "Compare Steps" else "Comparar Passos")
            assertEquals("the list in $language", emptyList<String>(), cutTexts() + brokenWords())
            tap(if (english) "Lowest heart rate" else "Menor frequência da noite")
            tap(if (english) "With Sleep" else "Com Sono")
            tap(if (english) "Time to fall asleep" else "Tempo para adormecer")
            settle(900)
            assertEquals("the page in $language", emptyList<String>(), cutTexts() + brokenWords())
            assertEquals(emptyList<String>(), unnamed())
            leave()
        }
    }

    private companion object {
        const val WHOLE_DAYS = "só nos dias com 10 horas ou mais de leituras"
    }
}
