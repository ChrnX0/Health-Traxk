package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.ask.Said.Nothing.Why
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Position
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** On which days something was so, and which of them were the most. "Today" is Wednesday, 16 December 2026, and the week began on Sunday, the 13th. */
class AnswersDaysTest {
    private fun made(put: MadeHistory.() -> Unit) = MadeHistory().apply(put)
    private fun Row?.day(): String? = this?.first?.let { LocalDate.ofEpochDay(it).toString().removePrefix("2026-") }
    private fun Row?.days(): String? = this?.run { "${day()}..${LocalDate.ofEpochDay(last!!).toString().removePrefix("2026-")} ${amount.value.toInt()}" }

    // ---------------------------------------------------------------- On how many

    @Test
    fun `a day that nobody knows of is neither so nor not so`() = made { each("sleep", 14) { ago -> if (ago in 3..6) null else if (ago < 3) 330 else 420 } }.run {
        val answer = ask("quantas noites dormi menos de 6 horas nos últimos 14 dias?")
        val said = answer.said as Said.Count
        assertEquals(listOf(3, 10, 4), listOf(said.days, said.of, said.untold))
        assertEquals(listOf("12-16", "12-15", "12-14"), said.list.map { it.day() })
        assertEquals(false, said.open)
        assertEquals(10 to 14, answer.basis!!.run { known to wanted })
    }

    @Test
    fun `today counts once it is so, and until then it may still be one more`() {
        fun goal(today: Int) = made { goals["steps"] = 8_000.0; each("steps", 7) { ago -> if (ago == 0) today else if (ago % 2 == 0) 9_000 else 7_000 } }.said<Said.Count>("quantos dias bati a meta de passos nos últimos 7 dias?")
        assertEquals(listOf(3, 6, true), goal(4_000).run { listOf(days, of, open) })
        assertEquals(listOf(4, 7, false), goal(8_000).run { listOf(days, of, open) })
        assertEquals(Limit.Value(Limit.Than.AT_LEAST, 8_000.0), goal(8_000).limit)
    }

    @Test
    fun `without a time it is of all there is, and of the last four weeks beside that`() = made { each("sleep", 100) { ago -> if (ago % 10 == 0) 300 else 420 } }.said<Said.Count>("quantas noites dormi menos de 6 horas?").run {
        assertEquals(10 to 100, days to of)
        assertEquals(3 to 28, lately)
    }

    @Test
    fun `where none was so the closest one is told`() = made { each("steps", 30) { ago -> if (ago == 12) 14_200 else 8_000 } }.run {
        val said = said<Said.Count>("quantos dias dei mais de 15 mil passos?")
        assertEquals(listOf(0, 29, "12-04"), listOf(said.days, said.of, said.closest.day()))
        assertNull(said<Said.Count>("quantos dias dei mais de 14 mil passos?").closest)
    }

    @Test
    fun `the closest pressure is that of whichever number was nearer`() = made { pressure(day(3), 7, 118, 88); pressure(day(2), 7, 130, 70); pressure(day(1), 7, 125, 80) }.run {
        // 88 lacks 3 to be over 90, and 130 lacks 11 to be over 140.
        assertEquals("12-13", said<Said.Count>("quantas vezes minha pressão passou de 14 por 9?").closest.day())
    }

    @Test
    fun `a bedtime past midnight is later than one of the evening`() = made { each("bedtime", 10) { ago -> listOf(1_410, 20, 1_380, 75, 1_439)[ago % 5] } }.run {
        assertEquals(4, said<Said.Count>("quantas noites dormi depois da meia-noite nos últimos 10 dias?").days)
        assertEquals(6, said<Said.Count>("quantas noites dormi antes da meia-noite nos últimos 10 dias?").days)
    }

    @Test
    fun `a word goes by what was usual on each day, asked for all of them at once`() = made {
        each("stress", 20) { ago -> if (ago in 1..4) 60 else 35 }
        hours["stress"] = { day -> Normal(Amount(25.0), Amount(45.0), place = if (day in day(4)..day(1)) Position.ABOVE else Position.WITHIN) }
    }.run {
        val said = said<Said.Count>("quantos dias meu estresse ficou alto nos últimos 20 dias?")
        assertEquals(listOf("12-15", "12-14", "12-13", "12-12"), said.list.map { it.day() })
        assertNull(said.limit)
        // Two, for they are asked by the same 64 days whichever question it is, so that the next one finds them.
        assertEquals(2, normalsAsked.size)
        assertEquals(normalsAsked.distinct(), normalsAsked)
    }

    // ---------------------------------------------------------------- When

