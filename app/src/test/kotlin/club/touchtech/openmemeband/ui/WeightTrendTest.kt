package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.ui.nav.Route
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page of the weight and that of the body fat: the last weighing, the trend and how it changed, a chart, what the weight is made of and the weighings themselves. */
class WeightTrendTest : RealWeight() {
    private fun page(language: String = "pt-rBR") = pageOf("weight", language)
    private fun since(back: Long) = dates(back).single()

    private fun trend() = between("Tendência", "Registros").takeWhile { it != "Gordura e massa magra" }

    /** What the card of the trend says before the numbers of its chart. */
    private fun said() = trend().drop(1).takeWhile { !AXIS.matches(it) }
    private fun madeOf() = between("Gordura e massa magra", "Registros").drop(1)

    /** Each weighing of the list: when it was, how much and what else is said of it. */
    private fun records(): List<List<String>> {
        val all = between("Registros", "Como se pesar").drop(1).filter { it != "Mostrar mais" }
        val starts = all.indices.filter { WHEN.containsMatchIn(all[it]) }
        return starts.mapIndexed { i, from -> all.subList(from, starts.getOrElse(i + 1) { all.size }).let { row -> row.take(1) + row.drop(1).sortedBy { !FIGURE.matches(it) } } }
    }

    // --- the trend ---

    @Test
    fun `the trend is told with how much it changed, since when and how fast`() {
        kept(losing(0L..45L))
        page()
        assertEquals(
            "with one scale there is nobody to choose",
            listOf("Peso", "80,0 kg", "Balança Omron · hoje, 07:10", "30 dias", "90 dias", "1 ano"), between("Peso", "Tendência"),
        )
        assertEquals(
            listOf("80,9 kg", "Caiu", "−2,6 kg desde ${since(29)} · cerca de 0,6 kg por semana", "Passa de 1,7 kg, o quanto a água do corpo pode mudar sozinha."),
            said(),
        )
        tap("90 dias")
        assertEquals(
            listOf("80,9 kg", "Caiu", "−3,5 kg desde ${since(43)} · cerca de 0,6 kg por semana", "Passa de 1,7 kg, o quanto a água do corpo pode mudar sozinha."),
            said(),
        )
        assertGone("Gordura")
        tap("Como é calculado")
        assertSees("A água do corpo sozinha pode mudar o peso")
        assertGone("Uma balança de casa não mede a gordura")
    }

    @Test
    fun `a weight that goes up is told in the same way`() {
        kept((0L..45L).map { weighed(it, 84 - it / 10.0) })
        page()
        assertEquals(
            listOf("83,1 kg", "Subiu", "+2,6 kg desde ${since(29)} · cerca de 0,6 kg por semana", "Passa de 1,6 kg, o quanto a água do corpo pode mudar sozinha."),
            said(),
        )
    }

    @Test
    fun `a change that can be water alone isn't told as one`() {
        kept((0L..45L).map { weighed(it, 80 + it / 20.0) })
        page()
        assertEquals(listOf("80,4 kg", "Sem mudança clara", "−1,3 kg desde ${since(29)}", "Uma diferença de até 1,6 kg pode ser só água do corpo."), said())
        tap("90 dias")
        assertEquals(listOf("80,4 kg", "Caiu", "−1,8 kg desde ${since(43)} · cerca de 0,3 kg por semana"), said().take(3))
    }

    @Test
    fun `the same weight as before has nothing to explain`() {
        kept((0L..45L).map { weighed(it, 80.0) })
        page()
        assertEquals(listOf("80,0 kg", "Sem mudança clara", "Sem diferença desde ${since(29)}"), said())
    }

    @Test
    fun `with few weighings it takes more to believe a change`() {
        kept(weighed(20, 84.0), weighed(0, 82.0))
        page()
        assertEquals(listOf("82,2 kg", "Sem mudança clara", "−1,8 kg desde ${since(20)}", "Uma diferença de até 2,5 kg pode ser só água do corpo."), said())
    }

