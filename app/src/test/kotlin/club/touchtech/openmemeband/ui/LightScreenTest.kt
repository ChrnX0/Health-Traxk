package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.ShortDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

/** The page with the light and the movement of a day, and of the two weeks up to it. */
class LightScreenTest : LitDays() {
    private fun show(date: LocalDate? = day) {
        open()
        go(Route.LightMovement(date))
    }

    private fun name(date: LocalDate) = ShortDate.WEEKDAY.format(Locale.forLanguageTag("pt-BR")).format(date).replace('\u00a0', ' ').replaceFirstChar(Char::titlecase)
    private fun dayOf(date: LocalDate) = ShortDate.DAY.format(Locale.forLanguageTag("pt-BR")).format(date).replace('\u00a0', ' ')

    /** The part of a day's chart at [hour] and [minute]. */
    private fun part(hour: Int, minute: Int = 0) = (hour * 60 + minute) / 1_440f

    /** How strong the amber is here, in hundredths: all of it leaves none of the blue of the white card. */
    private fun Bitmap.amber(x: Int, y: Int) = ((255 - Color.blue(getPixel(x, y))) / 2.55f).roundToInt()

    /** The same of the green, which leaves 31 of the red. */
    private fun Bitmap.green(x: Int, y: Int) = ((255 - Color.red(getPixel(x, y))) / 2.24f).roundToInt()

    /** Where the title [name] is on the page. */
    private fun place(name: String) = nodes().last { words(it) == name }.boundsInRoot

    /** Where [name] is, of all that say it the one to the left of the chart called [drawing]. */
    private fun beside(drawing: String, name: String): Rect {
        val at = chart(drawing).boundsInRoot
        return nodes().filter { words(it) == name }.map { it.boundsInRoot }.first { it.right <= at.left && it.center.y in at.top..at.bottom }
    }

    /** What the seal on the line of [title] says. */
    private fun seal(title: String): String? = place(title).let { line -> nodes().filter { it.boundsInRoot.center.y in line.top..line.bottom }.map(::words).firstOrNull { "coberto" in it } }

    @Test
    fun `a day says how long the light was bright, since when, and how far it went`() {
        aDay()
        show()
        // On the first two days of a year it is a day of the one before.
        says(name(day) + if (day.year == today.year) "" else " ${day.year}")
        says("1h 35m de luz forte")
        says("Primeira luz forte 07:40")
        says("Mais forte, às 12:00 22.000 lux")
        assertSees("Bem medido")
    }

    @Test
    fun `today is judged by the hours it has had so far, and tells only of them`() {
        // Less than a fifth of the ten hours that a whole day is judged by.
        atHour(1, 50)
        worn(at(0, date = today.minusDays(1)), at(1, 50, today), light = { 300 })
        show(date = null)
        says("0 min de luz forte")
        assertSees("Bem medido")
        assertEquals(listOf("00:00 · 2.000", "01:00 · 2.000"), tips("Movimento de cada hora"))
        assertEquals("beside the days before it too", "${name(today)} · 0 min", tips("Luz forte em cada dia").last())
        tap("Ver em texto")
        says("01:00 luz: 300 lux · movimento: 2.000")
        assertFalse("an hour that is still to come", texts().any { it.startsWith("02:00 ") })
        tap(app.getString(R.string.sheet_handle))
        assertGone("Por hora")
        tap("Dia anterior")
        assertEquals("a day that is over has them all", 24, tips("Movimento de cada hora").size)
    }

    @Test
    fun `the day and the night before it each say how well they were measured`() {
        slept(at(23, date = day.minusDays(1)), at(7), light = null)
        worn(at(2), at(7), light = { 1 })
        worn(at(7), at(20), light = { 300 })
        show()
        assertSees("Bem medido: 100% coberto")
        assertSees("Medido em parte: 62% coberto")
    }

    @Test
    fun `a day without bright light says nought and has no first`() {
        worn(at(8), at(20), light = { if (it == 200) 640 else 300 })
        show()
        says("0 min de luz forte")
        assertGone("Primeira luz forte")
        says("Mais forte, às 11:20 640 lux")
    }