    @Test
    fun `the last time, the first time, and how long ago`() = made { each("steps", 60) { ago -> if (ago == 9 || ago == 40) 16_000 else 8_000 } }.run {
        assertEquals("12-07" to 9L, said<Said.When>("quando foi a última vez que dei mais de 15 mil passos?").let { it.row.day() to it.ago })
        assertEquals("11-06" to 40L, said<Said.When>("qual foi o primeiro dia em que dei mais de 15 mil passos?").let { it.row.day() to it.ago })
        val never = said<Said.When>("quando foi a última vez que dei mais de 20 mil passos?")
        assertEquals(listOf(null, null, "12-07"), listOf(never.row, never.ago, never.closest.day()))
    }

    // ---------------------------------------------------------------- In a row

    @Test
    fun `a streak goes on while today isn't over`() = made { goals["steps"] = 8_000.0; each("steps", 30) { ago -> if (ago == 0) 2_000 else if (ago == 6 || ago == 20) 5_000 else 9_000 } }.run {
        val said = said<Said.Streak>("há quantos dias seguidos bato a meta de passos?")
        assertEquals("12-11..12-15 5" to "11-27..12-09 13", said.now.days() to said.longest.days())
        assertEquals(listOf(null, false, null), listOf(said.last, said.lost, said.maybe))
    }

    @Test
    fun `a day that nobody knows of ends a streak, and what it would be without that is told`() = made { each("sleep", 20) { ago -> if (ago == 4) null else if (ago == 12) 300 else 450 } }.run {
        val said = said<Said.Streak>("quantas noites seguidas dormi mais de 7 horas?")
        assertEquals("12-13..12-16 4" to "12-05..12-11 7", said.now.days() to said.longest.days())
        assertEquals("12-05..12-16 12", said.maybe.days())
    }

    @Test
    fun `a streak that ended says whether it is known to have`() {
        fun last(value: Int?) = made { each("sleep", 10) { ago -> if (ago < 2) value else 450 } }.said<Said.Streak>("há quantas noites seguidas durmo mais de 7 horas?").run { listOf(now, last.days(), lost) }
        assertEquals(listOf(null, "12-07..12-14 8", false), last(300))
        assertEquals(listOf(null, "12-07..12-14 8", true), last(null))
    }

    // ---------------------------------------------------------------- Which ones

    @Test
    fun `today may be the most already, but never the least`() = made { each("steps", 20) { ago -> if (ago == 0) 900 else 5_000 + ago * 100 } }.run {
        assertEquals(listOf("11-27", "11-28", "11-29"), said<Said.Rows>("em quais dias eu mais andei em passos?").rows.map { it.day() })
        assertEquals("12-15", said<Said.Rows>("em que dia dei menos passos?").rows.first().day())
        put("steps", today, 30_000)
        assertEquals("12-16", said<Said.Rows>("qual meu recorde de passos?").rows.first().day())
    }

    @Test
    fun `of days as good as each other the last one comes first`() = made { each("sleep", 10) { ago -> if (ago == 3 || ago == 7) 500 else 400 } }.run {
        assertEquals(listOf("12-13", "12-09"), said<Said.Rows>("qual foi a noite que mais dormi?").rows.take(2).map { it.day() })
    }

    @Test
    fun `the best is what is good of the number`() = made { each("resting_hr", 10) { ago -> 50 + ago }; each("hrv", 10) { ago -> 50 + ago } }.run {
        assertEquals("12-16", said<Said.Rows>("qual foi minha melhor frequência de repouso?").rows.first().day())
        assertEquals("12-07", said<Said.Rows>("qual foi minha melhor VFC?").rows.first().day())
    }

    @Test
    fun `a week needs four days of it to be the best one, and its average is what counts`() = made {
        // The week of 6 December has one day of many steps and no other.
        each("steps", 40) { ago -> if (ago in 5..10) null else if (ago == 4) 30_000 else if (ago in 11..17) 9_000 else 7_000 }
    }.run {
        val said = said<Said.Rows>("em que semana andei mais passos?")
        assertEquals("11-29..12-05 9000", said.rows.first().days())
        assertEquals(63_000.0, said.rows.first().also)
        assertEquals(false, said.rows.any { it.day() == "12-06" })
    }

    @Test
    fun `what is measured now and then needs fewer days of a month`() = made {
        for ((date, upper) in listOf("10-05" to 138, "10-15" to 136, "10-25" to 140, "11-05" to 124, "11-15" to 122, "11-25" to 126, "12-05" to 150)) pressure(day(date), 7, upper, 80)
    }.run { assertEquals(listOf("10-01..10-31 138", "11-01..11-30 124"), said<Said.Rows>("em que mês minha pressão foi maior?").rows.map { it.days() }) }

