package club.touchtech.openmemeband.ui

import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.trends.TrendRange
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the band measured of light shows on other pages too, and leads to its own. */
class LightElsewhereTest : LitDays() {
    private fun pages() = ViewModelProvider(activity)[Navigator::class.java].stack.toList()

    private fun hoje() {
        open()
        repeat(2) { tap("Dia anterior") }
    }

    /** Hoje in its older form, where a day is picked from the week's strip by its letter and number. */
    private fun olderHoje() {
        open()
        runBlocking { app.features.update { it.copy(todayClassic = true) } }
        tap("${day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.forLanguageTag("pt-BR"))} ${day.dayOfMonth}")
    }

    @Test
    fun `Hoje has the bright light of the day, and opens its page`() {
        aDay()
        hoje()
        says("Luz recebida 1h 35m de luz forte; a primeira às 07:40 Luz ao longo do dia")
        tap("Luz recebida")
        says("1h 35m de luz forte")
        assertEquals(listOf(Route.LightMovement(day)), pages())
    }

    @Test
    fun `the older Hoje has it too`() {
        aDay()
        olderHoje()
        says("Luz recebida 1h 35m de luz forte; a primeira às 07:40 Luz ao longo do dia")
    }

    /** The rows of the tile that its line fills late in the day: nothing else there is amber. */
    private fun lineRows(): List<Int> {
        val tile = picture(texts().first { it.startsWith("Luz recebida") })
        val late = tile.width * 6 / 10 until tile.width * 8 / 10
        return (0 until tile.height).filter { y -> late.all { x -> tile.getPixel(x, y).let { Color.red(it) - Color.blue(it) > 60 } } }
            .also { assertTrue("no line on the tile", it.isNotEmpty()) }
    }

    @Test
    fun `the same light is as high in the line of any day`() {
        val dark = day.minusDays(1)
        val bright = day.minusDays(2)
        worn(at(8), at(20), light = { 300 })
        worn(at(8, date = dark), at(20, date = dark), light = { if (it < 60) 0 else 300 })
        worn(at(8, date = bright), at(20, date = bright), light = { if (it < 60) 20_000 else 300 })
        hoje()
        says("Luz recebida 0 min de luz forte; o máximo foi 300 lux Luz ao longo do dia")
        val rows = lineRows()
        tap("Dia anterior")
        settle(900)
        says("Luz recebida 0 min de luz forte; o máximo foi 300 lux Luz ao longo do dia")
        assertEquals("a day that began in the dark", rows, lineRows())
        tap("Dia anterior")
        settle(900)
        says("Luz recebida 1h 00m de luz forte; a primeira às 08:00 Luz ao longo do dia")
        assertEquals("and one that began in the sun", rows, lineRows())
    }

    @Test
    fun `light ten times as strong is as much higher each time in the line`() {
        worn(at(8), at(20), light = { if (it < 240) 30 else if (it < 480) 300 else 3_000 })
        hoje()
        says("Luz recebida 4h 00m de luz forte; a primeira às 16:00 Luz ao longo do dia")
        val tile = picture(texts().first { it.startsWith("Luz recebida") })
        // The line goes from the first reading to the last: each strength has a third of it.
        fun height(sixths: Int) = (0 until tile.height).filter { y -> tile.getPixel(tile.width * sixths / 6, y).let { Color.red(it) - Color.blue(it) > 60 } }.average()
        val (weak, medium, strong) = listOf(1, 3, 5).map(::height)
        assertTrue("$weak, $medium, $strong", weak - medium > 8)
        assertEquals(weak - medium, medium - strong, 1.5)
    }

    @Test
    fun `without bright light it says how far the light went`() {
        worn(at(8), at(20), light = { if (it == 200) 640 else 300 })
        hoje()
        says("Luz recebida 0 min de luz forte; o máximo foi 640 lux Luz ao longo do dia")
    }

    @Test
    fun `too little of a day gives no number`() {
        worn(at(8), at(9, 30), light = { 5_000 })
        hoje()
        says("Luz recebida — Poucas leituras Luz ao longo do dia")
    }