    @Test
    fun `too little of a day gives no number, and still its chart`() {
        worn(at(8), at(9, 30), light = { 5_000 })
        show()
        says(FEW)
        assertFalse(sees("de luz forte"))
        assertFalse("how much of each light is a number too", sees("Quanto de cada luz"))
        assertFalse("and so is the average of the movement", sees("por minuto fora do sono"))
        assertEquals("08:45 – 09:00 · 5.000 lux", touched("Luz ao longo do dia", part(8, 52)))
    }

    @Test
    fun `a band worn only in bed doesn't tell of a day without light`() {
        slept(at(23, date = day.minusDays(1)), at(7))
        show()
        says(FEW)
        assertFalse(sees("de luz forte"))
        says("Dormindo 0 lux nunca acima de 1 lux")
    }

    @Test
    fun `the most that the band can write is said to be that or more`() {
        worn(at(8), at(20), light = { if (it == 0) 65_530 else 300 })
        show()
        says("65.530 lux ou mais")
        assertEquals("08:00 – 08:15 · 300 a 65.530 lux", touched("Luz ao longo do dia", part(8, 7)))
    }

    @Test
    fun `a day all in the dark has no hour in which it was brightest`() {
        worn(at(8), at(20), light = { 0 })
        show()
        says("0 min de luz forte")
        says("Mais forte")
        says("0 lux")
        // Where a dot on the first minute would be. The line itself is lower than that, at the foot.
        val picture = picture("Luz ao longo do dia")
        assertTrue(picture.amber((picture.width * part(12)).toInt(), picture.height - 1) > 40)
        assertEquals("nor a dot", 0, picture.amber((picture.width * part(8)).toInt(), picture.height - 6))
    }

    @Test
    fun `the chart says the light of each quarter of an hour`() {
        aDay()
        show()
        assertEquals("12:00 – 12:15 · 22.000 lux", touched("Luz ao longo do dia", part(12, 7)))
        assertEquals("from the weakest to the strongest", "12:30 – 12:45 · 120 a 22.000 lux", touched("Luz ao longo do dia", part(12, 37)))
        assertEquals("02:00 – 02:15 · 0 lux", touched("Luz ao longo do dia", part(2, 7)))
        assertEquals("23:45 – 00:00 · 8 lux", touched("Luz ao longo do dia", part(23, 52)))
        assertEquals("nine o'clock belongs to the next", "08:45 – 09:00 · 120 lux", touched("Luz ao longo do dia", part(8, 52)))
        says("1.000 lux: começa a luz forte")
        says("10 lux: o máximo recomendado antes de dormir")
    }

    @Test
    fun `the hours asleep are shaded behind the light`() {
        aDay()
        slept(at(14), at(15), nap = true)
        slept(at(23), at(1, date = day.plusDays(1)))
        show()
        says("Dormindo")
        val picture = picture("Luz ao longo do dia")
        // Above the brightest of the day there is only what lies behind.
        fun top(hour: Int, minute: Int = 0) = picture.getPixel((picture.width * part(hour, minute)).toInt(), 2)
        val awake = top(10)
        assertNotEquals("the night", awake, top(3))
        assertEquals("the nap, in the same colour", top(3), top(14, 30))
        assertEquals("the night after it, until midnight", top(3), top(23, 30))
        assertEquals(awake, top(8))
        assertEquals(awake, top(16))
        assertEquals(awake, top(22, 30))
        val chart = chart("Luz ao longo do dia").boundsInRoot
        val page = screen()
        for (x in listOf(chart.left - 6, chart.right + 6)) assertEquals("a night has more hours than the day has room for", awake, page.getPixel(x.toInt(), chart.top.toInt() + 2))
    }