    @Test
    fun `a night goes by the evening it began on`() = made { each("sleep", 84) { ago -> if (LocalDate.ofEpochDay(day(ago)).dayOfWeek == DayOfWeek.SATURDAY) 540 else 420 } }.run {
        // The nights that ended on Saturdays began on Fridays.
        val rows = said<Said.Rows>("em que dia da semana eu durmo mais?").rows
        assertEquals(DayOfWeek.FRIDAY to 540.0, rows.first().run { weekday to amount.value })
        assertEquals(7, rows.size)
    }

    @Test
    fun `each day, and each week, in their order`() = made { each("steps", 20) { ago -> 1_000 * (ago + 1) } }.run {
        assertEquals(listOf("12-13", "12-14", "12-15", "12-16"), said<Said.Rows>("quantos passos dei cada dia dessa semana?").rows.map { it.day() })
        val weeks = said<Said.Rows>("quantos passos dei por semana esse mês?").rows
        // Today, which isn't over, is in no average.
        assertEquals(listOf("11-29..12-05 14000", "12-06..12-12 8000", "12-13..12-16 3000"), weeks.map { it.days() })
    }

    // ---------------------------------------------------------------- Weeks and months

    @Test
    fun `a week is so once it has as much, and isn't before it is over`() = made {
        for (date in listOf("12-13", "12-14", "12-08", "12-10", "12-12", "11-30", "12-02")) workout(day(date), "#1", 40, 7.0)
        put("sleep", day("11-29"), 400)
    }.run {
        val said = said<Said.Count>("em quantas semanas treinei 3 vezes?")
        assertEquals(listOf(1, 2, true), listOf(said.days, said.of, said.open))
        assertEquals("12-06..12-12 3", said.list.single().days())
        workout(today, "#1", 40, 7.0)
        assertEquals(listOf(2, 3, false), said<Said.Count>("em quantas semanas treinei 3 vezes?").run { listOf(days, of, open) })
    }

    @Test
    fun `a week in which a day is missing has at least what is known of it`() = made {
        goals["sleep"] = 420.0
        // Three known nights say nothing of the average of a week.
        each("sleep", 18) { ago -> if (ago in 5..8) null else if (ago > 10) 450 else 400 }
    }.run {
        val said = said<Said.Count>("em quantas semanas bati a meta de sono?")
        assertEquals(listOf("11-29..12-05 450"), said.list.map { it.days() })
        assertEquals(listOf(1, 1, 1, true), listOf(said.days, said.of, said.untold, said.open))
    }

    // ---------------------------------------------------------------- Whether somebody measured it

    @Test
    fun `a day without a measurement is one on which nobody did`() = made { for (ago in listOf(1, 3, 4, 9)) pressure(day(ago), 7, 120, 80); pressure(day(4), 20, 122, 80) }.run {
        val said = said<Said.Count>("em quantos dias medi a pressão nos últimos 10 dias?")
        // Today isn't over.
        assertEquals(listOf(4, 9, true, 5), listOf(said.days, said.of, said.open, said.times))
        assertEquals(5, said<Said.Count>("quantos dias fiquei sem medir a pressão nos últimos 10 dias?").days)
    }

    // ---------------------------------------------------------------- The diary

    @Test
    fun `a tag is of the day it was so, and is told on the morning after`() = made {
        tag(day(1), "alcohol")
        tag(day(2), "!alcohol")
        tag(day("11-30"), "alcohol")
        tag(day("12-06"), "alcohol")
        tag(day("12-05"), "alcohol")
    }.run {
        assertEquals(true, ask("bebi ontem?").check?.so)
        assertEquals(false, ask("bebi na segunda?").check?.so)
        assertEquals(Why.NOT_THEN, said<Said.Nothing>("bebi hoje?").why)
        // The 5th is a Saturday, and the 6th the Sunday that the week of the 12th began on.
        assertEquals(listOf("12-06"), said<Said.Count>("quantos dias bebi semana passada?").list.map { it.day() })
        assertEquals(listOf("12-15", "12-06", "12-05"), said<Said.Count>("quantos dias bebi esse mês?").list.map { it.day() })
        assertEquals("12-15" to 1L, said<Said.When>("quando bebi pela última vez?").let { it.row.day() to it.ago })
    }

    @Test
    fun `noise is of the night, as the sleep is`() = made { tag(day(1), "noise"); tag(day(2), "!noise"); put("sleep", today, 380); put("sleep", day(1), 440) }.run {
        assertEquals("12-16", said<Said.Count>("teve barulho ontem à noite?").list.single().day())
        assertEquals("12-16", said<Said.Count>("quantas noites com barulho tive essa semana?").list.single().day())
    }

    @Test
    fun `what somebody notes in words of their own is counted as well`() = made { tag(day(1), "own:Sauna"); tag(day(3), "own:Sauna"); tag(day(2), "!own:Sauna") }.run {
        assertEquals(listOf("12-15", "12-13"), said<Said.Count>("quantos dias fiz sauna esse mês?").list.map { it.day() })
    }
}
