package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.dayName
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page of the blood pressure: the last reading, the average of its week held against the limit of the guidelines, a chart and the readings themselves. */
class PressureAtHomeTest : RealPressure() {
    /** From one text of the page to another, without the last. */
    private fun between(first: String, last: String): List<String> {
        assertSees(first)
        return written().dropWhile { it != first }.takeWhile { it != last }
    }

    private fun average() = between("Média em casa", "30 dias")
    private fun records() = between("Registros", "Como medir em casa").drop(1)

    private fun span(from: Long, to: Long) = LocalDate.now().let { plain(app.resources.dateRange(it.minusDays(from), it.minusDays(to), it, portuguese)) }
    private fun day(back: Long) = LocalDate.now().let { plain(activity.resources.dayName(it.minusDays(back), inside = false, it, portuguese)) }
    private fun away(hours: Int) = ZoneOffset.ofTotalSeconds(ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds + hours * 3600)

    /** What stands under a chart that goes from the first to the last of these days. */
    private fun dates(vararg back: Long) = LocalDate.now().let { today ->
        back.map { today.minusDays(it) }.map { plain((if (it.year == today.year) ShortDate.DAY else ShortDate.YEAR).format(portuguese).format(it)) }
    }

    private fun under(chart: String, count: Int) = between(chart, "Média").takeWhile { !it.startsWith("Cada traço vai") }.takeLast(count)

    // --- the average ---

    @Test
    fun `the readings of a week are told as one average, held against the limit`() {
        kept(days(1L..5L, morning = 126 to 80, evening = 122 to 78))
        page()
        assertEquals(
            listOf(
                "Média em casa", span(7, 1), "124/79 mmHg", "Normal", "20 medidas em 5 dias", "Em casa, a média normal fica abaixo de 130/80.",
                "Manhã", "126/80 mmHg", "10 medidas", "Noite", "122/78 mmHg", "10 medidas", "Pulso", "62 bpm", "Relatório em PDF",
            ),
            average(),
        )
    }

    @Test
    fun `one of the two numbers at the limit is enough for a high average`() {
        kept(days(1L..4L, morning = 126 to 82, evening = 122 to 78))
        page()
        assertEquals(
            listOf(
                "124/80 mmHg", "Alta", "16 medidas em 4 dias",
                "Em casa, a média é alta a partir de 130 no primeiro número ou de 80 no segundo. Mostre estas medidas ao seu médico.",
            ),
            average().drop(2).take(4),
        )
    }

    @Test
    fun `with too few readings the page says how it looks so far, and only what is missing`() {
        kept(days(1L..3L, morning = 126 to 78, evening = 122 to 76))
        page()
        assertEquals(
            listOf(
                "124/77 mmHg", "12 medidas em 3 dias", "Por enquanto a média está abaixo do limite de 130/80. Faltam medidas para dizer se ela é mesmo normal.",
                "Medidas", "12 de 14", "Dias com manhã e noite", "3 de 4", "Manhã",
            ),
            average().drop(2).take(8),
        )
        kept(taken(4, "07:10", 190, 100), taken(4, "07:12", 192, 100))
        assertSees("14 medidas em 4 dias")
        assertEquals(
            listOf(
                "134/80 mmHg", "14 medidas em 4 dias", "Por enquanto a média está no limite de 130/80 ou acima dele. Faltam medidas para dizer se ela é mesmo alta.",
                "Dias com manhã e noite", "3 de 4", "Manhã",
            ),
            average().drop(2).take(6),
        )
        kept(taken(4, "19:10", 122, 76))
        assertSees("Alta")
        assertGone("Dias com manhã e noite")
    }