    @Test
    fun `the lines of the chart are at the light they are named after`() {
        aDay()
        show()
        val picture = picture("Luz ao longo do dia")
        val card = picture.getPixel((picture.width * part(10)).toInt(), 2)
        // Ten times as strong is a fifth of the height. Between eight and nine and from two to four the day's own line is far from both.
        fun dashes(share: Float, from: Int, to: Int): Int {
            val rows = (picture.height * share).toInt().let { it - 2..it + 2 }
            return ((picture.width * part(from)).toInt() until (picture.width * part(to)).toInt()).count { x -> rows.any { picture.getPixel(x, it) != card } }
        }
        val wide = (picture.width * part(2)).toInt()
        assertTrue("1,000 lux: ${dashes(0.4f, 14, 16)} of $wide", dashes(0.4f, 14, 16) in wide / 3 until wide)
        assertTrue("10 lux: ${dashes(0.79f, 14, 16)} of $wide", dashes(0.79f, 14, 16) in wide / 3 until wide)
        assertEquals("and nothing between them and the top", 0, dashes(0.2f, 14, 16))
        val chart = chart("Luz ao longo do dia").boundsInRoot
        fun height(name: String) = (beside("Luz ao longo do dia", name).center.y - chart.top) / chart.height
        assertEquals("the names are beside them", 0.4f, height("1.000"), 0.03f)
        assertEquals(0.79f, height("10"), 0.03f)
    }

    @Test
    fun `a dot is on the strongest light of the day`() {
        aDay()
        show()
        assertSees("Mais forte, às 12:00")
        val picture = picture("Luz ao longo do dia")
        // The line goes up to it from the quarter of an hour before, and is much thinner.
        for ((x, y) in listOf(0 to 0, -6 to 0, 0 to -6, 0 to 6)) {
            val there = picture.amber(picture.width / 2 + x, (picture.height * 0.1315f).toInt() + y)
            assertTrue("$x, $y of its middle: $there", there > 95)
        }
    }

    @Test
    fun `the light is told apart by how strong it was, awake`() {
        aDay()
        show()
        says("Quanto de cada luz")
        says("Escuro ou penumbra até 10 lux 2h 00m")
        says("Luz fraca 11 a 249 lux 10h 25m")
        says("Luz média 250 a 999 lux 3h 00m")
        says("Luz forte 1.000 lux ou mais 1h 35m")
    }

    @Test
    fun `the bar of the four gives each the room of its time, and more colour the stronger it was`() {
        aDay()
        show()
        says("Quanto de cada luz")
        val names = nodes().first { words(it).startsWith("Escuro ou penumbra") }.boundsInRoot
        val page = screen()
        val bar = (place("Quanto de cada luz").bottom.toInt() until names.top.toInt()).first { page.amber(names.center.x.toInt(), it) > 40 } + 16
        // Each part, without the blended edge between it and the gap.
        val parts = mutableListOf<IntArray>()
        for (x in names.left.toInt() until names.right.toInt()) page.amber(x, bar).let { now -> if (parts.lastOrNull()?.first() == now) parts.last()[1]++ else parts += intArrayOf(now, 1) }
        val four = parts.filter { it[0] > 20 && it[1] > 8 }
        assertEquals(listOf(53, 68, 84, 100), four.map { it[0] })
        // The colour stands before the name, on its line: 12 dp wide and 8 dp away from it.
        val beside = listOf("Escuro ou penumbra", "Luz fraca", "Luz média", "Luz forte").map { name -> parts().first { words(it) == name && it.boundsInRoot.top > bar }.boundsInRoot }
        assertEquals("each name has the colour of its part", listOf(53, 68, 84, 100), beside.map { page.amber(it.left.toInt() - 28, it.center.y.toInt()) })
        val all = four.sumOf { it[1] }
        // 2h, 10h 25m, 3h and 1h 35m.
        listOf(120, 625, 180, 95).zip(four) { minutes, part -> assertEquals(minutes.toFloat(), part[1] * 1_020f / all, 12f) }
    }

    @Test
    fun `the night has its light and that of the hours before it`() {
        aDay()
        show()
        says("Luz antes e durante o sono")
        says("Sono das 23:00 às 07:00")
        says("Nas 3 horas antes 40 lux acima de 10 lux por 2h 10m")
        says("Dormindo 0 lux acima de 1 lux por 25 min; a mais forte, 120 lux, às 03:12")
    }

    @Test
    fun `a dark night says so, and an evening off the wrist has no number`() {
        slept(at(23, date = day.minusDays(1)), at(7))
        worn(at(7), at(20), light = { 300 })
        show()
        says("Dormindo 0 lux nunca acima de 1 lux")
        says("Nas 3 horas antes — Poucas leituras")
    }

