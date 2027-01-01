package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.ask.Said.How
import club.touchtech.openmemeband.protocol.ask.Said.Nothing.Why
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Position
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** How much there was of something, and how that stands. "Today" is Wednesday, 16 December 2026. */
class AnswersTest {
    private fun made(put: MadeHistory.() -> Unit) = MadeHistory().apply(put)

    /** The amount of a number, the first and the last day it is of, and on how many of how many days it is known. */
    private fun told(answer: Answer): String = answer.basis!!.let { "${(answer.said as Said.One).run { "$how ${amount.value}" + (amount.lower?.let { "/$it" } ?: "") }} ${day(it.first)}..${day(it.last)} ${it.known}/${it.wanted}" }
    private fun day(day: Long) = LocalDate.ofEpochDay(day).toString().removePrefix("2026-")

    // ---------------------------------------------------------------- One day

    @Test
    fun `last night is the one that ended today`() = made { each("sleep", 3) { ago -> listOf(445, 394, 410)[ago] } }.run {
        assertEquals("DAY 445.0 12-16..12-16 1/1", told(ask("quanto dormi?")))
        assertEquals("DAY 445.0 12-16..12-16 1/1", told(ask("quanto dormi ontem?")))
        assertEquals("DAY 394.0 12-15..12-15 1/1", told(ask("quanto dormi anteontem?")))
    }

    @Test
    fun `what today has so far has no place among whole days`() = made { each("steps", 40) { ago -> if (ago == 0) 4_328 else 8_000 + ago % 7 * 100 } }.run {
        val now = ask("quantos passos dei hoje?")
        assertEquals("DAY 4328.0 12-16..12-16 1/1", told(now))
        assertEquals(true to null, now.basis!!.open to assertNotNull((now.said as Said.One).normal).place)
        val before = ask("quantos passos dei ontem?")
        assertEquals(false to Position.WITHIN, before.basis!!.open to (before.said as Said.One).normal!!.place)
    }

    @Test
    fun `a range too wide to tell anything gives no verdict`() = made { each("sleep", 40) { ago -> if (ago == 0) 420 else 300 + ago % 2 * 480 } }.run {
        val normal = said<Said.One>("quanto dormi?").normal!!
        assertEquals(true to null, normal.wide to normal.place)
    }

    @Test
    fun `a night is held against what is usual for the user`() = made { each("sleep", 40) { ago -> if (ago == 0) 280 else 420 + ago % 5 * 6 } }.run {
        val normal = said<Said.One>("quanto dormi?").normal!!
        assertEquals(Position.BELOW, normal.place)
        assertEquals(true, normal.low!!.value in 400.0..432.0 && normal.high!!.value in 432.0..460.0, "$normal")
    }

    @Test
    fun `a stage is told with its share of the time asleep, and the time awake with that of both`() = made { put("sleep", today, 450); put("deep", today, 90); put("awake", today, 50) }.run {
        assertEquals(0.2, said<Said.One>("quanto sono profundo tive?").share!!, 1e-9)
        assertEquals(0.1, said<Said.One>("quanto tempo fiquei acordado essa noite?").share!!, 1e-9)
    }

    @Test
    fun `a day that nobody knows of is not made up, and the last one there is is told`() = made { each("sleep", 5, from = 2) { 400 + it }; put("sleep", day(20), 390) }.run {
        assertEquals(Said.Nothing(Why.NOT_THEN, Row(day(2), day(2), amount = Amount(402.0))), said<Said.Nothing>("quanto dormi ontem?"))
        // The last one by then says more of that day than one of now.
        assertEquals(day(20), said<Said.Nothing>("quanto dormi em 5 de dezembro?").newest!!.first)
        assertEquals(day(2), said<Said.Nothing>("quanto dormi em 5 de novembro?").newest!!.first)
    }

    @Test
    fun `what was never measured is told so`() = assertEquals(Said.Nothing(Why.NEVER), made { put("sleep", today, 400) }.said("qual minha glicose?"))

