package club.touchtech.openmemeband.ui

import android.provider.Settings
import club.touchtech.openmemeband.ui.today.dateRange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The blood pressure as the doctor gets it. The Brazilian guideline of 2023 says what such a report has to tell: the average of all, of each day, of the mornings and
 * of the evenings, on how many days, and each reading with its hour. What that means is for the doctor to say.
 */
class PressureReportTest : RealPressure() {
    private val limit = "Pelas diretrizes brasileiras de 2023 e 2025, a média em casa é alta a partir de 130/80. A de 2023 pede pelo menos 14 medidas em 4 dias com manhã e " +
        "noite, 15 em 5 dias ou 18 em 6 dias. Quem avalia é o médico."
    private val four = "Média 124/79 mmHg, de 4 medidas: 07:10 126/80, pulso 60 · 07:12 126/80, pulso 60 · 19:10 122/78, pulso 64 · 19:12 122/78, pulso 64"

    /** As it is read before it is shared, asked for on the page of the pressure. */
    private fun report(): String {
        tap("Relatório em PDF")
        return reviewed()
    }

    private fun reviewed(): String {
        tap("Revisar relatório")
        return reviewedReport()
    }

    /** From the one to the other of these days, as the page and the sheet write it: "19 – 25 dez.". */
    private fun range(first: Long, last: Long) =
        plain(LocalDate.now().let { app.resources.dateRange(it.minusDays(first), it.minusDays(last), it, portuguese) })

    /** The lines under that title, up to the next part. */
    private fun part(report: String, title: String = "Pressão arterial") = report.substringAfter("\n$title\n", "no $title in $report").substringBefore("\n\n").lines()

    @Test
    fun `it has the averages and every reading, day by day, and leaves the verdict to the doctor`() {
        kept(days(1L..5L, morning = 126 to 80, evening = 122 to 78))
        page()
        assertEquals(
            listOf(
                "Health-Traxk | Relatório de saúde", "Período: ${date(7)} a ${date(1)}",
                "Pode faltar algum registro, e um dia sem registro não diz por quê. Isto não é um diagnóstico.",
                "", "Pressão arterial",
                "Média: 124/79 mmHg, de 20 medidas em 5 dias",
                "Manhã: 126/80 mmHg, de 10 medidas, das 04:00 às 12:00",
                "Noite: 122/78 mmHg, de 10 medidas, a partir das 17:00",
                "Pulso: 62 bpm",
                "Dias com manhã e noite: 5 de 5",
                "Medido com: Omron HEM-6232T, de punho",
            ) + (5L downTo 1L).map { "${date(it)}: $four" } + limit,
            report().lines(),
        )
    }

    /** The same average as on the page, also when nothing was measured lately. */
    @Test
    fun `seven days are those of the page's average, and longer ones end with the last reading too`() {
        kept(days(3L..4L, morning = 126 to 80, evening = 122 to 78) + taken(9, "07:10", 140, 90) + taken(10, "07:10", 142, 92) + taken(32, "07:10", 142, 92) + taken(33, "07:10", 158, 92))
        page()
        assertSees("9 medidas em 3 dias")
        tap("Relatório em PDF")
        assertSees("Relatório da pressão em PDF")
        assertSees("Escolha o período e revise o texto antes de compartilhar.")
        assertSees(range(9, 3))
        assertEquals("Média: 126/80 mmHg, de 9 medidas em 3 dias", part(reviewed()).first())
        tap("Editar")
        tap("30 dias")
        assertSees(range(32, 3))
        assertEquals("Média: 129/82 mmHg, de 11 medidas em 5 dias", part(reviewed()).first())
        tap("Editar")
        tap("90 dias")
        assertSees(range(92, 3))
        val all = part(reviewed())
        assertEquals("Média: 131/83 mmHg, de 12 medidas em 6 dias", all.first())
        assertEquals("${date(33)}: 07:10 158/92, pulso 62", all.first { it.startsWith(date(33)) })
    }

    /** The page has a year of readings at hand, and ninety days that ended almost a year ago began before it. */
    @Test
    fun `a report that ends long ago goes back as far as it says`() {
        kept(days(340L..340L, morning = 126 to 80, evening = 122 to 78) + taken(420, "07:10", 140, 90))
        page()
        tap("Relatório em PDF")
        tap("90 dias")
        assertSees(range(429, 340))
        assertEquals("Média: 127/81 mmHg, de 5 medidas em 2 dias", part(reviewed()).first())
    }

