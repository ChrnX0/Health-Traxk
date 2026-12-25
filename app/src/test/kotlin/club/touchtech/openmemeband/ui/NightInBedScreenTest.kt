package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.HealthStore.Stage
import club.touchtech.openmemeband.health.SleepAdjustmentsStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How long sleep took to come and how much of the time in bed it filled, on the Sleep page. */
class NightInBedScreenTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()
    private val day = today.minusDays(1)

    /** A week that is over whatever day the test runs on. */
    private val week = Period.WEEK.startOf(today, DayOfWeek.SUNDAY).minusWeeks(1)
    private val store get() = app.features.health.store

    private fun at(date: LocalDate, hour: Int, minute: Int = 0) = date.atTime(hour, minute).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    /** The night into [date]: in bed at 23:00, asleep [wait] seconds later, up for six minutes at 2:30 and for good at 7:00. */
    private fun night(date: LocalDate = day, wait: Int = 22 * 60, stages: Boolean = true, lay: Boolean = true, nap: Boolean = false) {
        val bed = at(date.minusDays(1), 23)
        val asleep = bed + wait
        val up = at(date, 7)
        val recorded = if (!stages) emptyList() else listOf(
            Stage(asleep, at(date, 1), SleepStage.LIGHT), Stage(at(date, 1), at(date, 2, 30), SleepStage.DEEP), Stage(at(date, 2, 30), at(date, 2, 36), SleepStage.AWAKE),
            Stage(at(date, 2, 36), at(date, 5), SleepStage.LIGHT), Stage(at(date, 5), up, SleepStage.REM),
        )
        fun minutes(stage: SleepStage) = if (stages) recorded.filter { it.stage == stage }.sumOf { it.end - it.start }.div(60).toInt() else null
        store.putSleep(
            HealthStore.Sleep(
                asleep, up, offset(up), minutes(SleepStage.DEEP), minutes(SleepStage.LIGHT), minutes(SleepStage.REM), minutes(SleepStage.AWAKE),
                null, null, null, nap, inBed = bed.takeIf { lay },
            ),
            recorded, "file$asleep",
        )
    }

    /** As wide as a Galaxy S25+, which is narrower than most. */
    private fun show(fontScale: Float = 1f, language: String = "pt-rBR", date: LocalDate = day, period: Period = Period.DAY) {
        open(language, height = 9000, fontScale = fontScale, width = 384)
        go(Route.Sleep(date, period))
    }

    /** A week of nights with these minutes awake before sleep; null for one nobody knows when it began in bed. */
    private fun aWeek(vararg waits: Int? = arrayOf(5, 35, null, 30, 15, 25, 0)) =
        waits.forEachIndexed { i, wait -> night(week.plusDays(i.toLong()), (wait ?: 20) * 60, lay = wait != null) }

    @Test
    fun `the night says how long sleep took to come and how much of the bed was sleep`() {
        night()
        show()
        assertSees("Tempo para adormecer")
        assertSees("Você se deitou às 23:00 e dormiu às 23:22.")
        assertSees("94% do tempo na cama foi sono")
        assertSees("Foram 7h 32m de sono em 8h 00m na cama.")
        assertSees("Na cama das 23:00 às 07:00 · 8h 00m")
        assertEquals(
            listOf("Acordado · 23:00 – 23:22 · 22 min", "Dormindo · 23:22 – 02:30 · 3h 08m", "Acordado · 02:30 – 02:36 · 6 min", "Dormindo · 02:36 – 07:00 · 4h 24m"),
            tips("Do deitar ao acordar"),
        )
        assertFalse("one night has no usual yet", sees("Seu normal nas últimas 6 semanas"))
        assertFalse("nothing to judge it by", sees("Bem medido"))
        tap("Como é calculado")
        assertSees("As horas de deitar, dormir e acordar vêm da pulseira.")
    }

    @Test
    fun `a night without stages still says how long sleep took to come`() {
        night(stages = false)
        show()
        assertSees("Você se deitou às 23:00 e dormiu às 23:22.")
        assertSees("não dá para dizer quanto do tempo na cama foi sono")
        assertFalse(sees("% do tempo na cama foi sono"))
        assertEquals(listOf("Acordado · 23:00 – 23:22 · 22 min", "Sem dados de estágio · 23:22 – 07:00 · 7h 38m"), tips("Do deitar ao acordar"))
    }

    @Test
    fun `the figures stand beside what is usual`() {
        listOf(5, 35, 10, 30, 15, 25, 20).forEachIndexed { i, wait -> night(day.minusDays(i + 1L), wait * 60) }
        night(wait = 90 * 60)
        show()
        assertSees("Você se deitou às 23:00 e dormiu às 00:30.")
        assertSees("Seu normal nas últimas 6 semanas: 20 min")
        assertSees("80% do tempo na cama foi sono")
        assertSees("Seu normal nas últimas 6 semanas: 94%")
        explain("Tempo para adormecer")
        assertSees("Seu normal é o valor do meio das noites das 6 semanas anteriores, sem as que você marcou como atípicas")
    }

    @Test
    fun `asleep within the minute is not nothing measured`() {
        night(wait = 20)
        show()
        assertSees("Você se deitou às 23:00 e dormiu às 23:00.")
        assertSees("menos de 1 min")
        assertEquals("Acordado · 23:00 – 23:00 · menos de 1 min", tips("Do deitar ao acordar").first())
    }

    @Test
    fun `the figure, the hours and the strip agree to the minute`() {
        // Asleep 45 seconds past 23:22: 22 minutes and a bit, as the clock shows it.
        night(wait = 22 * 60 + 45)
        show()
        assertSees("Você se deitou às 23:00 e dormiu às 23:22.")
        assertEquals(listOf("Acordado · 23:00 – 23:22 · 22 min", "Dormindo · 23:22 – 02:30 · 3h 08m"), tips("Do deitar ao acordar").take(2))
    }

    @Test
    fun `nobody knows when they lay down, so nothing is said of it`() {
        night(lay = false)
        show()
        assertSees("Na cama das 23:22 às 07:00")
        assertFalse(sees("Tempo para adormecer"))
        assertFalse(sees("% do tempo na cama foi sono"))
    }

    @Test
    fun `sleep the user moved later is time awake in bed`() {
        night()
        show()
        assertSees("Você se deitou às 23:00 e dormiu às 23:22.")
        tap("Ajustar horários")
        tap("+5 min")
        tap("Salvar")
        assertSees("Você se deitou às 23:00 e dormiu às 23:27.")
        assertSees("27 min")
        assertSees("93% do tempo na cama foi sono")
        assertSees("Na cama das 23:00 às 07:00 · 8h 00m")
        tap("Como é calculado")
        assertSees("As de dormir e acordar são as que você ajustou.")
        assertFalse(sees("As horas de deitar, dormir e acordar vêm da pulseira."))
    }

    @Test
    fun `an hour up in the middle of the night is part of it`() {
        fun stretch(asleep: Long, up: Long, bed: Long?) = store.putSleep(
            HealthStore.Sleep(asleep, up, offset(up), 0, ((up - asleep) / 60).toInt(), 0, 0, null, null, null, false, inBed = bed),
            listOf(Stage(asleep, up, SleepStage.LIGHT)), "file$asleep",
        )
        stretch(at(day.minusDays(1), 23, 22), at(day, 3), at(day.minusDays(1), 23))
        stretch(at(day, 4), at(day, 7), at(day, 3, 50))
        show()
        assertSees("Você se deitou às 23:00 e dormiu às 23:22.")
        assertSees("82% do tempo na cama foi sono")
        assertEquals(
            listOf("Acordado · 23:00 – 23:22 · 22 min", "Dormindo · 23:22 – 03:00 · 3h 38m", "Acordado · 03:00 – 04:00 · 1h 00m", "Dormindo · 04:00 – 07:00 · 3h 00m"),
            tips("Do deitar ao acordar"),
        )
    }

    /** A reading every ten minutes from [from] to getting up. */
    private fun worn(from: Long) = store.putMinutes(offset(from), (from until at(day, 7) step 600).map { MinuteSample(it, heartRate = 52) })

    @Test
    fun `the seal is of the whole time in bed`() {
        night(wait = 110 * 60)
        worn(at(day, 0, 50))
        show()
        assertSees("Você se deitou às 23:00 e dormiu às 00:50.")
        assertSees("Medido em parte: ")
        tap("Como é calculado")
        assertSees("O selo diz quanto do tempo na cama tem leituras")
    }

    @Test
    fun `a week has the average and one bar a night`() {
        aWeek()
        show(date = week, period = Period.WEEK)
        assertSees("Tempo para adormecer")
        assertSees("18 min")
        assertSees("Em média, 94% do tempo na cama foi sono, em 6 noites.")
        val name = DateTimeFormatter.ofPattern("EEE d", Locale.forLanguageTag("pt-BR"))
        assertEquals(
            listOf(0L to "5 min", 1L to "35 min", 3L to "30 min", 4L to "15 min", 5L to "25 min", 6L to "menos de 1 min").map { (i, took) -> "${name.format(week.plusDays(i)).replaceFirstChar(Char::titlecase)} · $took ›" },
            tips("Tempo para adormecer, noite a noite"),
        )
        tap("Como é calculado")
        assertSees("A média é das noites em que a pulseira disse a hora de deitar.")
        assertFalse(sees("Nas noites que você ajustou"))
    }

    @Test
    fun `a week says when some of the hours are the user's own`() {
        aWeek()
        val night = week.plusDays(3)
        SleepAdjustmentsStore.save(store.context, at(night.minusDays(1), 23, 30), at(night, 7), at(night.minusDays(1), 23, 40), at(night, 7))
        show(date = week, period = Period.WEEK)
        tap("Como é calculado")
        assertSees("Nas noites que você ajustou, valem as suas horas de dormir e acordar.")
    }

    @Test
    fun `two nights are no habit`() {
        aWeek(5, 35, null, null)
        show(date = week, period = Period.WEEK)
        assertSees("Por noite")
        assertFalse(sees("Tempo para adormecer"))
    }

    /** The month the test runs in, up to the night before last, but for its first night. */
    private fun thisMonth(): Int {
        val over = today.dayOfMonth - 1
        (2..over).forEach { night(today.withDayOfMonth(it)) }
        return over
    }

    @Test
    fun `last night still to come and the days ahead are no missing nights`() {
        // 22 nights of 23, never of 24 nor of 31.
        val over = thisMonth()
        show(date = today, period = Period.MONTH)
        if (over >= 4) assertSees("${(over - 1) * 100 / over}% coberto")
        assertEquals(over >= 4, sees("Tempo para adormecer"))
    }

    @Test
    fun `last night counts once it came, also without its time in bed`() {
        val over = thisMonth()
        night(today, lay = false)
        show(date = today, period = Period.MONTH)
        if (over >= 4) assertSees("${(over - 1) * 100 / (over + 1)}% coberto")
    }

    @Test
    fun `nights without stages have the time to fall asleep and no share`() {
        (0L..4L).forEach { night(week.plusDays(it), stages = it > 2) }
        show(date = week, period = Period.WEEK)
        assertSees("Tempo para adormecer")
        assertSees("22 min")
        assertFalse("two nights of the week have stages", sees("do tempo na cama foi sono"))
        assertSees("Tempo na cama · 23:00 → 07:00")
        assertSees("23:22 → 07:00")
    }

    private fun look(fontScale: Float = 1f, language: String = "pt-rBR", date: LocalDate = day, period: Period = Period.DAY) {
        if (period == Period.DAY) {
            listOf(5, 35, 10, 30, 15, 25, 20).forEachIndexed { i, wait -> night(day.minusDays(i + 1L), wait * 60) }
            night()
            worn(at(day.minusDays(1), 23))
        } else {
            aWeek()
        }
        show(fontScale, language, date, period)
        assertSees(if (language == "pt-rBR") "94% do tempo na cama foi sono" else "94% of the time in bed was sleep")
        assertEquals(emptyList<String>(), cutTexts())
        assertEquals(emptyList<String>(), brokenWords())
        assertEquals(emptyList<String>(), unnamed())
    }

    @Test
    fun `nothing is cut at the usual size`() = look()

    @Test
    fun `nothing is cut with the largest text of Android`() = look(2f)

    @Test
    fun `nothing is cut in English`() = look(1.3f, "en-rUS")

    @Test
    fun `nothing of the week is cut with the largest text of Android`() = look(2f, date = week, period = Period.WEEK)

    @Test
    fun `nothing of the week is cut in English`() = look(1.3f, "en-rUS", week, Period.WEEK)
}