    /** The guideline has one number for each of its plans: 14 readings are enough for four days, and not for five. */
    @Test
    fun `each day more with a morning and an evening asks for more readings`() {
        kept((1L..5L).flatMap { listOf(taken(it, "07:10", 126, 78), taken(it, "19:10", 122, 76)) } + listOf("07:12", "07:14", "07:16", "07:18").map { taken(1, it, 126, 78) })
        page()
        assertEquals(listOf("Medidas", "14 de 15", "Manhã"), average().dropWhile { it != "Medidas" }.take(3))
        kept(taken(1, "07:20", 126, 78))
        assertSees("Normal")
        assertGone("Medidas")
    }

    @Test
    fun `a single reading makes no average, in the week or over the month`() {
        kept(taken(1, "07:10", 121, 78))
        page()
        assertEquals(listOf("Uma medida sozinha não faz média. Meça por alguns dias, de manhã e à noite.", "Relatório em PDF"), average().drop(2))
        assertEquals("at the top and in its row", 2, written().count { it == "121/78 mmHg" })
        assertGone("Alta")
        assertGone("Normal")
    }

    @Test
    fun `what was badly taken, or has unlikely numbers, stays out of the average and says so`() {
        kept(
            taken(1, "07:10", 121, 78), taken(1, "07:12", 178, 104, moved = true), taken(1, "07:14", 123, 80, irregular = true), taken(1, "19:10", 140, 131),
            taken(1, "19:12", 125, 82),
        )
        page()
        val card = average()
        assertEquals(listOf("123/80 mmHg", "3 medidas em 1 dia"), card.drop(2).take(2))
        assertEquals(
            listOf("1 medida ficou de fora: o medidor avisou que ela não foi bem feita.", "1 medida ficou de fora: os números dela são improváveis."),
            card.filter { "de fora" in it },
        )
        assertEquals(
            listOf(
                "125/82 mmHg", "pulso 62",
                "140/131 mmHg", "pulso 62 · números improváveis · fora da média",
                "123/80 mmHg", "pulso 62 · batimentos irregulares",
                "178/104 mmHg", "pulso 62 · com aviso do medidor · fora da média",
                "121/78 mmHg", "pulso 62",
            ),
            records().filter { "mmHg" in it || "pulso" in it }.chunked(2).flatMap { it.sortedBy { text -> "pulso" in text } },
        )
        assertEquals("the chart has only what counts", listOf("${day(1)} · 123/80 mmHg"), tips("Pressão arterial"))
        assertSees("Medidor de pressão Omron · ontem, 19:12 · pulso 62")
        dropScreen()
        kept(taken(0, "07:10", 130, 84, moved = true))
        page()
        assertSees("Medidor de pressão Omron · hoje, 07:10 · pulso 62 · com aviso do medidor · fora da média")
    }

    @Test
    fun `where none of them counts there is no average and no chart`() {
        kept(taken(1, "07:10", 121, 78, moved = true), taken(1, "07:12", 123, 80, moved = true))
        page()
        assertEquals(
            listOf("Nenhuma medida deste período conta para a média.", "2 medidas ficaram de fora: o medidor avisou que elas não foram bem feitas.", "Relatório em PDF"),
            average().drop(2),
        )
        assertEquals(listOf("30 dias", "90 dias", "1 ano", "Nenhuma medida deste período conta para a média."), between("30 dias", "Registros"))
        assertEquals(2, records().count { it.endsWith(" mmHg") })
    }

    /** Whoever measures before going to sleep, past midnight, is still in the evening of the day before. */
    @Test
    fun `what was measured before four in the morning counts for the day before`() {
        kept(taken(1, "07:10", 121, 78), taken(0, "00:30", 125, 80))
        page()
        assertEquals(span(7, 1), average()[1])
        assertEquals("2 medidas em 1 dia", average()[3])
        assertEquals("1 de 4", under("Dias com manhã e noite"))
        assertEquals(listOf("${day(1)} · 123/79 mmHg"), tips("Pressão arterial"))
        assertSees("1 de 30 dias com registros")
    }

    // --- a very high one ---