    @Test
    fun `over most of a year the pace is told by the month`() {
        kept((0L..385L step 7).map { weighed(it, 80 + it / 50.0) })
        page()
        tap("1 ano")
        assertEquals(listOf("80,1 kg", "Caiu", "−7,3 kg desde ${since(364)} · cerca de 0,6 kg por mês", "Passa de 1,7 kg, o quanto a água do corpo pode mudar sozinha."), said())
    }

    @Test
    fun `one weighing alone has no trend yet`() {
        kept(weighed(0, 80.0))
        page()
        assertEquals(listOf("Ainda não há tendência: para isso falta uma pesagem em outro dia."), said())
        val drawn = Drawn(days = 30, empty = 15.0)
        assertTrue("its dot", drawn.inked(0.0) > 0)
        assertEquals("and no line through it", 0, drawn.inked(0.46))
        assertEquals("the chart has it, with nothing to tell apart", listOf("${day(0)} · 80,0 kg"), tips("Peso"))
        listOf("Cada dia", "Menor", "Maior").forEach { assertGone(it) }
        assertSees("1 de 30 dias com registros")
    }

    @Test
    fun `days apart by less than two weeks have a trend and no change yet`() {
        kept(weighed(13, 84.0), weighed(0, 80.0))
        page()
        assertEquals(
            listOf("80,8 kg", "A primeira pesagem deste período foi ${day(13, inside = true)}, e a mudança aparece com outra pelo menos duas semanas depois."),
            said(),
        )
        kept(weighed(14, 84.0))
        assertSees("desde ${since(14)}")
        assertGone("A primeira pesagem deste período")
    }

    // --- somebody else on the scale ---

    @Test
    fun `a weighing far from the others is in the list and out of the trend, and says so`() {
        kept(losing(0L..45L) + weighed(0, 62.0, time = "07:30"))
        page()
        assertSees("Balança Omron · hoje, 07:30 · fora da tendência")
        assertEquals(listOf("80,9 kg", "Caiu"), said().take(2))
        assertEquals("1 pesagem ficou de fora: está longe das outras e deve ser de outra pessoa.", said().last())
        assertEquals(listOf(listOf("Hoje, 07:30", "62,0 kg", "fora da tendência"), listOf("Hoje, 07:10", "80,0 kg")), records().take(2))
        assertEquals("80,0 kg", under("Menor"))
        kept(weighed(3, 63.0, time = "07:30"))
        assertSees("2 pesagens ficaram de fora: estão longe das outras e devem ser de outra pessoa.")
    }

    @Test
    fun `a period with only somebody else's weighing has no trend`() {
        kept(weighed(29, 62.0), weighed(30, 80.0), weighed(31, 80.0), weighed(32, 80.0))
        page()
        assertEquals(listOf("Tendência", "1 pesagem ficou de fora: está longe das outras e deve ser de outra pessoa."), trend())
        assertEquals(1, records().size)
        tap("90 dias")
        assertEquals("80,0 kg", said().first())
    }

    // --- the chart ---

    /** The chart of the last [days] as it is drawn. On the day [empty] there are only its thin lines. */
    private inner class Drawn(private val days: Int, private val empty: Double) {
        val picture = picture("Peso")
        fun column(back: Double) = (picture.width * (days - 0.5 - back) / days).toInt()
        fun inked(back: Double) = (0 until picture.height).count { inked(back, it) }
        fun inked(back: Double, row: Int) = picture.getPixel(column(back), row) != picture.getPixel(column(empty), row)
    }