    @Test
    fun `a body weighs on a day what it weighed the last time by then`() = made { put("weight", day(9), 85.1); put("weight", day(5), 84.2) }.run {
        assertEquals("LATEST 84.2 12-11..12-11 1/1", told(ask("quanto eu peso?")))
        assertEquals("LATEST 84.2 12-11..12-11 1/1", told(ask("qual era meu peso ontem?")))
        assertEquals("LATEST 85.1 12-07..12-07 1/1", told(ask("qual era meu peso em 8 de dezembro?")))
        assertEquals(Why.NOT_THEN, said<Said.Nothing>("qual era meu peso em 1 de dezembro?").why)
    }

    @Test
    fun `the last pressure is the last one that counts, with its hour`() = made {
        pressure(day(1), 7, 124, 81)
        pressure(day(1), 20, 128, 83)
        // Nobody has an upper number of 300.
        pressure(today, 7, 300, 80)
    }.run {
        val said = said<Said.One>("qual minha última pressão?")
        assertEquals(Amount(128.0, 83.0) to LocalDateTime.of(2026, 12, 15, 20, 0), said.amount to said.at)
        assertEquals(Amount(83.0), said<Said.One>("qual minha última diastólica?").amount)
    }

    @Test
    fun `the pressure of a day is that of its readings`() = made { pressure(day(1), 7, 124, 81); pressure(day(1), 20, 129, 84) }.run {
        val said = said<Said.One>("qual foi minha pressão ontem?")
        assertEquals(Amount(127.0, 83.0) to 2, said.amount.run { Amount(Math.round(value).toDouble(), Math.round(lower!!).toDouble()) } to said.times)
    }

    @Test
    fun `alerts are counted, and those of four weeks are told apart`() = made { put("alerts", day(3), 2); put("alerts", day(100), 1); put("sleep", day(200), 400) }.run {
        assertEquals(Said.One(How.COUNT, Amount(3.0), lately = 2.0), said<Said.One>("quantos alertas de batimento tive?"))
        assertEquals(Said.One(How.COUNT, Amount(0.0)), said<Said.One>("quantos alertas de batimento tive ontem?"))
    }

    // ---------------------------------------------------------------- Several days

    @Test
    fun `a week of steps adds up, and its average leaves today out`() = made { each("steps", 20) { ago -> listOf(3_000, 10_000, 8_000, 6_000).getOrElse(ago) { 1_000 } } }.run {
        val answer = ask("quantos passos dei essa semana?")
        assertEquals("TOTAL 27000.0 12-13..12-16 4/4", told(answer))
        assertEquals(8_000.0, (answer.said as Said.One).also)
        assertEquals(listOf(6_000.0, 8_000.0, 10_000.0, 3_000.0), answer.points.map { it.value })
    }

    @Test
    fun `nights of a time are told by their average, and what they add up to beside it`() = made { each("sleep", 20) { ago -> listOf(420, 400, 440, 460).getOrElse(ago) { 100 } } }.run {
        val answer = ask("quanto dormi essa semana?")
        assertEquals("AVERAGE 430.0 12-13..12-16 4/4", told(answer))
        assertEquals(1_720.0, (answer.said as Said.One).also)
    }

    @Test
    fun `an average is of the last four weeks, without a day that isn't over`() = made { each("steps", 60) { ago -> if (ago == 0) 100 else if (ago < 28) 7_000 else 20_000 } }.run {
        assertEquals("AVERAGE 7000.0 11-19..12-16 27/27", told(ask("qual minha média de passos?")))
        assertEquals("AVERAGE 49000.0 11-19..12-16 27/27", told(ask("quantos passos eu dou por semana em média?")))
    }

    @Test
    fun `days that are missing are told, and count for nothing`() = made { each("sleep", 28) { ago -> if (ago % 4 == 2) null else 400 } }.run {
        assertEquals("AVERAGE 400.0 11-19..12-16 21/28", told(ask("quanto durmo em média?")))
    }

    @Test
    fun `an average of bedtimes goes across midnight`() = made { each("bedtime", 28) { ago -> if (ago % 2 == 0) 1_410 else 50 } }.run {
        assertEquals("AVERAGE 10.0 11-19..12-16 28/28", told(ask("em média que horas eu durmo?")).replace(Regex("AVERAGE (10\\.0|9\\.9\\d*|10\\.0\\d*)"), "AVERAGE 10.0"))
    }