    @Test
    fun `a day without light has no place for it, until some arrives`() {
        val store = app.features.health.store
        store.putMinutes(0, listOf(MinuteSample(at(9), steps = 40, heartRate = 70, light = 0, bodyMomentum = 0)))
        hoje()
        assertSees("Minutos ativos")
        assertFalse(sees("Luz recebida"))
        worn(at(8), at(20), light = { 300 })
        store.notifyChanged()
        assertSees("Luz recebida")
    }

    @Test
    fun `nor in the older Hoje`() {
        app.features.health.store.putMinutes(0, listOf(MinuteSample(at(9), steps = 40, heartRate = 70, light = 0, bodyMomentum = 0)))
        olderHoje()
        assertSees("Minutos ativos")
        assertFalse(sees("Luz recebida"))
    }

    @Test
    fun `the chooser of cards has it and says when it shows`() {
        aDay()
        olderHoje()
        tap("Escolher cartões do resumo")
        assertSees("Mover Luz recebida para cima")
        assertSees("Só aparece nos dias em que a pulseira mediu a luz")
        find("Luz recebida") { SemanticsProperties.ToggleableState in it.config }.config[SemanticsActions.OnClick].action!!()
        tap("Salvar")
        assertGone("Luz recebida")
    }

    /** The page of the night that ended on that day, once it says all it has to say. */
    private fun sono() {
        open()
        go(Route.Sleep(day))
        assertSees("Perguntar sobre esta noite")
        waitForReaders()
    }

    @Test
    fun `the page of a night has its light and that of the hours before, and leads to the whole day`() {
        aDay()
        sono()
        assertSees("Luz antes e durante o sono")
        says("Nas 3 horas antes 40 lux acima de 10 lux por 2h 10m")
        says("Dormindo 0 lux acima de 1 lux por 25 min; a mais forte, 120 lux, às 03:12")
        assertFalse("the page has them at its top", texts().any { it.startsWith("Sono das") })
        tap("Ver a luz do dia inteiro")
        says("1h 35m de luz forte")
        assertEquals(listOf(Route.Sleep(day), Route.LightMovement(day)), pages())
    }

    @Test
    fun `its hours are those of the clock the page goes by`() {
        aDay(ahead = 2)
        sono()
        says("Dormindo 0 lux acima de 1 lux por 25 min; a mais forte, 120 lux, às 05:12")
        tap("Fuso de agora")
        says("Dormindo 0 lux acima de 1 lux por 25 min; a mais forte, 120 lux, às 03:12")
    }

    @Test
    fun `a night without light says nothing of it, until some arrives`() {
        val store = app.features.health.store
        val from = at(23, date = day.minusDays(1))
        store.putSleep(HealthStore.Sleep(from, at(7), -10_800, null, null, null, null, null, null, null, nap = false), emptyList(), "band")
        store.putMinutes(-10_800, (from until at(7) step 60).map { MinuteSample(it, heartRate = 60, light = 0, bodyMomentum = 0) })
        sono()
        assertFalse(sees("Luz antes e durante o sono"))
        aDay()
        store.notifyChanged()
        says("Dormindo 0 lux acima de 1 lux por 25 min; a mais forte, 120 lux, às 03:12")
    }

    @Test
    fun `nor does a nap`() {
        worn(at(8), at(14), light = { 300 })
        slept(at(14), at(15), nap = true)
        worn(at(15), at(20), light = { 300 })
        sono()
        assertFalse(sees("Luz antes e durante o sono"))
    }

    private fun historico() {
        open()
        tap("Histórico")
        tap("Trimestre")
    }

    @Test
    fun `Historico has the bright light of an average day, and opens the page`() {
        aDay()
        val before = day.minusDays(7)
        worn(at(7, date = before), at(23, date = before), light = { if (it < 45) 2_000 else 300 })
        historico()
        says("Luz recebida Média de 1h 10m de luz forte por dia")
        tap("Luz recebida")
        assertSees("Duas semanas até")
        assertEquals(listOf(Route.LightMovement(today)), pages())
    }