    @Test
    fun `the chart has the weight of each day beside the trend, and of each week in a year`() {
        kept(losing(0L..45L))
        page()
        val tips = tips("Peso")
        assertEquals(30, tips.size)
        assertEquals(listOf("${day(29)} · 82,9 kg · tendência 83,5 kg", "${day(0)} · 80,0 kg · tendência 80,9 kg"), listOf(tips.first(), tips.last()))
        assertEquals(
            listOf("83", "82", "81", "80") + dates(29, 14, 0) + listOf("Cada dia", "Tendência", "Menor", "80,0 kg", day(0), "Maior", "82,9 kg", day(29), "30 de 30 dias com registros"),
            trend().drop(1 + said().size),
        )
        tap("1 ano")
        val weeks = tips("Peso")
        // Weeks that end today: the seventh back has only the first four of the days with a weighing.
        assertEquals(listOf("${span(48, 42)} · 84,4 kg · tendência 84,3 kg", "${span(6, 0)} · 80,3 kg · tendência 80,9 kg"), listOf(weeks.first(), weeks.last()))
        assertEquals(7, weeks.size)
        assertSees("Cada semana")
        assertGone("Cada dia")
        assertGone("dias com registros")
        assertEquals("of the days, also where the chart has weeks", listOf("80,0 kg", "84,5 kg"), listOf(under("Menor"), under("Maior")))
    }

    /** The words of the page say the numbers; only the drawing says where they stand. */
    @Test
    fun `the dots stand at the weights, the line at the trend, and each number beside its line`() {
        kept((20L..29L).map { weighed(it, 80.0) } + (0L..9L).map { weighed(it, 90.0) })
        page()
        val chart = Drawn(days = 30, empty = 15.0)
        val drawn = chart.picture
        // From 80 to 90 with a tenth of that over the one and under the other.
        fun row(kg: Double) = (drawn.height * (91 - kg) / 12).toInt()
        val empty = drawn.getPixel(chart.column(15.0), row(81.0))
        // At first the trend is at the weight itself. Later it is still on its way up, and only the dots are at 90.
        for (back in listOf(9.0, 5.0, 0.0)) assertTrue("the dot of $back days ago", chart.inked(back, row(90.0)))
        // Ten days at 80 and then ten at 90, ten days later: 0.9 of each day before.
        val older = (20..29).sumOf { Math.pow(0.9, it.toDouble()) }
        val newer = (0..9).sumOf { Math.pow(0.9, it.toDouble()) }
        val now = (older * 80 + newer * 90) / (older + newer)
        assertTrue("the trend is near $now", (row(now) - 2..row(now) + 2).all { drawn.getPixel(chart.column(0.0), it) != empty })
        // Between the two lots of dots only the line of the trend goes, and the thin lines under it.
        val line = (0 until drawn.height).filter { drawn.getPixel(chart.column(15.0), it) != empty }
        val halfway = 80 + ((older * 80 + 90 * Math.pow(0.9, 9.0)) / (older + Math.pow(0.9, 9.0)) - 80) * 5 / 11
        assertTrue("it goes across the gap at ${row(halfway)}: $line", (row(halfway) - 1..row(halfway) + 1).all { it in line })
        val top = chart("Peso").boundsInRoot.top
        for (kg in listOf(80, 85, 90)) {
            assertEquals("the $kg beside its line", row(kg.toDouble()).toFloat(), parts().single { words(it) == "$kg" }.boundsInRoot.center.y - top, 2f)
            assertTrue("a line at $kg", (row(kg.toDouble()) - 1..row(kg.toDouble()) + 1).any { it in line })
        }
    }

    /** Half of a number there would hang out of the chart, and moved into it, it would stand beside another height than its own. */
    @Test
    fun `a line right at the edge of the chart is left out with its number`() {
        kept((20L..29L).map { weighed(it, 74.1) } + (0L..9L).map { weighed(it, 84.1) })
        page()
        // The chart goes from 73.1 to 85.1.
        assertEquals(listOf("80", "75") + dates(29), trend().drop(1 + said().size).take(3))
    }

