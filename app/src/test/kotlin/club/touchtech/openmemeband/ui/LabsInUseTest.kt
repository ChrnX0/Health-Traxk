package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.LabStore
import club.touchtech.openmemeband.health.LocalRecords
import club.touchtech.openmemeband.health.RecordKind
import club.touchtech.openmemeband.health.RecordTime
import club.touchtech.openmemeband.protocol.labs.LabResult
import club.touchtech.openmemeband.protocol.labs.LabSign
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Blood tests copied from a report: noted, told against the report's own reference, over time, and deleted. */
class LabsInUseTest : RealApp() {
    private fun noted() = LabStore.all(app)

    private val today get() = LocalDate.now().toEpochDay()

    private fun keep(marker: String, value: Double, day: Long, low: Double? = null, high: Double? = null, unit: String = "mg/dL", name: String = "", sign: LabSign = LabSign.EXACT) =
        LabStore.put(app, LabResult(0, day, marker, name, value, sign, unit, low, high))

    @Test
    fun `a result is noted from the health tab, with the reference of the report`() {
        open()
        go(Tab.HEALTH)
        tap("Exames de sangue")
        assertSees("Nenhum resultado ainda")
        tap("Anotar resultado")
        tap("Glicose em jejum")
        type("Resultado", "104")
        type("De", "70")
        type("Até", "99")
        tap("Salvar")
        assertTrue("saved: ${noted()}", await { noted().size == 1 })
        val one = noted().single()
        assertEquals(listOf("glucose", "mg/dL"), listOf(one.marker, one.unit))
        assertEquals(listOf(104.0, 70.0, 99.0), listOf(one.value, one.low, one.high))
        assertEquals(today, one.day)
        assertSees("Acima da faixa do laudo")
        assertSees("1 fora da faixa")
    }

    @Test
    fun `one after another, a test of the person's own, and the reference comes with the next`() {
        keep("platelets", 210_000.0, today - 90, 150_000.0, 450_000.0, "/mm³")
        open()
        go(Route.Labs)
        tap("Anotar resultado")
        // Noted before, so its unit and reference are there already.
        tap("Plaquetas")
        type("Resultado", "250.000")
        assertSees("Lido como 250.000")
        tap("Salvar e anotar outro")
        assertTrue("saved: ${noted()}", await { noted().size == 2 })
        assertEquals(listOf(250_000.0, 150_000.0, 450_000.0), noted().last().let { listOf(it.value, it.low, it.high) })
        type("Buscar ou digitar um nome", "Cortisol")
        tap("Anotar “Cortisol”")
        tap("Menor que")
        type("Resultado", "0,5")
        tap("Salvar")
        assertTrue("saved: ${noted()}", await { noted().size == 3 })
        val own = noted().first { it.name == "Cortisol" }
        assertEquals(LabSign.UNDER, own.sign)
        assertEquals(0.5, own.value, 0.0)
    }

    @Test
    fun `a test is followed over time, changed and deleted`() {
        keep("cholesterol", 231.0, today - 200, high = 190.0)
        keep("cholesterol", 180.0, today - 10, high = 190.0)
        open()
        go(Route.Labs)
        tap("Colesterol total")
        assertSees("Linhas tracejadas")
        assertSees("Dentro da faixa do laudo")
        tap("180")
        type("Resultado", "175")
        tap("Salvar")
        assertTrue("changed: ${noted()}", await { noted().map { it.value } == listOf(231.0, 175.0) })
        tap("175")
        tap("Excluir este resultado")
        assertTrue("deleted: ${noted()}", await { noted().map { it.value } == listOf(231.0) })
    }

    @Test
    fun `the same test noted twice for a day is one, and deleting the data takes all`() {
        keep("tsh", 2.0, today, unit = "µUI/mL")
        assertTrue("replaced", keep("tsh", 2.5, today, unit = "µUI/mL"))
        assertEquals(2.5, noted().single().value, 0.0)
        keep("tsh", 1.0, today - 400, unit = "µUI/mL")
        val records = LocalRecords(app, HealthStore.get(app))
        assertEquals(2, records.count(RecordKind.LABS, RecordTime.ALL).all)
        assertEquals(1, records.delete(RecordKind.LABS, RecordTime.OLDER_90D))
        assertEquals(1, records.delete(RecordKind.LABS, RecordTime.LAST_7D))
        assertTrue(noted().isEmpty())
    }

    @Test
    fun `the pages and the sheet are whole on a small phone with large letters`() {
        keep("egfr", 90.0, today - 40, low = 60.0, unit = "mL/min/1,73m²", sign = LabSign.OVER)
        keep("egfr", 87.0, today, low = 60.0, unit = "mL/min/1,73m²")
        keep("leukocytes", 12_500.0, today, 4_000.0, 11_000.0, "/mm³")
        keep("", 1234.5678, today, 100_000.0, 250_000.0, "nanogramas/decilitro", "Desidroepiandrosterona sulfato (SDHEA)")
        open(width = 320, fontScale = 2f, height = 7000)
        for (route in listOf(Route.Labs, Route.LabDay(today), Route.LabSeries(noted().first { it.marker == "egfr" }.series))) {
            go(route)
            assertEquals("$route", emptyList<String>(), cutTexts())
            assertEquals("$route", emptyList<String>(), brokenWords())
        }
        go(Route.Labs)
        tap("Anotar resultado")
        assertEquals(emptyList<String>(), cutTexts())
        tap("Ferritina")
        assertEquals(emptyList<String>(), cutTexts())
        assertEquals(emptyList<String>(), brokenWords())
    }
}