    @Test
    fun `an evening shows although nothing was measured from bedtime on`() {
        worn(at(20, date = day.minusDays(1)), at(23, date = day.minusDays(1)), light = { 40 })
        slept(at(23, date = day.minusDays(1)), at(7), light = null)
        show()
        says("Sem registros neste dia")
        says("Nas 3 horas antes 40 lux acima de 10 lux por 3h 00m")
        says("Dormindo — Poucas leituras")
    }

    @Test
    fun `a night broken in two goes from its first hour to its last`() {
        slept(at(23, date = day.minusDays(1)), at(3))
        worn(at(3), at(4), light = { 200 })
        slept(at(4), at(8))
        show()
        says("Sono das 23:00 às 08:00")
    }

    @Test
    fun `a day nobody slept into has no card of the night`() {
        worn(at(8), at(20), light = { 300 })
        show()
        says("0 min de luz forte")
        assertFalse(sees("Luz antes e durante o sono"))
        assertFalse(sees("Dormindo"))
    }

    @Test
    fun `movement goes by the hour, with the average of the time awake`() {
        aDay()
        show()
        says("Pico de 5.200 às 18:00")
        says("Média de 2.188 por minuto fora do sono")
        val hours = tips("Movimento de cada hora")
        assertEquals(24, hours.size)
        assertEquals(listOf("06:00 · 7", "07:00 · 2.000"), hours.subList(6, 8))
        assertEquals("18:00 · 5.200", hours[18])
    }

    @Test
    fun `hours without any movement have no peak`() {
        worn(at(8), at(20), light = { 300 }, movement = { 0 })
        show()
        says("Média de 0 por minuto fora do sono")
        assertFalse(sees("Pico de"))
    }

    @Test
    fun `each day of the two weeks has its bright light, and a second tap opens it`() {
        aDay()
        val other = day.minusDays(3)
        worn(at(8, date = other), at(20, date = other), light = { if (it < 45) 5_000 else 200 })
        show()
        says("Duas semanas até ${dayOf(day)}")
        says("Luz forte em cada dia")
        says("média de 1h 10m")
        assertEquals(
            listOf("${name(other)} · 45 min ›", "${name(day.minusDays(1))} · 0 min ›", "${name(day)} · 1h 35m"),
            tips("Luz forte em cada dia").filterNot { "Sem leituras" in it },
        )
        val chart = chart("Luz forte em cada dia").boundsInRoot
        fun under(date: LocalDate) = nodes().filter { words(it) == dayOf(date) }.map { it.boundsInRoot }.first { it.top >= chart.bottom }
        assertEquals("from the first of them", chart.left, under(day.minusDays(13)).left, 1f)
        assertEquals("to the one shown", chart.right, under(day).right, 1f)
        touched("Luz forte em cada dia", 10.5f / 14)
        touched("Luz forte em cada dia", 10.5f / 14)
        says("45 min de luz forte")
        assertFalse(sees("1h 35m de luz forte"))
    }

    @Test
    fun `the average of the two weeks waits for today to be over`() {
        atHour(22, 20)
        val before = today.minusDays(1)
        worn(at(8, date = before), at(20, date = before), light = { if (it < 40) 5_000 else 300 })
        worn(at(8, date = today), at(22, date = today), light = { if (it < 120) 5_000 else 300 })
        show(date = null)
        says("média de 40 min")
        assertEquals(listOf("${name(before)} · 40 min ›", "${name(today)} · 2h 00m"), tips("Luz forte em cada dia").filterNot { "Sem leituras" in it })
    }