    /** Nobody knows what was there, and a line would say that it was something between. */
    @Test
    fun `the trend goes over a month without a weighing and not over a longer time`() {
        kept(weighed(80, 90.0), weighed(48, 80.0), weighed(4, 80.0))
        page()
        tap("90 dias")
        val drawn = Drawn(days = 90, empty = 88.0)
        assertTrue("joined over 32 days", drawn.inked(64.0) > 0)
        assertEquals("apart over 44 days", 0, drawn.inked(26.0))
        assertTrue("one alone has a short line, wider than its dot", drawn.inked(5.3) > 0)
    }

    // --- fat and lean mass ---

    @Test
    fun `the weight is told in its two parts, each with its change once that is more than an error of the scale`() {
        kept(losing(0L..45L) { 27 + it / 15.0 })
        page()
        assertSees("Balança Omron · hoje, 07:10 · gordura 27,0%")
        assertEquals(
            listOf(
                "Gordura", "27,6% do peso · sem mudança clara desde ${since(29)}", "22,3 kg",
                "Massa magra", "72,4% do peso · sem mudança clara desde ${since(29)}", "58,6 kg",
                "Massa magra é todo o resto: músculos, ossos, órgãos e água.",
                "Por erro da balança, a gordura pode variar até 2,2 kg e a massa magra até 2,8 kg.",
            ),
            madeOf(),
        )
        tap("90 dias")
        assertEquals(listOf("27,6% do peso · −2,9 kg desde ${since(43)}", "72,4% do peso · sem mudança clara desde ${since(43)}"), madeOf().filter { "do peso" in it })
        assertEquals(listOf("Hoje, 07:10", "80,0 kg", "gordura 27,0%"), records().first())
    }

    /** The words say how much each part is; only the drawing says which is which. */
    @Test
    fun `the first part of the bar is as long as the share of the fat`() {
        kept(losing(0L..45L) { 27 + it / 15.0 })
        page()
        val title = nodes().last { words(it) == "Gordura e massa magra" }.boundsInRoot
        val fat = nodes().first { "27,6% do peso" in words(it) }.boundsInRoot
        val drawn = screen()
        val row = ((title.bottom + fat.top) / 2).toInt()
        val inside = fat.left.toInt() + 8
        val end = (inside..fat.right.toInt()).first { drawn.getPixel(it, row) != drawn.getPixel(inside, row) }
        assertEquals(0.276f, (end - fat.left) / fat.width, 0.01f)
    }

    /** At the end of the row they left the words half of it, and "sem mudança clara desde 29 nov." took three lines. */
    @Test
    fun `with large text the kilos of a part stand on the line of its name`() {
        kept(losing(0L..45L) { 27 + it / 15.0 })
        open("pt-rBR", height = 9_000, fontScale = 1.5f)
        go(Route.OtherAppMetric("weight"))
        assertSees("Gordura e massa magra")
        for ((name, kilos, share) in listOf(Triple("Gordura", "22,3 kg", "27,6% do peso"), Triple("Massa magra", "58,6 kg", "72,4% do peso"))) {
            val (title, figure) = listOf(name, kilos).map { text -> parts().single { words(it) == text }.boundsInRoot }
            assertTrue("$kilos at ${figure.center.y}, $name at $title", figure.center.y in title.top..title.bottom && figure.left > title.right)
            assertTrue("what is said of $name begins beside $kilos", parts().first { share in words(it) }.boundsInRoot.top >= maxOf(title.bottom, figure.bottom) - 1)
        }
    }

    @Test
    fun `with no two weeks of fat there are the parts and nothing of a change`() {
        kept(weighed(20, 82.0), weighed(1, 80.0, 27.0))
        page()
        assertEquals(
            listOf("Gordura", "27,0% do peso", "21,7 kg", "Massa magra", "73,0% do peso", "58,5 kg", "Massa magra é todo o resto: músculos, ossos, órgãos e água."),
            madeOf(),
        )
    }

    // --- the page of the fat ---

