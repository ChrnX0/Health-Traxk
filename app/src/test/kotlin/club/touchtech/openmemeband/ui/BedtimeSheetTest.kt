package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** Where the reminder to go to bed is set, the bedtime of the last weeks is told by the same account as on the page Sono. */
class BedtimeSheetTest : InTheMorning() {
    private fun look() {
        open()
        tap("Todas")
        tap("Rotina para dormir")
        assertSees("Hora do lembrete")
    }

    @Test
    fun `the bedtime of these four weeks is held against that of the four before`() {
        noHolidays()
        for (back in 0L..55) {
            night(back, (if (back < 28) "23:00" else "23:30") to "06:30")
            val coffee = setOfNotNull(SleepDiaryStore.Factor.CAFFEINE.key.takeIf { back < 28 })
            SleepDiaryStore.save(app, LocalDate.now().toEpochDay() - back, SleepDiaryStore.Entry(quality = 4, factors = coffee))
        }
        look()
        assertSees("28 noites nas últimas 4 semanas · 28 noites nas 4 anteriores")
        said("Início do sono: 30 min mais cedo", "23:00 agora e 23:30 antes.", "A diferença deve ser de")
        said("Sem diferença que dê para notar:", "variação do horário de dormir")
        assertSees("Cada noite usa o fuso horário em que foi registrada. Uma mudança não prova que foi o lembrete.")
        // How long one slept changed as well, and the coffee, and both have their place on the page of the sleep.
        assertTrue("${inFront().map(::words)}", inFront().none { "Tempo de sono" in words(it) || "Cafeína" in words(it) })
    }

    /** Of two weeks, the last nights of each decided it: a sheet said "17 min later" of a bedtime that had stayed the same. */
    @Test
    fun `a bedtime that only varies isn't told to have changed`() {
        noHolidays()
        for (back in 0L..55) night(back, "${LocalTime.of(22, 40).plusMinutes(back * 17 % 46)}" to "06:30")
        look()
        assertSees("Nenhuma diferença clara entre os dois períodos.")
        assertGone("Uma mudança não prova que foi o lembrete")
    }

    @Test
    fun `with few nights it says how many it takes, and follows what arrives and what is marked`() {
        noHolidays()
        for (back in (1L..9) + (28L..55)) night(back, "23:00" to "06:30")
        look()
        assertSees("9 noites nas últimas 4 semanas · 28 noites nas 4 anteriores")
        assertSees("Para comparar, cada período precisa de pelo menos 10 noites.")
        night(0, "23:00" to "06:30")
        store.notifyChanged()
        assertSees("10 noites nas últimas 4 semanas · 28 noites nas 4 anteriores")
        assertGone("cada período precisa de pelo menos")
        val trip = SleepDiaryStore.Entry(quality = 2, factors = setOf(SleepDiaryStore.Factor.TRAVEL.key))
        SleepDiaryStore.save(app, LocalDate.now().toEpochDay() - 3, trip)
        assertSees("9 noites nas últimas 4 semanas · 28 noites nas 4 anteriores")
    }

    @Test
    fun `nights of other kinds of day are told so and not compared`() {
        noHolidays()
        WorkWeekStore.change(app) { emptySet() }
        DaysOffStore.save(app, DaysOffStore.Own("trip", "Férias", MarkedDays(LocalDate.now().minusDays(27), LocalDate.now(), works = false, everyYear = false)))
        for (back in 0L..55) night(back, "23:00" to "06:30")
        look()
        assertSees("As noites dos dois períodos caem em tipos de dia diferentes (trabalho ou folga), e por isso não são comparadas.")
    }
}