    @Test
    fun `the last day of a week that is over counts in its average`() {
        val last = TrendRange.WEEK.window(today, back = 1).end
        for ((date, bright) in listOf(last to 45, last.minusDays(2) to 15)) worn(at(8, date = date), at(20, date = date), light = { if (it < bright) 2_000 else 300 })
        app.features.health.store.putMinutes(0, listOf(MinuteSample(at(9, date = last), steps = 40, heartRate = 70, light = 300, bodyMomentum = 2_000)))
        open()
        tap("Histórico")
        tap("Semana")
        tap("Período anterior")
        says("Luz recebida Média de 30 min de luz forte por dia")
    }

    @Test
    fun `with every day measured only in part Historico has no average`() {
        worn(at(8), at(11), light = { 2_000 })
        app.features.health.store.putMinutes(0, listOf(MinuteSample(at(9), steps = 40, heartRate = 70, light = 2_000, bodyMomentum = 2_000)))
        historico()
        says("Luz recebida Poucas leituras")
    }

    @Test
    fun `a period without light has no row for it, until some arrives`() {
        val store = app.features.health.store
        store.putMinutes(0, listOf(MinuteSample(at(9), steps = 40, heartRate = 70, light = 0, bodyMomentum = 0)))
        historico()
        assertSees("Minutos ativos")
        assertFalse(sees("Luz recebida"))
        aDay()
        store.notifyChanged()
        says("Luz recebida Média de 1h 35m de luz forte por dia")
    }

    private fun explorer() {
        open(height = 7000, width = 384)
        go(Route.Explorer)
    }

    /** Opens the field that says [now] and takes [wanted] from its list. */
    private fun choose(now: String, wanted: String) {
        tap(now)
        tap(wanted)
    }

    /** What the Explorer has to choose from, with its two headings. */
    private fun offered(): List<String> {
        val said = texts()
        return said.subList(said.indexOf("Do dia"), said.size)
    }

    @Test
    fun `the Explorer has light and movement to choose from once the band measured any`() {
        val ofDay = listOf("Do dia", "Passos", "Minutos ativos", "Horas em pé", "Esforço do dia", "Estresse")
        val ofNight = listOf("Da noite", "Sono", "Tempo para adormecer", "Movimento no sono", "Repouso", "Menor frequência da noite", "VFC", "Respiração", "SpO₂")
        val store = app.features.health.store
        worn(at(8), at(20), light = { 0 }, movement = { 0 })
        explorer()
        tap("Comparar Passos")
        assertSees("Escolha um número")
        assertEquals("with the option off the band writes zeros", ofDay + ofNight, offered().take(ofDay.size + ofNight.size))
        assertFalse(sees("Luz"))
        aDay()
        store.notifyChanged()
        assertSees("Luz forte")
        val all = ofDay + listOf("Movimento", "Luz forte") + ofNight + listOf("Luz antes de dormir", "Luz durante o sono")
        assertEquals(all, offered().take(all.size))
    }

    @Test
    fun `the Explorer says each of them as its own page does`() {
        aDay()
        explorer()
        for ((name, said) in listOf("Luz forte" to "1h 35m", "Movimento" to "2.188", "Luz antes de dormir" to "40 lux", "Luz durante o sono" to "25 min")) {
            choose("Comparar", name)
            says("$name: $said")
        }
    }

    /** Opens what is behind the answer about [name], if it isn't open from the one before. */
    private fun how(name: String) {
        assertSees("$name: ")
        if (!sees("Compara o terço de dias mais alto")) tap("Como é calculado")
        assertSees("Compara o terço de dias mais alto")
    }

    @Test
    fun `and what each of them counts`() {
        val ofDay = "Luz forte é a de 1.000 lux para cima"
        val ofNight = "luz durante o sono é o tempo acima de 1 lux"
        aDay()
        explorer()
        tap("Como é calculado")
        assertSees("Compara o terço de dias mais alto")
        assertFalse("steps and sleep are none of them", sees(ofDay) || sees(ofNight))
        choose("Com Sono", "Luz durante o sono")
        how("Luz durante o sono")
        assertSees(ofNight)
        assertFalse(sees(ofDay))
        choose("Comparar Passos", "Luz forte")
        how("Luz forte")
        assertSees(ofDay)
        assertSees(ofNight)
        choose("Com Luz durante o sono", "Movimento")
        how("Movimento")
        assertSees(ofDay)
        assertEquals("once, though it is so of both", 1, texts().count { ofDay in it })
    }
}