    /** The first and the last day of the report are those of the clock that was on the wall there, also where the phone's was still in the day before or already in the next. */
    @Test
    fun `what was measured on a trip has the hour and the day of that place`() {
        fun away(hours: Int) = ZoneOffset.ofTotalSeconds(ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds + hours * 3600)
        kept(listOf(taken(7, "04:30", 121, 78)), away(5))
        kept(listOf(taken(0, "03:30", 125, 80)), away(-5))
        page()
        val report = report()
        assertEquals("Período: ${date(7)} a ${date(1)}", report.lines()[1])
        assertEquals(listOf("${date(7)}: 04:30 121/78, pulso 62", "${date(1)}: 03:30 125/80, pulso 62"), part(report).filter { ", pulso" in it })
    }

    @Test
    fun `what stays out of the averages is still in its day, with the reason`() {
        kept(
            taken(1, "07:10", 121, 78), taken(1, "07:12", 178, 104, moved = true), taken(1, "07:14", 123, 80, irregular = true), taken(1, "19:10", 140, 131),
            taken(1, "19:12", 125, 82), taken(2, "07:10", 180, 105, moved = true, irregular = true),
        )
        page()
        val lines = part(report())
        assertEquals("Média: 123/80 mmHg, de 3 medidas em 1 dia", lines.first())
        assertEquals("Dias com manhã e noite: 1 de 1", lines[4])
        assertEquals(
            listOf(
                "${date(2)}: 07:10 180/105, pulso 62, batimentos irregulares, com aviso do medidor, fora da média",
                "${date(1)}: Média 123/80 mmHg, de 3 medidas: 07:10 121/78, pulso 62 · 07:12 178/104, pulso 62, com aviso do medidor, fora da média · " +
                    "07:14 123/80, pulso 62, batimentos irregulares · 19:10 140/131, pulso 62, números improváveis, fora da média · 19:12 125/82, pulso 62",
                "2 medidas ficaram de fora: o medidor avisou que elas não foram bem feitas.",
                "1 medida ficou de fora: os números dela são improváveis.",
                limit,
            ),
            lines.drop(6),
        )
    }

    @Test
    fun `a reading before four in the morning is in the day before, and the report says so`() {
        kept(taken(1, "07:10", 121, 78), taken(0, "00:30", 125, 80))
        page()
        val lines = part(report())
        assertEquals("Noite: 125/80 mmHg, de 1 medida, a partir das 17:00", lines[2])
        assertEquals(
            listOf("${date(1)}: Média 123/79 mmHg, de 2 medidas: 07:10 121/78, pulso 62 · 00:30 125/80, pulso 62", "O que foi medido antes das 04:00 conta no dia anterior.", limit),
            lines.drop(6),
        )
    }

    @Test
    fun `a single reading makes no average, and none that counts makes the report say so`() {
        kept(taken(1, "07:10", 121, 78))
        page()
        val with = "Medido com: Omron HEM-6232T, de punho"
        assertEquals(listOf(with, "${date(1)}: 07:10 121/78, pulso 62"), part(report()))
        dropScreen()
        store.writableDatabase.delete("pressure_readings", null, null)
        kept(taken(1, "07:10", 121, 78, moved = true))
        page()
        assertEquals(
            listOf(
                "Nenhuma medida deste período conta para a média.", with, "${date(1)}: 07:10 121/78, pulso 62, com aviso do medidor, fora da média",
                "1 medida ficou de fora: o medidor avisou que ela não foi bem feita.",
            ),
            part(report()),
        )
    }

    @Test
    fun `it is of whoever is chosen on the page`() {
        kept(days(2L..3L, morning = 126 to 80, evening = 122 to 78))
        theirs(Triple(moment(1, "10:00"), 145, 91), Triple(moment(2, "10:00"), 143, 89))
        page()
        val together = part(report())
        assertEquals("Média: 128/81 mmHg, de 10 medidas em 3 dias", together.first())
        assertEquals("Medido com: Omron HEM-6232T, de punho · com.clinic", together[5])
        tap("Editar")
        tap("Alça do painel")
        assertClosed()
        tap(clinic)
        assertEquals(
            listOf(
                "Média: 144/90 mmHg, de 2 medidas em 2 dias", "Manhã: 144/90 mmHg, de 2 medidas, das 04:00 às 12:00", "Dias com manhã e noite: 0 de 2", "Medido com: com.clinic",
                "${date(2)}: 10:00 143/89", "${date(1)}: 10:00 145/91", limit,
            ),
            part(report()),
        )
    }

