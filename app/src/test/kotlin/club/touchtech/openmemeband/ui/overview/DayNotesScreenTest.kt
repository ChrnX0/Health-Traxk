package club.touchtech.openmemeband.ui.overview

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.DayNoteStore
import club.touchtech.openmemeband.protocol.discovery.Estimate
import club.touchtech.openmemeband.protocol.overview.DayNotes
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.Place
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Recados de hoje": the few things worth saying, remembered. */
@RunWith(RobolectricTestRunner::class)
class DayNotesScreenTest : RealOverview() {
    @Test
    fun `tells the patterns with how much may be chance`() {
        // Ten weeks in which the pulse of the day, and with it the stress, was higher after the shorter nights.
        for (back in 70L downTo 0) {
            val short = back % 3 == 0L
            life.night(back, asleep = (if (short) 330 else 450) + (back % 4).toInt() * 5, resting = 55, hrv = 45.0, breaths = 14.4)
            if (back > 0) life.worn(back, if (short) 66 else 56, walk = 900 + (back % 5).toInt() * 100)
        }
        store.notifyChanged()
        openTab()
        tap("Recados de hoje")
        assertSees("Seus padrões")
        assertSees("Não prova que uma coisa causou a outra")
        assertSees("Depois das suas noites mais longas: Estresse: 5 pontos a menos")
    }

    private fun answers() = DayNoteStore.all(app).map { it.helpful }

    @Test
    fun `says a few things, remembers that it said them and keeps the answer`() {
        life.whole()
        openTab()
        tap("Recados de hoje")
        assertSees("Ajudou")
        assertSees("Aparece porque")
        assertTrue("nothing remembered", await { DayNoteStore.all(app).isNotEmpty() })
        val told = DayNoteStore.all(app)
        assertTrue("$told", told.size in 1..3 && told.all { it.helpful == null })
        tap("Não ajudou")
        assertTrue(await { answers().count { it == false } == 1 })
        // The same words still there, for the day, and no second entry.
        assertSees("Não ajudou")
        assertEquals(told.size, DayNoteStore.all(app).size)
        tap("Não ajudou")
        assertTrue(await { answers().all { it == null } })
    }

    @Test
    fun `without anything to go by says so and remembers nothing`() {
        openTab()
        go(Route.DayNotes)
        assertSees("Como é calculado")
        // Said once: no second box for the patterns, and no switches in the way.
        assertGone("Seus padrões")
        assertGone("Resumo diário do Claude")
        assertSees("Avisos e IA dos recados")
        assertEquals(emptyList<Boolean?>(), answers())
    }

    @Test
    fun `the button of a high pressure opens the week itself, not only its page`() {
        life.whole()
        life.kept(*(1L..9).flatMap { listOf(life.taken(it, "07:10", 150, 95), life.taken(it, "07:12", 152, 96), life.taken(it, "19:10", 148, 94), life.taken(it, "19:12", 149, 95)) }.toTypedArray())
        store.notifyChanged()
        openTab()
        tap("Recados de hoje")
        tap("Montar uma semana de pressão")
        assertSees(plain(app.getString(R.string.bp_week_remind_sub)))
    }

    @Test
    fun `says what became of a note of three weeks ago`() {
        for (back in 55L downTo 0) life.night(back, asleep = 450, resting = 55, hrv = 45.0, breaths = 14.4)
        store.notifyChanged()
        DayNoteStore.said(app, today.toEpochDay() - 21, listOf(DayNotes.Note("limit:sleep", HealthArea.SLEEP, Reason.Limit(Standing.Sleep(Estimate(330.0, 320.0, 340.0, 28), Place.MISSED)))))
        openTab()
        go(Route.DayNotes)
        assertSees("Depois do recado")
        assertSees("já dentro do recomendado")
    }

}