    @Test
    fun `of the two weeks, three minutes are a low bar, a day hardly measured a grey mark and one without any nothing`() {
        val part = day.minusDays(3)
        worn(at(8, date = part), at(9, date = part), light = { 5_000 })
        worn(at(8), at(20), light = { if (it < 3) 5_000 else 300 })
        show()
        assertEquals(
            listOf("${name(part)} · Poucas leituras ›", "${name(day)} · 3 min"),
            tips("Luz forte em cada dia").filterNot { "Sem leituras" in it },
        )
        settle(4_000)
        val chart = picture("Luz forte em cada dia")
        fun seen(i: Int, up: Int) = chart.getPixel((chart.width * (i + 0.5f) / 14).toInt(), chart.height - up)
        val card = seen(12, 3)
        assertEquals("nothing on the day before", card, seen(12, chart.height / 2))
        assertTrue(chart.amber((chart.width * 13.5f / 14).toInt(), chart.height - 6) > 95)
        assertEquals("an hour of it is the least that fills the height", card, seen(13, 20))
        val grey = seen(10, 3)
        assertNotEquals(card, grey)
        assertTrue("$grey", Color.red(grey) - Color.blue(grey) < 20)
        assertEquals("a mark, not a bar", card, seen(10, 20))
    }

    /** With two of them in full, nobody could tell which one the words are about. */
    @Test
    fun `of the two weeks the day shown stands out, and another while a finger is on it`() {
        aDay()
        val other = day.minusDays(3)
        worn(at(8, date = other), at(20, date = other), light = { if (it < 45) 5_000 else 200 })
        show()
        says("Luz forte em cada dia")

        /** Which of the two bars are in full colour, near their foot. */
        fun full(): List<Int> {
            val chart = picture("Luz forte em cada dia")
            return listOf(10, 13).filter { i ->
                val seen = chart.getPixel((chart.width * (i + 0.5f) / 14).toInt(), chart.height - 6)
                Color.red(seen) - Color.blue(seen) > 150
            }.also { chart.recycle() }
        }
        assertEquals(listOf(13), full())
        touched("Luz forte em cada dia", 10.5f / 14)
        assertEquals(listOf(10), full())
    }

    @Test
    fun `a day alone has nothing to be compared with`() {
        worn(at(8), at(20), light = { 300 })
        show()
        says("0 min de luz forte")
        assertSees("Até agora: 0 dias.")
        assertFalse(sees("Luz forte em cada dia"))
        assertFalse(sees("menos"))
        explain("O ritmo dos seus dias")
        assertSees("são precisos mais de 7 dias")
        assertFalse("there is no drawing to explain", sees("Cada linha é um dia"))
        assertFalse("nor numbers", sees("Nos estudos, os três primeiros números") || sees("Eles descrevem a sua rotina"))
    }

    @Test
    fun `few whole days say how many are still missing`() {
        aDay()
        show()
        says("Com 8 dias inteiros (20 horas medidas ou mais em cada um), os números do seu ritmo aparecem aqui. Até agora: 1 dia.")
        assertFalse(sees("Dias parecidos"))
    }

    @Test
    fun `two weeks have their hours side by side and what they say together`() {
        twoWeeks()
        show()
        assertSees("Dias parecidos 0: nada em comum; 1: todos iguais 1,00")
        assertSees("Quebras no dia perto de 0: um bloco só; perto de 2: muda a toda hora 0,38")
        assertSees("Contraste entre as horas mais ativas e as mais paradas, de 0 a 1 0,99")
        assertSees("5 horas mais paradas começam às 00:00")
        assertSees("10 horas mais ativas começam às 07:00")
        assertEquals("Bem medido: 100% coberto", seal("O ritmo dos seus dias"))
        assertFalse(sees("Até agora"))
        val hours = tips("Movimento de cada hora nos 14 dias")
        assertEquals(24, hours.size)
        assertEquals("08:00 · média de 2.000", hours[8])
        assertEquals("03:00 · média de 7", hours[3])
        explain("O ritmo dos seus dias")
        assertSees("Cada linha é um dia")
        assertSees("Os daqui saíram de 14 dias inteiros.")
        assertSees("são precisos mais de 7 dias")
        assertSees("Eles descrevem a sua rotina e não são um diagnóstico.")
    }