    @Test
    fun `a very high pressure asks to measure again, until a later one is lower`() {
        kept(taken(1, "07:10", 178, 111))
        page()
        assertSees("Pressão muito alta")
        assertSees("Descanse 30 minutos num lugar calmo e meça de novo.")
        paired(monitor)
        monitor.press(0, today("07:40"), 150, 96, 70)
        assertNull(read(monitor))
        assertGone("Pressão muito alta")
        monitor.press(0, today("07:50"), 180, 96, 70)
        assertNull(read(monitor))
        assertSees("Pressão muito alta")
    }

    // --- the chart ---

    @Test
    fun `the chart has the average of each day beside the limits, and of each week in a year`() {
        kept(days(1L..2L, morning = 126 to 80, evening = 122 to 78) + taken(40, "07:10", 131, 84) + taken(100, "07:10", 141, 91) + taken(101, "07:10", 143, 93))
        page()
        assertEquals(listOf(day(2), day(1)).map { "$it · 124/79 mmHg" }, tips("Pressão arterial"))
        assertEquals(
            listOf("Média", "124/79 mmHg", "Primeiro número", "122 a 126", "Segundo número", "78 a 80", "2 de 30 dias com registros"),
            between("Média", "Registros"),
        )
        assertSees("Média de cada dia")
        assertSees("limite de 130")
        assertSees("limite de 80")
        assertEquals("also where the first of its days are empty", dates(29, 14, 0), under("Média de cada dia", 3))
        assertEquals(8, records().count { it.endsWith(" mmHg") })
        tap("90 dias")
        assertEquals(listOf("${day(40)} · 131/84 mmHg", "${day(2)} · 124/79 mmHg", "${day(1)} · 124/79 mmHg"), tips("Pressão arterial"))
        assertSees("3 de 90 dias com registros")
        tap("1 ano")
        assertSees("Média de cada semana")
        assertGone("Média de cada dia")
        assertGone("dias com registros")
        assertEquals(dates(363, 181, 0), under("Média de cada semana", 3))
        // Weeks that end today: the 14th back begins 104 days ago and ends 98 days ago.
        assertEquals(listOf("${span(104, 98)} · 142/92 mmHg", "${span(41, 35)} · 131/84 mmHg", "${span(6, 0)} · 124/79 mmHg"), tips("Pressão arterial"))
        assertEquals("122 a 143", under("Primeiro número"))
        assertEquals("78 a 93", under("Segundo número"))
        assertEquals(11, records().count { it.endsWith(" mmHg") })
    }

    /** The words of the page say the numbers; only the drawing says where they stand beside the limits. */
    @Test
    fun `each stroke goes from the lower number to the upper one, and the lines stand at the limits`() {
        kept(taken(3, "07:10", 150, 90), taken(2, "07:10", 120, 70))
        page()
        val drawn = picture("Pressão arterial")
        // With a tenth of what lies between the highest and the lowest number over the one and under the other.
        fun row(value: Int) = (drawn.height * (158 - value) / 96f).toInt()
        fun Bitmap.at(back: Int, value: Int) = getPixel((width * (29.5f - back) / 30).toInt(), row(value))
        val empty = drawn.at(3, 156)
        fun reach(back: Int) = (64..156).filter { it !in 128..132 && it !in 78..82 && drawn.at(back, it) != empty }.let { it.first() to it.last() }
        assertEquals("the first number down to the second", 90 to 150, reach(3).let { (low, high) -> (low + 1) to (high - 1) })
        assertEquals(70 to 120, reach(2).let { (low, high) -> (low + 1) to (high - 1) })
        // The first ten days have no stroke.
        fun dashes(value: Int) = (0 until drawn.width / 3).count { drawn.getPixel(it, row(value)) != empty }
        val lines = (64..156).filter { dashes(it) > 0 }
        assertEquals("$lines", listOf(80, 130), listOf(lines.first { it > 70 }, lines.last()))
        assertTrue("$lines", lines.all { it in 79..81 || it in 129..131 })
        assertTrue("dashed: ${dashes(130)} of ${drawn.width / 3}", dashes(130) in drawn.width / 6..drawn.width / 4)
        val top = chart("Pressão arterial").boundsInRoot.top
        for (limit in listOf(130, 80)) {
            val number = nodes().single { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("limite de $limit") }.boundsInRoot
            assertEquals("the $limit beside its line", row(limit).toFloat(), number.center.y - top, 2f)
        }
    }