    @Test
    fun `the middle night, and the two ends`() = made { each("sleep", 28) { ago -> 300 + ago * 10 } }.run {
        assertEquals("MEDIAN 435.0 11-19..12-16 28/28", told(ask("qual a mediana do meu sono?")))
        val spread = said<Said.Spread>("quanto varia meu sono?")
        assertEquals(listOf(day(0) to 300.0, day(27) to 570.0), listOf(spread.least, spread.most).map { it.first to it.amount.value })
        assertEquals(313.5 to 556.5, spread.low to spread.high)
    }

    @Test
    fun `the events of the CPAP weigh by the hours of their night`() = made { put("cpap_use", day(1), 100); put("cpap_events", day(1), 2.0); put("cpap_use", day(0), 300); put("cpap_events", day(0), 8.0) }.run {
        assertEquals("AVERAGE 6.5 11-19..12-16 2/2", told(ask("qual a média do meu IAH?")).replace("12-15..12-16", "11-19..12-16"))
    }

    @Test
    fun `the pressure of a time is that of all its readings, in whole numbers`() = made {
        pressure(day(2), 7, 120, 80)
        listOf(7, 8, 9).forEach { pressure(day(1), it, 140, 90) }
    }.run { assertEquals(Amount(135.0, 88.0), said<Said.One>("qual minha pressão média esse mês?").amount) }

    // ---------------------------------------------------------------- What is usual, and what would be enough

    @Test
    fun `what is usual is told for days of work and off, where they are told apart`() = made {
        calendar = WorkCalendar(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))
        each("steps", 60) { ago -> if (LocalDate.ofEpochDay(day(ago)).dayOfWeek in Which.WEEKEND) 4_000 + ago * 5 else 9_000 + ago * 5 }
    }.run {
        val normals = said<Said.Normals>("quantos passos por dia são normais para mim?").normals.associateBy { it.of }
        assertEquals(setOf<DayKind?>(DayKind.WORK, DayKind.OFF), normals.keys)
        assertEquals(true, normals.getValue(DayKind.WORK).low!!.value > 8_500 && normals.getValue(DayKind.OFF).high!!.value < 5_000, "$normals")
    }

    @Test
    fun `fewer than seven days are no usual yet`() = made { each("steps", 5) { 8_000 } }.run {
        assertEquals(listOf(Why.TOO_FEW, 4, 7), said<Said.Nothing>("quantos passos por dia são normais para mim?").let { listOf(it.why, it.has, it.needs) })
        assertNull(said<Said.One>("quantos passos dei ontem?").normal)
    }

    @Test
    fun `what is missing to a goal, and to an amount that somebody names`() = made { goals["steps"] = 8_000.0; put("steps", today, 5_500); put("weight", day(1), 84.0) }.run {
        assertEquals(Said.Left(GoalDay("steps", 8_000.0, 5_500.0), today), said("quantos passos faltam para a meta?"))
        assertEquals(4_500.0, said<Said.Left>("quanto falta para 10 mil passos?").by)
        // A weight may have to go down.
        assertEquals(Said.Left(GoalDay("weight", 80.0, 84.0), day(1), by = -4.0), said("quanto falta para chegar a 80 kg?"))
    }

    @Test
    fun `without a goal nobody misses anything`() = assertEquals(Why.NO_GOAL, made { put("steps", today, 5_500) }.said<Said.Nothing>("quantos passos faltam para a meta?").why)

    @Test
    fun `all goals of a day, and of each day of a week`() = made { goals += mapOf("steps" to 8_000.0, "sleep" to 450.0); each("steps", 8) { 9_000 }; each("sleep", 8) { ago -> 440 + ago * 10 } }.run {
        assertEquals(listOf(GoalDay("steps", 8_000.0, 9_000.0), GoalDay("sleep", 450.0, 450.0)), said<Said.Goals>("bati minhas metas ontem?").goals)
        assertEquals(listOf(true, false), said<Said.Goals>("bati minhas metas hoje?").goals.map { it.met })
        val week = said<Said.Report>("bati minhas metas essa semana?").numbers.map { (it.said as Said.Count).run { days to of } }
        assertEquals(listOf(4 to 4, 3 to 4), week)
    }
}
