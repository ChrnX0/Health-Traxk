package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandMotion
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.health.HealthIngest
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepAdjustmentsStore
import club.touchtech.openmemeband.health.nightFile
import club.touchtech.openmemeband.health.putMotion
import club.touchtech.openmemeband.health.putRaw
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.NightMotion
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How much the wrist moved during sleep, on the Sleep page. */
class NightMotionScreenTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()
    private val day = today.minusDays(1)
    private val asleep = bed(day)
    private val up = asleep + NIGHT

    /** A week that is over whatever day the test runs on. */
    private val week = Period.WEEK.startOf(today, DayOfWeek.SUNDAY).minusWeeks(1)
    private val store get() = app.features.health.store

    private fun bed(date: LocalDate) = date.minusDays(1).atTime(23, 0).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    private fun keep(file: ActivityFile) {
        store.putRaw(file)
        HealthIngest(store).ingest(file)
    }

    /** The band's own file of a night from 23:00 to 7:00, with a movement of two seconds at each of [moves], in seconds after 23:00. */
    private fun night(date: LocalDate = day, moves: List<Int>) = keep(nightFile(bed(date), minutes = 480, moves = moves))

    /** Movements at 0:00, twenty seconds later, at 2:00 and at 5:00. */
    private val quiet = listOf(3_600, 3_620, 10_800, 21_600)

    /** [times] an hour, all night. */
    private fun restless(times: Int) = if (times == 0) emptyList() else (3_600 / times until NIGHT step 3_600 / times).toList()

    /** The nights before, from the last one back, with these movements an hour. */
    private fun before(vararg times: Int) = times.forEachIndexed { i, n -> night(day.minusDays(i + 1L), restless(n)) }

    private fun sleep(date: LocalDate = day, nap: Boolean = false, file: String = "file$date") =
        store.putSleep(HealthStore.Sleep(bed(date), bed(date) + NIGHT, offset(bed(date)), 0, 480, 0, 0, null, null, null, nap), emptyList(), file)

    /** As wide as a Galaxy S25+, which is narrower than most. */
    private fun show(fontScale: Float = 1f, language: String = "pt-rBR", date: LocalDate = day, period: Period = Period.DAY) {
        open(language, height = 9000, fontScale = fontScale, width = 384)
        go(Route.Sleep(date, period))
    }

    private val title = "Movimento no sono"
    private val lane = "Movimento ao longo da noite"

    @Test
    fun `the lane under the stages says when the wrist moved`() {
        night(moves = quiet)
        show()
        assertEquals(
            listOf(
                "Sem movimento · 23:00 – 00:00 · 1h 00m", "4 s de movimento · 00:00 – 00:05", "Sem movimento · 00:05 – 02:00 · 1h 55m", "2 s de movimento · 02:00 – 02:05",
                "Sem movimento · 02:05 – 05:00 · 2h 55m", "2 s de movimento · 05:00 – 05:05", "Sem movimento · 05:05 – 07:00 · 1h 55m",
            ),
            tips(lane),
        )
    }

    /** How much of the column [second] seconds into the night is drawn on, in the unit the lane is drawn in: 26 of them are its height. */
    private fun Bitmap.drawn(second: Int): Int {
        val x = (width * (second + 150L) / NIGHT).toInt()
        return (0 until height).count { getPixel(x, it) != getPixel(0, 0) } * 26 / height
    }

    @Test
    fun `a bar is as tall as its seconds of movement, up to thirty, over a line where the band kept a record`() {
        val moves = listOf(3_600 to 2, 7_200 to 15, 10_800 to 30, 12_600 to 200)
        keep(BandFiles.sleep(listOf(BandSleep(asleep, listOf(1 to 240))), motion = BandMotion(moves.map { (at, seconds) -> asleep + at until asleep + at + seconds })))
        keep(nightFile(asleep + 5 * 3_600, minutes = 180, moves = emptyList()))
        show()
        val lane = picture(lane)
        assertEquals("one of them is the line", listOf(4, 11, 21, 21), moves.map { (at, _) -> lane.drawn(at) })
        assertEquals("nothing but the line while still", 1, lane.drawn(5_400))
        assertEquals("not even that without a record", 0, lane.drawn(16_200))
    }

    @Test
    fun `a finger picks the bar under it, though another has its middle nearer`() {
        night(moves = quiet)
        show()
        assertEquals("Sem movimento · 05:05 – 07:00 · 1h 55m", touched(lane, 22_200f / NIGHT))
        assertEquals("2 s de movimento · 05:00 – 05:05", touched(lane, 21_750f / NIGHT))
    }

    @Test
    fun `what the lane says with the largest text goes over the names beside it before it takes many lines`() {
        night(moves = quiet)
        show(fontScale = 2f)
        val told = "Sem movimento · 23:00 – 00:00 · 1h 00m"
        assertEquals(told, touched(lane, 0.05f))
        assertTrue("${lines(told)}", lines(told).size <= 2)
    }

    @Test
    fun `the card says how often, how long in all and the longest time still`() {
        night(moves = restless(12) - listOf(6_000, 6_300))
        show()
        assertSees(title)
        assertSees("12 vezes por hora")
        assertSees("Bem medido: 100% coberto")
        assertSees("Seu braço se mexeu por 3 min ao todo.")
        assertSees("O maior tempo parado foi de 15 min, das 00:35 às 00:50.")
        assertSees("Seu normal aparece depois de 7 noites medidas.")
        assertFalse("a single night has nothing beside it", sees("As noites anteriores foram"))
        explain(title)
        assertSees("A pulseira anota, segundo a segundo, se o seu braço se mexe")
        assertSees("Na faixa Movimento, junto dos estágios do sono, cada barra são 5 minutos")
        assertSees("O selo diz quanto do sono tem esse registro.")
        assertSees("não serve para diagnóstico")
        assertFalse("nothing to call usual yet", sees("Seu normal é onde caem"))
    }

    @Test
    fun `hardly a movement is not nothing measured`() {
        night(moves = quiet)
        show()
        assertSees("menos de 1 vez por hora")
        assertSees("Seu braço se mexeu por menos de 1 min ao todo.")
        assertSees("O maior tempo parado foi de 3h 00m, das 02:00 às 05:00.")
    }

    @Test
    fun `once an hour is singular`() {
        night(moves = restless(1))
        show()
        assertSees("1 vez por hora")
        assertFalse(sees("menos de 1 vez"))
    }

    @Test
    fun `it stands beside what is usual`() {
        before(8, 9, 10, 8, 9, 10, 8, 9, 10, 8, 9, 10, 8, 9, 10)
        night(moves = restless(9))
        show()
        assertSees("No seu normal das últimas 6 semanas, de 7 a 11.")
        assertSees("As noites anteriores foram de 8 a 10 vezes por hora")
        explain(title)
        assertSees("Seu normal é onde caem cerca de nove em cada dez noites suas das últimas 6 semanas, sem as que você marcou como atípicas.")
    }

    @Test
    fun `a night out of the usual says on which side`() {
        before(2, 8, 9, 10, 8, 9, 10, 8, 9, 10, 8, 9, 10, 8, 9, 10)
        night(moves = restless(18))
        show()
        assertSees("Acima do seu normal das últimas 6 semanas, de 7 a 11.")
        go(Route.Sleep(day.minusDays(1)))
        assertSees("Abaixo do seu normal das últimas 6 semanas, de 7 a 11.")
    }

    @Test
    fun `an hour up in the night is in the lane and not in the count`() {
        val back = asleep + 5 * 3_600
        keep(
            BandFiles.sleep(
                listOf(BandSleep(asleep, listOf(1 to 240)), BandSleep(back, listOf(1 to 180))),
                motion = BandMotion(listOf(asleep + 7_200..asleep + 7_201, back - 3_600 until back - 3_300, back - 280 until back - 200)),
            ),
        )
        show()
        assertEquals(
            listOf(
                "Sem movimento · 23:00 – 01:00 · 2h 00m", "2 s de movimento · 01:00 – 01:05", "Sem movimento · 01:05 – 03:00 · 1h 55m", "5 min de movimento · 03:00 – 03:05",
                "Sem movimento · 03:05 – 03:55 · 50 min", "1 min de movimento · 03:55 – 04:00", "Sem movimento · 04:00 – 07:00 · 3h 00m",
            ),
            tips(lane),
        )
        assertSees("menos de 1 vez por hora")
        assertSees("Seu braço se mexeu por menos de 1 min ao todo.")
        assertSees("O maior tempo parado foi de 3h 00m, das 04:00 às 07:00.")
        assertEquals("all of what was slept", 1, texts().count { it == "Bem medido: 100% coberto" })
    }

    @Test
    fun `what no file tells of stays empty`() {
        keep(nightFile(asleep, minutes = 240, moves = listOf(7_200)))
        keep(nightFile(asleep + 5 * 3_600, minutes = 180, moves = emptyList()))
        show()
        assertEquals("Sem registro · 03:00 – 04:00 · 1h 00m", tips(lane)[3])
    }

    @Test
    fun `the times the user gave the night are the ones that count`() {
        night(moves = quiet)
        SleepAdjustmentsStore.save(store.context, asleep, up, asleep + 3_700, asleep + 5 * 3_600)
        show()
        assertEquals(listOf("Sem movimento · 00:01 – 02:00 · 1h 59m", "2 s de movimento · 02:00 – 02:05", "Sem movimento · 02:05 – 04:00 · 1h 55m"), tips(lane))
        assertSees("O maior tempo parado foi de 2h 00m, das 02:00 às 04:00.")
    }

    @Test
    fun `without the band's file the night keeps its numbers`() {
        sleep()
        store.putMotion(HealthStore.Motion(asleep, up, offset(asleep), NightMotion(NIGHT, 580, 72, 1_480), null), "gone")
        show()
        assertSees("9 vezes por hora")
        assertSees("Seu braço se mexeu por 10 min ao todo.")
        assertSees("O maior tempo parado foi de 25 min.")
        assertFalse(sees(lane))
        explain(title)
        assertFalse("there is no lane to explain", sees("Na faixa Movimento"))
    }

    @Test
    fun `a night of another app, a nap and a night without the record say nothing of it`() {
        val nap = day.minusDays(1)
        val none = day.minusDays(2)
        for ((date, isNap, file) in listOf(Triple(day, false, HealthStore.IMPORT_FILE), Triple(nap, true, "nap"))) {
            sleep(date, isNap, file)
            val told = nightFile(bed(date), minutes = 480, moves = quiet)
            store.putRaw(told)
            store.putMotion(HealthStore.Motion(bed(date), bed(date) + NIGHT, offset(bed(date)), NightMotion(NIGHT, 600, 72, 1_500), null), told.id.key())
        }
        keep(BandFiles.sleep(listOf(BandSleep(bed(none), listOf(1 to 480)))))
        show()
        for (date in listOf(day, nap, none)) {
            go(Route.Sleep(date))
            assertSees("23:00")
            assertFalse("$date", sees(title))
            assertFalse("$date", sees(lane))
        }
    }

    /** A week with these movements an hour; null for a night the band kept no record of. */
    private fun aWeek(vararg times: Int? = arrayOf(5, 12, null, 9, 8, 10, 0)) = times.forEachIndexed { i, n ->
        week.plusDays(i.toLong()).let { date -> if (n == null) keep(BandFiles.sleep(listOf(BandSleep(bed(date), listOf(1 to 480))))) else night(date, restless(n)) }
    }

    @Test
    fun `a week has the average and one bar a night`() {
        aWeek()
        show(date = week, period = Period.WEEK)
        assertSees(title)
        assertSees("7 vezes por hora")
        assertSees("Média de 6 noites")
        assertSees("Bem medido: 85% coberto")
        val name = DateTimeFormatter.ofPattern("EEE d", Locale.forLanguageTag("pt-BR"))
        assertEquals(
            listOf(0L to "5 vezes", 1L to "12 vezes", 3L to "9 vezes", 4L to "8 vezes", 5L to "10 vezes", 6L to "menos de 1 vez").map { (i, often) -> "${name.format(week.plusDays(i)).replaceFirstChar(Char::titlecase)} · $often por hora ›" },
            tips("Movimentos por hora, noite a noite"),
        )
        explain(title)
        assertSees("A pulseira anota, segundo a segundo, se o seu braço se mexe")
        assertFalse("there is no lane here", sees("Na faixa Movimento"))
    }

    @Test
    fun `a week without a movement has its bars too`() {
        aWeek(0, 0, 0, null, 0)
        show(date = week, period = Period.WEEK)
        assertSees("menos de 1 vez por hora")
        assertSees("Média de 4 noites")
        val bars = picture("Movimentos por hora, noite a noite")
        val colours = (0 until 7).map { bars.getPixel(bars.width * (2 * it + 1) / 14, bars.height - 6) }
        assertEquals("the same for every night, and another where there is none", listOf(0, 0, 0, 3, 0, 3, 3), colours.map(colours::indexOf))
        assertNotEquals("they are drawn", bars.getPixel(0, 0), colours[0])
    }

    @Test
    fun `last night still to come is no night without its movement`() {
        val over = today.dayOfMonth - 1
        (1..over).forEach { night(today.withDayOfMonth(it), restless(6)) }
        show(date = today, period = Period.MONTH)
        if (over >= 3) assertSees("Bem medido: 100% coberto")
        assertEquals(over >= 3, sees(title))
    }

    @Test
    fun `two nights are no habit`() {
        aWeek(5, 12, null, null)
        show(date = week, period = Period.WEEK)
        assertSees("Por noite")
        assertFalse(sees(title))
    }

    private fun look(fontScale: Float = 1f, language: String = "pt-rBR", date: LocalDate = day, period: Period = Period.DAY) {
        if (period == Period.DAY) {
            before(8, 9, 10, 8, 9, 10, 8, 9, 10, 8, 9, 10, 8, 9, 10)
            night(moves = restless(12) - listOf(6_000, 6_300))
        } else {
            aWeek()
        }
        show(fontScale, language, date, period)
        if (language == "pt-rBR") explain(title) else explain("Movement in sleep", "How this is worked out")
        assertSees(if (language == "pt-rBR") "Só conta o braço com a pulseira." else "Only the arm with the band counts.")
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

    private companion object {
        /** Eight hours, in seconds. */
        const val NIGHT = 8 * 3_600
    }
}