    @Test
    fun `the page of the fat tells its own trend, from one percentage to another`() {
        kept(losing(0L..45L) { 27 + it / 8.0 })
        pageOf("body_fat")
        assertEquals(listOf("27,0%", "Balança Omron · hoje, 07:10"), between("27,0%", "30 dias"))
        assertEquals(listOf("28,1%", "Caiu", "De 31,3% para 28,1% desde ${since(29)}", "Passa de 2,6 pontos percentuais, o quanto uma balança de casa pode errar."), said())
        assertGone("Massa magra")
        assertEquals("${day(0)} · 27,0% · tendência 28,1%", tips("Gordura corporal").last())
        assertEquals(listOf(listOf("Hoje, 07:10", "27,0%"), listOf("Ontem, 07:10", "27,1%")), records().take(2))
        tap("Como é calculado")
        assertSees("Uma balança de casa não mede a gordura")
        assertGone("A água do corpo sozinha")
    }

    @Test
    fun `the average of a week is rounded like all else that is worked out here`() {
        kept(weighed(1, 80.0, 27.2), weighed(0, 80.0, 27.3))
        pageOf("body_fat")
        tap("1 ano")
        assertEquals("${span(6, 0)} · 27,3% · tendência 27,3%", tips("Gordura corporal").single())
    }

    @Test
    fun `a change of the fat that a scale can get wrong isn't told as one`() {
        kept(losing(0L..45L) { 27 + it / 15.0 })
        pageOf("body_fat")
        assertEquals(listOf("27,6%", "Sem mudança clara", "De 29,3% para 27,6% desde ${since(29)}", "Uma diferença de até 2,6 pontos percentuais pode ser só erro da balança."), said())
    }

    @Test
    fun `with few weighings the fat has to change more`() {
        kept(weighed(20, 80.0, 30.0), weighed(0, 80.0, 27.0))
        pageOf("body_fat")
        assertEquals(listOf("27,3%", "Sem mudança clara", "De 30,0% para 27,3% desde ${since(20)}", "Uma diferença de até 4 pontos percentuais pode ser só erro da balança."), said())
    }

    // --- the list ---

    @Test
    fun `a long list grows as it is asked to, and no more than there is`() {
        kept(losing(0L..29L) + losing(0L..5L).map { it.copy(at = it.at.plusMinutes(5)) })
        page()
        assertEquals(30, records().size)
        tap("Mostrar mais")
        assertEquals(36, records().size)
        assertGone("Mostrar mais")
    }

    @Test
    fun `weighings of long ago keep their last number, and the page says that there was none lately`() {
        kept(losing(200L..245L))
        page()
        assertSees("Balança Omron · ${day(200, inside = true)}, 07:10")
        assertSees("Nada gravado neste período")
        listOf("Tendência", "Registros").forEach { assertGone(it) }
        tap("1 ano")
        assertGone("Nada gravado neste período")
        assertEquals("100,9 kg", said().first())
    }

    @Test
    fun `a weighing of more than a year ago is still the last one, with its fat`() {
        kept(losing(400L..445L) { 27.0 })
        page()
        assertEquals(listOf("120,0 kg", "Balança Omron · ${day(400, inside = true)}, 07:10 · gordura 27,0%"), between("120,0 kg", "30 dias"))
        for (reach in listOf("30 dias", "90 dias", "1 ano")) {
            tap(reach)
            assertSees("Nada gravado neste período")
        }
        listOf("Tendência", "Registros").forEach { assertGone(it) }
    }

    @Test
    fun `before the first weighing the page says how to do it`() {
        page()
        val from = "Elas vêm da balança Omron pareada em Controle, ou de outro app pela Conexão Saúde."
        assertEquals(listOf("Nenhuma medida ainda", from, "Como se pesar"), between("Nenhuma medida ainda", "Peso"))
        tap("Como se pesar")
        assertSees("marca-passo")
    }