    // --- the report of everything ---

    @Test
    fun `the report of everything has the pressure when it is asked for, up to today`() {
        kept(days(1L..2L, morning = 126 to 80, evening = 122 to 78) + taken(7, "07:10", 158, 92))
        open(height = 9_000)
        tap("Todas")
        tap("Relatório de saúde em PDF")
        assertSees("Escolha o período e as seções e revise o texto antes de compartilhar.")
        assertGone("Se você toma remédio para a pressão")
        assertGone("90 dias")
        assertFalse("mmHg" in reviewed())
        tap("Editar")
        tap("Pressão arterial")
        assertSees("Se você toma remédio para a pressão, escreva qual e a que horas. O médico precisa saber.")
        val report = reviewed()
        assertEquals("Período: ${date(6)} a ${date(0)}", report.lines()[1])
        assertEquals(listOf("Sono", "Treinos", "Pressão arterial"), report.split("\n\n").drop(1).map { it.lines().first() })
        assertEquals("Média: 124/79 mmHg, de 8 medidas em 2 dias", part(report).first())
        assertEquals("and nothing of the day before the first", listOf(date(2), date(1)).map { "$it: $four" }, part(report).filter { ", pulso" in it })
    }

    @Test
    fun `it can be of the pressure alone, also where nothing was measured`() {
        open(height = 9_000)
        tap("Todas")
        tap("Relatório de saúde em PDF")
        listOf("Sono", "Treinos", "Pressão arterial").forEach(::tap)
        assertEquals(listOf("Nenhuma medida da pressão neste período."), part(reviewed()))
    }

    /** The sentence on naps was said over the whole report, also where there was no sleep in it. */
    @Test
    fun `what is said of the nights is said under them`() {
        open(height = 9_000)
        tap("Todas")
        tap("Relatório de saúde em PDF")
        val report = reviewed()
        val naps = "Cada dia mostra o sono mais longo que terminou nele, sem os cochilos."
        assertEquals(naps, part(report, "Sono").last())
        assertEquals(1, report.lines().count { "cochilos" in it })
    }

    // --- the sheet ---

    @Test
    fun `it stays open when the phone is turned, and what it says is never written out`() {
        kept(days(1L..2L, morning = 126 to 80, evening = 122 to 78))
        page()
        tap("Relatório em PDF")
        tap("30 dias")
        val report = reviewed()
        assertFalse("124/79" in savedState())
        rotate()
        assertEquals(report, reviewedReport())
        tap("Editar")
        assertSees("Relatório da pressão em PDF")
        assertSees(range(30, 1))
        assertGone("Leituras diárias")
        assertEquals(report, reviewed())
    }

    @Test
    fun `the medicine that the doctor asks about goes with it`() {
        kept(days(1L..2L, morning = 126 to 80, evening = 122 to 78))
        page()
        tap("Relatório em PDF")
        assertSees("Se você toma remédio para a pressão, escreva qual e a que horas. O médico precisa saber.")
        type("Observações (opcional)", "Losartana 50 mg às 8h")
        assertEquals(listOf("Losartana 50 mg às 8h"), part(reviewed(), "Contexto informado pela pessoa"))
    }

    @Test
    fun `in English the hours are those that the phone writes`() {
        kept(days(1L..1L, morning = 126 to 80, evening = 122 to 78))
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        try {
            page("en-rUS")
            tap("PDF report")
            tap("Review report")
            assertSees("Average: 124/79 mmHg, from 4 measurements on 1 day")
            assertSees("Morning: 126/80 mmHg, from 2 measurements, 4:00 AM to 12:00 PM")
            assertSees("Evening: 122/78 mmHg, from 2 measurements, 5:00 PM onward")
            assertSees("Measured with: Omron HEM-6232T, a wrist monitor")
            assertSees(
                "${date(1, Locale.US)}: Average 124/79 mmHg, from 4 measurements: 7:10 AM 126/80, pulse 60 · 7:12 AM 126/80, pulse 60 · 7:10 PM 122/78, pulse 64 · " +
                    "7:12 PM 122/78, pulse 64",
            )
        } finally {
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        }
    }
}
