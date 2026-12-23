package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.WristQuestions.Answer
import club.touchtech.openmemeband.protocol.activity.WristQuestions.Question
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WristQuestionsTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2026, 12, 22)
    private val q = Question("a", "Creatine?", 8 * 60)

    private fun at(h: Int, m: Int, d: LocalDate = day): ZonedDateTime = d.atTime(h, m).atZone(zone)

    @Test fun `asks once a day, also a little late, but not hours later`() {
        assertTrue(WristQuestions.due(listOf(q), emptyMap(), at(7, 59)).isEmpty())
        assertEquals(day.toEpochDay(), WristQuestions.due(listOf(q), emptyMap(), at(8, 0)).single().day)
        assertEquals(1, WristQuestions.due(listOf(q), mapOf("a" to day.toEpochDay() - 1), at(9, 30)).size)
        assertTrue(WristQuestions.due(listOf(q), mapOf("a" to day.toEpochDay()), at(8, 5)).isEmpty())
        assertTrue(WristQuestions.due(listOf(q), emptyMap(), at(11, 0)).isEmpty())
        assertTrue(WristQuestions.due(listOf(q.copy(on = false)), emptyMap(), at(8, 0)).isEmpty())
        val answer = WristQuestions.Answer("a", day.toEpochDay(), yes = false, at = 0)
        assertTrue(WristQuestions.due(listOf(q), emptyMap(), at(8, 0), listOf(answer)).isEmpty())
        assertEquals(1, WristQuestions.due(listOf(q), emptyMap(), at(8, 0), listOf(answer.copy(day = answer.day - 1), answer.copy(question = "b"))).size)
    }

    @Test fun `a question from before midnight is still about that day`() {
        val late = q.copy(minute = 23 * 60 + 50)
        assertEquals(day.toEpochDay(), WristQuestions.due(listOf(late), emptyMap(), at(0, 10, day.plusDays(1))).single().day)
    }

    @Test fun `the next one is today or tomorrow`() {
        assertEquals(at(8, 0).toEpochSecond(), WristQuestions.next(listOf(q), at(7, 0)))
        assertEquals(at(8, 0, day.plusDays(1)).toEpochSecond(), WristQuestions.next(listOf(q), at(8, 0)))
        assertNull(WristQuestions.next(listOf(q.copy(on = false)), at(7, 0)))
    }

    @Test fun `a day without an answer is not a no`() {
        val today = day.toEpochDay()
        val answers = listOf(Answer("a", today, true, 1), Answer("a", today - 2, false, 1), Answer("a", today - 7, true, 1), Answer("b", today, true, 1))
        assertEquals(1 to 2, WristQuestions.tally(answers, "a", today))
    }
}