    @Test
    fun `while the weighings are read the page doesn't say that there are none`() {
        kept(losing(0L..45L))
        open()
        val seen = seenOpening(Route.OtherAppMetric("weight"))
        assertTrue("$seen", "Peso" in seen && "Nenhuma medida ainda" !in seen)
        assertSees("80,0 kg")
    }

    // --- who weighed ---

    @Test
    fun `whoever is chosen, the whole page is theirs, also after the phone is turned`() {
        kept(losing(1L..45L) { 27.0 })
        theirs(Triple(0L, 80.3, 25.0), Triple(30L, 85.0, null))
        page()
        assertEquals("the last of all of them", listOf("80,3 kg", "com.gym · hoje, 06:20 · gordura 25,0%"), between("80,3 kg", "30 dias"))
        assertEquals(listOf("com.gym · gordura 25,0%", "Balança Omron · gordura 27,0%"), records().take(2).map { it.last() })
        tap("Balança Omron")
        assertEquals("80,1 kg", written().first { it.endsWith(" kg") })
        assertEquals("the name is over them already", listOf("Ontem, 07:10", "80,1 kg", "gordura 27,0%"), records().first())
        tap("90 dias")
        rotate()
        assertSees("45 de 90 dias com registros")
        assertEquals("80,1 kg", written().first { it.endsWith(" kg") })
        tap(gym)
        assertEquals(listOf("80,5 kg", "Caiu", "−4,5 kg desde ${since(30)} · cerca de 1,1 kg por semana"), said().take(3))
        assertEquals(listOf(listOf("Hoje, 06:20", "80,3 kg", "gordura 25,0%"), listOf(day(30) + ", 06:20", "85,0 kg")), records())
    }

    /** A trend over two scales that disagree would change with the weight standing still. */
    @Test
    fun `where all are together the page says what two scales can do to a trend`() {
        kept(losing(1L..45L))
        theirs(Triple(0L, 80.3, null))
        page()
        tap("Como é calculado")
        assertSees("Duas balanças podem não marcar o mesmo.")
        tap("Balança Omron")
        assertGone("Duas balanças")
        assertSees("O que os seus aparelhos mediram fica separado aqui.")
    }

    /** Between two apps, which may have the same weighings a little apart, nobody chooses for the person. */
    @Test
    fun `other apps alone are one at a time`() {
        theirs(Triple(1L, 80.0, null), Triple(2L, 80.2, null))
        store.putExternal(moment(1, "11:00").atZone(ZoneId.systemDefault()).toEpochSecond().let { listOf(ExternalRow("o", "weight", it, it, null, 81.0, app = "com.scale")) }, 1)
        page()
        assertGone("Todos juntos")
        assertEquals(2, records().size)
        tap("com.scale")
        assertEquals("81,0 kg", written().first { it.endsWith(" kg") })
        tap("Como é calculado")
        assertSees("Os números vêm de um app por vez.")
    }

    // --- the same number everywhere ---

    @Test
    fun `the last weighing is the weight of Hoje`() {
        open(height = 9_000)
        kept(losing(0L..45L))
        assertUnder("Último peso", "80,0 kg")
        tap("Último peso")
        assertEquals(listOf("80,0 kg", "Balança Omron · hoje, 07:10"), between("80,0 kg", "30 dias"))
    }

    /** The clock of the scale is set by hand. */
    @Test
    fun `what a scale says it weighed tomorrow is in the chart as well`() {
        kept(losing(0L..45L) + weighed(-1, 79.9, 26.9, time = "05:00"))
        page()
        assertEquals(listOf("79,9 kg", "Balança Omron · amanhã, 05:00 · gordura 26,9%"), between("79,9 kg", "30 dias"))
        assertEquals("${day(-1)} · 79,9 kg · tendência 80,8 kg", tips("Peso").last())
    }

    private companion object {
        val AXIS = Regex("""\d+(,\d)?""")
        val FIGURE = Regex("""\d+,\d( kg|%)""")
        val WHEN = Regex(""", \d\d:\d\d$""")
    }
}