    @Test
    fun `both lines show, also where every reading is below them or above`() {
        kept(taken(3, "07:10", 112, 70), taken(2, "07:10", 118, 74))
        theirs(Triple(moment(1, "10:00"), 150, 92))
        page()
        for ((who, ends) in listOf("Medidor de pressão Omron" to (70 to 130), clinic to (80 to 150))) {
            tap(who)
            val (low, high) = ends
            val room = (high - low) / 10f
            val drawn = picture("Pressão arterial")
            val top = chart("Pressão arterial").boundsInRoot.top
            for (limit in listOf(130, 80)) {
                val line = drawn.height * (high + room - limit) / (high - low + 2 * room)
                val number = nodes().single { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("limite de $limit") }.boundsInRoot
                assertEquals("$who: the $limit beside its line", line, number.center.y - top, 2f)
                // The first ten days have no stroke, and the corner has nothing at all.
                assertTrue("$who: the line at $limit", (0 until drawn.width / 3).any { drawn.getPixel(it, line.toInt()) != drawn.getPixel(0, 0) })
            }
        }
    }

    @Test
    fun `the days of a reach are as many as it says`() {
        kept(taken(29, "07:10", 121, 78), taken(30, "07:10", 131, 84))
        page()
        assertEquals(listOf("121/78 mmHg"), records().filter { it.endsWith(" mmHg") })
        assertEquals(1, tips("Pressão arterial").size)
        tap("90 dias")
        assertEquals(listOf("121/78 mmHg", "131/84 mmHg"), records().filter { it.endsWith(" mmHg") })
        assertEquals(2, tips("Pressão arterial").size)
    }

    /** The later of the two was taken where it was still the day before. */
    @Test
    fun `where a reach begins each reading is in it by the day of its own place`() {
        kept(listOf(taken(29, "05:00", 121, 78)), away(5))
        kept(listOf(taken(30, "23:00", 131, 84)), away(-5))
        page()
        assertEquals(listOf("121/78 mmHg"), records().filter { it.endsWith(" mmHg") })
        tap("90 dias")
        assertEquals(listOf("131/84 mmHg", "121/78 mmHg"), records().filter { it.endsWith(" mmHg") })
    }

    @Test
    fun `a long list grows as it is asked to, and no more than there is`() {
        kept(days(1L..9L, morning = 126 to 80, evening = 122 to 78))
        page()
        assertEquals(30, records().count { it.endsWith(" mmHg") })
        tap("Mostrar mais")
        assertEquals(36, records().count { it.endsWith(" mmHg") })
        assertGone("Mostrar mais")
    }

    @Test
    fun `readings of long ago keep their average, and the page says that nothing was measured lately`() {
        kept(days(200L..203L, morning = 126 to 80, evening = 122 to 78))
        page()
        assertEquals(listOf(span(206, 200), "124/79 mmHg", "Normal"), average().drop(1).take(3))
        assertSees("Nada gravado neste período.")
        assertGone("Registros")
        tap("1 ano")
        assertGone("Nada gravado neste período.")
        assertEquals(16, records().count { it.endsWith(" mmHg") })
    }

    @Test
    fun `an average of more than a year ago is still there`() {
        kept(days(500L..503L, morning = 126 to 80, evening = 122 to 78))
        page()
        assertEquals(listOf(span(506, 500), "124/79 mmHg", "Normal", "16 medidas em 4 dias"), average().drop(1).take(4))
        tap("1 ano")
        assertSees("Nada gravado neste período.")
    }