    @Test
    fun `the hours are drawn from the oldest day down to the one shown, stronger the more movement they had`() {
        val first = day.minusDays(13)
        worn(at(8, date = first), at(10, date = first), light = { 300 }, movement = { if (it < 60) 2_000 else 0 })
        worn(at(8), at(10), light = { 300 }, movement = { 8_000 })
        show()
        val chart = picture("Movimento de cada hora nos 14 dias")
        fun seen(row: Int, hour: Int) = chart.green((chart.width * (hour + 0.45f) / 24).toInt(), (chart.height * (row + 0.45f) / 14).toInt())
        assertEquals("the most of the two weeks", listOf(100, 100), listOf(seen(13, 8), seen(13, 9)))
        assertEquals("a quarter of it is half as strong", 55, seen(0, 8))
        assertEquals("still, and yet measured", 10, seen(0, 9))
        assertEquals("nobody measured these", listOf(0, 0, 0, 0), listOf(seen(0, 7), seen(0, 10), seen(6, 8), seen(13, 10)))
        assertEquals("12:00 · Sem leituras", touched("Movimento de cada hora nos 14 dias", 12.5f / 24))
        val top = beside("Movimento de cada hora nos 14 dias", dayOf(first)).center.y
        assertTrue("the dates are at the rows they name", top < beside("Movimento de cada hora nos 14 dias", dayOf(day)).center.y)
    }

    @Test
    fun `an hour that changes from day to day says how far`() {
        aDay()
        val other = day.minusDays(3)
        worn(at(8, date = other), at(20, date = other), light = { 200 }, movement = { 1_000 })
        show()
        assertEquals("18:00 · média de 3.100, de 1.000 a 5.200", tips("Movimento de cada hora nos 14 dias")[18])
    }

    @Test
    fun `the table has the hours in words`() {
        aDay()
        show()
        tap("Ver em texto")
        says("03:00 luz: 0 a 120 lux · movimento: 7")
        says("12:00 luz: 120 a 22.000 lux · movimento: 2.000")
        says("23:00 luz: 8 lux · movimento: 2.000")
    }

    @Test
    fun `an hour nobody measured says so in the table, and one hardly measured has no movement`() {
        worn(at(8), at(20, 10), light = { 300 })
        show()
        tap("Ver em texto")
        says("07:00 Sem leituras")
        says("20:00 luz: 300 lux")
    }

    @Test
    fun `the arrows go from day to day, and none comes after today`() {
        aDay()
        show(date = null)
        val next = find("Próximo dia") { SemanticsProperties.Role in it.config }
        assertTrue("there is no day after today", SemanticsProperties.Disabled in next.config)
        tap("Dia anterior")
        tap("Dia anterior")
        says("1h 35m de luz forte")
        tap("Próximo dia")
        assertGone("1h 35m de luz forte")
    }

    @Test
    fun `a day with nothing says what has the band measure it, and leads there`() {
        show()
        says("Sem registros neste dia")
        says("A pulseira só mede luz e movimento com a opção abaixo ligada.")
        assertFalse(sees("Duas semanas"))
        assertFalse("no hour to show nor to put in words", texts().any { it == "Movimento" || it == "Ver em texto" })
        says("Medir luz e movimento Gasta mais bateria; quanto, ainda não foi medido")
        tap("Medir luz e movimento")
        assertSees("A pulseira lê a luz que chega ao pulso")
    }

    @Test
    fun `an empty day beside measured ones still has the two weeks`() {
        twoWeeks()
        show(day.plusDays(1).also { assertTrue(it < today) })
        says("Sem registros neste dia")
        assertSees("Dias parecidos")
        tap("Dia anterior")
        says("0 min de luz forte")
    }

    private companion object {
        const val FEW = "Poucos minutos medidos fora do sono para dizer quanta luz este dia teve."
    }

    private fun look(fontScale: Float, language: String = "pt-rBR") {
        twoWeeks()
        aDay()
        open(language, height = 9_000, fontScale = fontScale)
        go(Route.LightMovement(day))
        settle(900)
        assertTrue("${texts()}", await { texts().any { it == "1h 35m de luz forte" || it == "1h 35m of bright light" } })
        assertTrue("${texts()}", await { sees("0,99") || sees("0.99") })
        assertEquals(emptyList<String>(), cutTexts())
        assertEquals(emptyList<String>(), badTexts())
        assertEquals(emptyList<String>(), unnamed())
    }

    @Test
    fun `nothing is cut or without a name`() = look(1f)

    @Test
    fun `nothing is cut or without a name with large text`() = look(1.5f)

    @Test
    fun `nothing is cut or without a name in English`() = look(1.5f, "en-rUS")
}
