package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** A set is written down in as few taps as it can be: the names are offered, and the numbers of the last time are there already. */
class FastSetsTest : RealApp() {
    private fun noon(daysAgo: Long) = LocalDate.now().minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** The session under way is of now, whatever the hour is: one of noon would be over by the evening, and not begun yet at midnight. */
    private val now = System.currentTimeMillis() / 1000

    private fun session(language: String = "pt-rBR") {
        open(language)
        go(Route.StrengthSession(now))
    }

    /** The names under the field, in their order. */
    private fun assertOffers(vararg names: String) {
        fun offered() = texts().dropWhile { !it.startsWith("Exercício") }.takeWhile { !it.startsWith("Repetições") }.filter { it in OFFERED && it != typed("Exercício") }
        await { offered() == names.toList() }
        assertEquals(names.toList(), offered())
    }

    private fun assertFields(reps: Int, load: String) {
        fun fields() = texts().first { it.startsWith("Repetições") } + " " + typed("Carga em kg")
        await { fields() == "Repetições $reps $load" }
        assertEquals("Repetições $reps $load", fields())
    }

    private fun sets() = StrengthLogStore.sessions(app).maxBy { it.start }.exercises.flatMap { e -> e.sets.map { "${e.name} ${it.reps}x${it.kg}" } }

    @Test
    fun `the most common exercises are offered, then the ones that go on from what is typed`() {
        session()
        assertOffers("Supino reto", "Agachamento livre", "Levantamento terra", "Puxada frontal", "Desenvolvimento militar", "Remada curvada")
        type("Exercício", "triceps")
        assertOffers("Tríceps na polia", "Tríceps corda", "Tríceps testa", "Tríceps francês", "Tríceps coice")
        type("Exercício", "polia lat")
        assertOffers("Elevação lateral na polia")
        tap("Elevação lateral na polia")
        assertOffers("Supino reto", "Agachamento livre", "Levantamento terra", "Puxada frontal", "Desenvolvimento militar", "Remada curvada")
        tap("Adicionar série")
        assertSees("1. 10 × peso do corpo")
        assertEquals(listOf("Elevação lateral na polia 10xnull"), sets())
    }

    @Test
    fun `the person's own names come first`() {
        app.putSession(noon(9), "Terra" to "5x100", "supino reto" to "8x60")
        app.putSession(noon(2), "Rosca do João" to "10x12")
        session()
        assertOffers("Terra", "supino reto", "Rosca do João", "Agachamento livre", "Levantamento terra", "Puxada frontal")
        type("Exercício", "terra")
        assertOffers("Levantamento terra", "Levantamento terra romeno", "Levantamento terra sumô", "supino reto", "Rosca do João", "Agachamento livre")
        tap("Adicionar série")
        assertOffers("supino reto", "Rosca do João", "Agachamento livre", "Levantamento terra", "Puxada frontal", "Desenvolvimento militar")
    }

    @Test
    fun `they come in the order of the person's own sessions`() {
        val push = arrayOf("Supino reto" to "8x60", "Desenvolvimento militar" to "8x30", "Tríceps corda" to "12x20")
        app.putSession(noon(9), *push)
        app.putSession(noon(7), "Barra fixa" to "8", "Remada curvada" to "8x50")
        app.putSession(noon(4), *push)
        session()
        assertOffers("Barra fixa", "Remada curvada", "Supino reto", "Desenvolvimento militar", "Tríceps corda", "Agachamento livre")
        tap("Barra fixa")
        tap("Adicionar série")
        assertOffers("Remada curvada", "Supino reto", "Desenvolvimento militar", "Tríceps corda", "Agachamento livre", "Levantamento terra")
        tap("Supino reto")
        assertOffers("Desenvolvimento militar", "Tríceps corda", "Barra fixa", "Remada curvada", "Agachamento livre", "Levantamento terra")
    }

    @Test
    fun `a tapped name brings the numbers of the last time, one set after the other`() {
        app.putSession(noon(7), "Supino reto" to "12x40 10x50 8x62.5")
        session()
        assertFields(10, "")
        tap("Supino reto")
        assertFields(12, "40")
        tap("Adicionar série")
        assertFields(10, "50")
        tap("Adicionar série")
        assertFields(8, "62,5")
        tap("Adicionar série")
        assertFields(8, "62,5")
        assertEquals(listOf("Supino reto 12x40.0", "Supino reto 10x50.0", "Supino reto 8x62.5"), sets())
    }

    @Test
    fun `and so does one that is typed, for as long as it is that one`() {
        app.putSession(noon(7), "Supino reto" to "12x40 10x50")
        session()
        type("Exercício", "SUPINO RETO")
        assertFields(12, "40")
        type("Exercício", "Supino reto fechado")
        assertFields(10, "")
    }

    @Test
    fun `a set noted on the wrist counts, and so does one that is taken out`() {
        app.putSession(noon(7), "Supino reto" to "12x40 10x50")
        session()
        tap("Supino reto")
        assertFields(12, "40")
        StrengthLogStore.change(app, now) { StrengthLog.add(it, "Supino reto", StrengthLog.Entry(12, 40.0, now)) }
        assertFields(10, "50")
        tap("1. 12 × 40 kg")
        tap("Remover série")
        assertFields(12, "40")
    }

    @Test
    fun `what was written by hand stays until its set is added`() {
        app.putSession(noon(7), "Supino reto" to "12x40 12x40", "Terra" to "5x1000")
        session()
        type("Carga em kg", "45")
        tap("Supino reto")
        assertFields(12, "45")
        val before = System.currentTimeMillis() / 1000 - 60
        StrengthLogStore.change(app, now) { StrengthLog.add(it, "Rosca", StrengthLog.Entry(9, 10.0, before)) }
        assertSees("1. 9 × 10 kg")
        assertFields(12, "45")
        tap("Adicionar série")
        assertSees("1. 12 × 45 kg")
        assertFields(12, "45")
        type("Carga em kg", "")
        assertFields(12, "")
        tap("Adicionar série")
        assertSees("2. 12 × peso do corpo")
        tap("Terra")
        assertFields(5, "1000")
        assertEquals(listOf("Rosca 9x10.0", "Supino reto 12x45.0", "Supino reto 12xnull"), sets())
    }

    @Test
    fun `no load comes from another exercise`() {
        app.putSession(noon(7), "Supino reto" to "12x40", "Barra fixa" to "8 6")
        session()
        tap("Supino reto")
        assertFields(12, "40")
        tap("Barra fixa")
        assertFields(8, "")
        tap("Agachamento livre")
        assertFields(10, "")
        tap("Barra fixa")
        tap("Adicionar série")
        assertFields(6, "")
        tap("Agachamento livre")
        assertFields(8, "")
    }

    private companion object {
        val OFFERED = setOf(
            "Supino reto", "Agachamento livre", "Levantamento terra", "Puxada frontal", "Desenvolvimento militar", "Remada curvada", "Tríceps na polia", "Tríceps corda",
            "Tríceps testa", "Tríceps francês", "Tríceps coice", "Elevação lateral", "Elevação lateral na polia", "Levantamento terra romeno", "Levantamento terra sumô",
            "Terra", "supino reto", "Rosca do João", "Rosca direta", "Barra fixa",
        )
    }
}