    // --- who measured ---

    @Test
    fun `whoever is chosen, the whole page is theirs, also after the phone is turned`() {
        kept(days(2L..5L, morning = 126 to 80, evening = 122 to 78))
        theirs(Triple(moment(1, "10:00"), 185, 95), Triple(moment(3, "10:00"), 145, 91))
        page()
        assertEquals("the last of all of them", "185/95 mmHg", written().first { it.endsWith(" mmHg") })
        assertEquals(listOf(span(7, 1), "129/81 mmHg", "Alta", "18 medidas em 5 dias"), average().drop(1).take(4))
        assertSees("Pressão muito alta")
        assertEquals(listOf(2, 16), listOf(clinic, "Medidor de pressão Omron · pulso").map { who -> records().count { it.startsWith(who) } })
        tap("Medidor de pressão Omron")
        assertGone("Pressão muito alta")
        assertEquals(listOf(span(8, 2), "124/79 mmHg", "Normal", "16 medidas em 4 dias"), average().drop(1).take(4))
        assertEquals("122/78 mmHg", written().first { it.endsWith(" mmHg") })
        assertEquals(16, records().count { it.endsWith(" mmHg") })
        assertEquals("the name is over them already", 0, records().count { "Omron" in it })
        tap("90 dias")
        rotate()
        assertSees("4 de 90 dias com registros")
        assertEquals("122/78 mmHg", written().first { it.endsWith(" mmHg") })
        tap(clinic)
        assertEquals(listOf(span(7, 1), "165/93 mmHg", "2 medidas em 2 dias"), average().drop(1).take(3))
        assertGone("Pulso")
        assertEquals(2, records().count { it.endsWith(" mmHg") })
    }

    /** A year of them is loaded, and a week more for the average of whoever measured last at its start. */
    @Test
    fun `an app that measured last almost a year ago has its whole average, and one of before that isn't offered`() {
        kept(days(1L..4L, morning = 126 to 80, evening = 122 to 78))
        theirs(Triple(moment(362, "10:00"), 141, 91), Triple(moment(366, "10:00"), 131, 81))
        store.putExternal(moment(366, "11:00").atZone(ZoneId.systemDefault()).toEpochSecond().let { listOf(ExternalRow("o", "pressure", it, it, null, 151.0, 95.0, app = "com.old")) }, 1)
        page()
        tap(clinic)
        assertEquals(listOf(span(368, 362), "136/86 mmHg", "2 medidas em 2 dias"), average().drop(1).take(3))
        assertGone("com.old")
    }

    /** Between two apps, which may have the same readings a little apart, nobody chooses for the person. */
    @Test
    fun `other apps alone are one at a time`() {
        theirs(Triple(moment(1, "10:00"), 145, 91), Triple(moment(2, "10:00"), 143, 89))
        store.putExternal(moment(1, "11:00").atZone(ZoneId.systemDefault()).toEpochSecond().let { listOf(ExternalRow("o", "pressure", it, it, null, 121.0, 78.0, app = "com.cuff")) }, 1)
        page()
        assertGone("Todos juntos")
        assertEquals(listOf(clinic, "com.cuff"), between(clinic, "145/91 mmHg"))
        assertEquals(2, records().count { it.endsWith(" mmHg") })
        tap("com.cuff")
        assertEquals("121/78 mmHg", written().first { it.endsWith(" mmHg") })
        tap("Como é calculado")
        assertSees("Os números vêm de um app por vez.")
    }

    @Test
    fun `where one alone measured there is nobody to choose`() {
        kept(taken(1, "07:10", 121, 78))
        page()
        assertEquals("only beside the number", 1, written().count { "Medidor de pressão Omron" in it })
    }

    // --- when ---

