package club.touchtech.openmemeband.ui

import android.provider.Settings
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.fullDate
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The page of the blood pressure: the last reading, the average of its week held against the limit of the guidelines, a chart and the readings themselves. */
class PressureAtHomeTest : RealOmron() {
    private val portuguese = Locale.forLanguageTag("pt-BR")
    private val clinic = "com.clinic"

    private fun moment(back: Long, time: String): LocalDateTime = today(time).minusDays(back)

    private fun taken(back: Long, time: String, systolic: Int, diastolic: Int, pulse: Int = 62, moved: Boolean = false, irregular: Boolean = false) =
        PressureReading(moment(back, time), systolic, diastolic, pulse, moved, irregular, cuffWell = true, wristWell = true)

    /** Two readings in the morning and two in the evening of each of these days, counted back from today. */
    private fun days(back: LongRange, morning: Pair<Int, Int>, evening: Pair<Int, Int>) = back.flatMap { day ->
        listOf("07:10", "07:12").map { taken(day, it, morning.first, morning.second, pulse = 60) } +
            listOf("19:10", "19:12").map { taken(day, it, evening.first, evening.second, pulse = 64) }
    }

    /** On this phone, as if they had been read from the monitor before, [where] the phone was then. */
    private fun kept(readings: List<PressureReading>, where: ZoneId = ZoneId.systemDefault()) =
        store.putOmron(readings.mapIndexed { i, it -> OmronRecord(i, byteArrayOf(i.toByte()), it) }, OmronOwner("5f1c09aa", 0), where)

    private fun kept(vararg readings: PressureReading) = kept(readings.toList())

    /** As another app wrote them. */
    private fun theirs(vararg readings: Triple<LocalDateTime, Int, Int>) = store.putExternal(
        readings.map { (at, systolic, diastolic) ->
            val second = at.atZone(ZoneId.systemDefault()).toEpochSecond()
            ExternalRow("c$second", "pressure", second, second, null, systolic.toDouble(), diastolic.toDouble(), app = clinic)
        },
        1,
    )

    private fun page(language: String = "pt-rBR") {
        open(language, height = 9_000)
        go(Route.OtherAppMetric("pressure"))
    }

    /** From one text of the page to another, without the last. */
    private fun between(first: String, last: String): List<String> {
        assertSees(first)
        return written().dropWhile { it != first }.takeWhile { it != last }
    }

    private fun average() = between("Média em casa", "30 dias")
    private fun records() = between("Registros", "Como medir em casa").drop(1)

    private fun plain(text: String) = text.replace('\u00a0', ' ')
    private fun span(from: Long, to: Long) = LocalDate.now().let { plain(app.resources.dateRange(it.minusDays(from), it.minusDays(to), it, portuguese)) }
    private fun day(back: Long) = plain(LocalDate.now().minusDays(back).format(ShortDate.DAY.format(portuguese)))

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
                "123/80 mmHg", "pulso 62 · com aviso do medidor",
                "178/104 mmHg", "pulso 62 · com aviso do medidor · fora da média",
                "121/78 mmHg", "pulso 62",
            ),
            records().filter { "mmHg" in it || "pulso" in it }.chunked(2).flatMap { it.sortedBy { text -> "pulso" in text } },
        )
        assertEquals("the chart has only what counts", listOf("${day(1)} · 123/80 mmHg"), tips("Pressão arterial"))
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
        assertEquals(8, records().count { it.endsWith(" mmHg") })
        tap("90 dias")
        assertEquals(listOf("${day(40)} · 131/84 mmHg", "${day(2)} · 124/79 mmHg", "${day(1)} · 124/79 mmHg"), tips("Pressão arterial"))
        assertSees("3 de 90 dias com registros")
        tap("1 ano")
        assertSees("Média de cada semana")
        assertGone("Média de cada dia")
        assertGone("dias com registros")
        // Weeks that end today: the 14th back begins 104 days ago and ends 98 days ago.
        assertEquals(listOf("${span(104, 98)} · 142/92 mmHg", "${span(41, 35)} · 131/84 mmHg", "${span(6, 0)} · 124/79 mmHg"), tips("Pressão arterial"))
        assertEquals("122 a 143", under("Primeiro número"))
        assertEquals("78 a 93", under("Segundo número"))
        assertEquals(11, records().count { it.endsWith(" mmHg") })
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

    // --- when ---

    /** Whoever comes home from a trip finds each reading at the hour that the clock on the wall had there. */
    @Test
    fun `a reading keeps the hour and the day of the place where it was taken`() {
        // Five hours behind this phone, where ten in the evening was three in the morning of today.
        val there = ZoneOffset.ofTotalSeconds(ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds - 5 * 3600)
        kept(listOf(taken(1, "22:00", 121, 78), taken(1, "22:02", 125, 80)), there)
        val weighed = moment(1, "22:05").toEpochSecond(there)
        store.putExternal(listOf(ExternalRow("w", "weight", weighed, weighed, there.totalSeconds, 80.4, app = clinic)), 1)
        val yesterday = plain(LocalDate.now().minusDays(1).format(fullDate(portuguese)))
        open(height = 9_000)
        assertSees("Medidor de pressão Omron · $yesterday")
        tap("Pressão arterial")
        assertEquals(listOf("$yesterday, 22:02", "$yesterday, 22:00"), records().filter { ":" in it })
        assertSees("Medidor de pressão Omron · $yesterday, 22:02 · pulso 62")
        assertEquals(listOf("Noite", "123/79 mmHg", "2 medidas"), average().dropWhile { it != "Noite" }.take(3))
        assertEquals(listOf("${day(1)} · 123/79 mmHg"), tips("Pressão arterial"))
        go(Route.OtherAppMetric("weight"))
        assertSees("$clinic · $yesterday, 22:05")
        assertEquals("the hour is in its row too", 2, written().count { "$yesterday, 22:05" in it })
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
        assertSees("O limite é o das diretrizes brasileiras de 2023 e 2025")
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