    /** The last one may count for an earlier day than the one before it: at nine in the morning here it is still night five hours to the west. */
    @Test
    fun `the week ends with the last day of all, wherever the last reading was taken`() {
        kept(taken(0, "08:00", 121, 78))
        kept(listOf(taken(0, "03:30", 125, 80)), away(-5))
        page()
        assertEquals("125/80 mmHg", written().first { it.endsWith(" mmHg") })
        assertEquals(listOf(span(6, 0), "123/79 mmHg", "2 medidas em 2 dias"), average().drop(1).take(3))
        assertEquals(listOf("${day(1)} · 125/80 mmHg", "${day(0)} · 121/78 mmHg"), tips("Pressão arterial"))
    }

    /** The clock of the monitor is set by hand. */
    @Test
    fun `what a monitor says it measured tomorrow is in the chart as well`() {
        kept(taken(1, "07:10", 121, 78), taken(-1, "05:00", 125, 80))
        page()
        assertEquals("125/80 mmHg", written().first { it.endsWith(" mmHg") })
        assertEquals(listOf(span(5, -1), "123/79 mmHg", "2 medidas em 2 dias"), average().drop(1).take(3))
        assertEquals(listOf("${day(1)} · 121/78 mmHg", "${day(-1)} · 125/80 mmHg"), tips("Pressão arterial"))
    }

    /** Whoever comes home from a trip finds each reading at the hour that the clock on the wall had there. */
    @Test
    fun `a reading keeps the hour and the day of the place where it was taken`() {
        // Five hours behind this phone, where ten in the evening was three in the morning of today.
        val there = away(-5)
        kept(listOf(taken(1, "22:00", 121, 78), taken(1, "22:02", 125, 80)), there)
        val weighed = moment(1, "22:05").toEpochSecond(there)
        store.putExternal(listOf(ExternalRow("w", "weight", weighed, weighed, there.totalSeconds, 80.4, app = clinic)), 1)
        open(height = 9_000)
        assertSees("Medidor de pressão Omron · ontem")
        tap("Pressão arterial")
        assertEquals(listOf("Ontem, 22:02", "Ontem, 22:00"), records().filter { ":" in it })
        assertSees("Medidor de pressão Omron · ontem, 22:02 · pulso 62")
        assertEquals(listOf("Noite", "123/79 mmHg", "2 medidas"), average().dropWhile { it != "Noite" }.take(3))
        assertEquals(listOf("${day(1)} · 123/79 mmHg"), tips("Pressão arterial"))
        go(Route.OtherAppMetric("weight"))
        assertSees("$clinic · ontem, 22:05")
        assertEquals("the hour is in its row too", 2, written().count { "ontem, 22:05" in it.lowercase() })
        assertEquals(listOf("${day(1)} · 80,4 kg"), tips("Peso"))
    }

    // --- the words ---

    @Test
    fun `a page without any reading says so, and how to measure`() {
        page()
        assertSees("Nenhuma medida ainda")
        assertGone("Média em casa")
        tap("Como medir em casa")
        assertSees("Por 4 a 6 dias seguidos, meça três vezes de manhã e três do fim da tarde em diante, com 1 ou 2 minutos entre uma e outra.")
    }

    @Test
    fun `the page tells how to measure and how the average is made, at the hours that the phone writes`() {
        kept(taken(1, "07:10", 121, 78))
        page()
        tap("Como medir em casa")
        assertSees("Costas apoiadas na cadeira")
        tap("Como é calculado")
        assertSees("A manhã vai das 04:00 às 12:00, e a noite começa às 17:00.")
        assertSees("O limite é o das diretrizes brasileiras de 2023 e 2025.")
        assertSees("pelo menos 14 medidas em 4 dias com manhã e noite, 15 em 5 dias ou 18 em 6 dias")
        assertSees("Isto não é um diagnóstico.")
        dropScreen()
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        try {
            page("en-rUS")
            tap("How this is worked out")
            assertSees("The morning goes from 4:00 AM to 12:00 PM, and the evening begins at 5:00 PM.")
        } finally {
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        }
    }
}
