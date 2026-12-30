package club.touchtech.openmemeband.ui.ask

import androidx.activity.compose.setContent
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.ask.About
import club.touchtech.openmemeband.protocol.ask.Amount
import club.touchtech.openmemeband.protocol.ask.Answer
import club.touchtech.openmemeband.protocol.ask.Figure
import club.touchtech.openmemeband.protocol.ask.Question
import club.touchtech.openmemeband.protocol.ask.Row
import club.touchtech.openmemeband.protocol.ask.Said
import club.touchtech.openmemeband.protocol.ask.Side
import club.touchtech.openmemeband.protocol.ask.Want
import club.touchtech.openmemeband.protocol.data.ExternalDays
import club.touchtech.openmemeband.protocol.discovery.TwoMeasures
import club.touchtech.openmemeband.ui.RealApp
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an answer of "Perguntar" puts in words. */
class AskWordsTest : RealApp() {
    private fun words(answer: Answer): Told {
        var said: Told? = null
        activity.setContent { OpenMemeBandTheme(reduceMotion = true) { said = told(answer, emptyMap()) } }
        settle(100)
        return said!!
    }

    private fun String.common() = replace('\u00a0', ' ').replace("\uFEFF", "").replace("\u200B", "")

    @Test
    fun `two that move together tell each side by what was asked about, told apart by the other`() {
        open("en-rUS")
        // Does walking more help me sleep? The nights are of sleep, parted by the steps of the day.
        val question = Question(About.Number("sleep"), Want.TOGETHER, other = About.Number("steps"))
        val told = words(Answer(question, Said.Together(TwoMeasures.Result(TwoMeasures.Kind.TOGETHER, 40, 450.0, 390.0))))
        val rows = told.rows.map { it.first.common().lowercase() to it.second.common() }
        assertTrue("$rows", rows.all { "step" in it.first })
        assertEquals("$rows", listOf("7h 30m", "6h 30m"), rows.map { it.second })
    }

    @Test
    fun `what is more by the time all together shows both times all together`() {
        open("en-rUS")
        val run = About.Workouts("#1", Figure.TIME)
        val sides = listOf(Side(Amount(20.0), 200.0, 10), Side(Amount(60.0), 120.0, 2))
        val told = words(Answer(Question(run, Want.AGAINST, other = About.Workouts("#6", Figure.TIME)), Said.Two(sides[0], sides[1], Amount(80.0), sums = true)))
        val headline = told.headline!!.common()
        assertTrue(headline, "3h 20m" in headline && "2h 00m" in headline)
    }

    @Test
    fun `how long a nap was is written as a length`() {
        open("en-rUS")
        val nap = About.Number("naps")
        val told = words(Answer(Question(nap, Want.TOGETHER, other = About.Number("steps")), Said.Together(TwoMeasures.Result(TwoMeasures.Kind.TOGETHER, 40, 90.0, 30.0))))
        assertEquals(listOf("1h 30m", "30 min"), told.rows.map { it.second.common() })
    }

    @Test
    fun `a report shows every answer it holds, also those that are no single figure`() {
        open("en-rUS")
        val days = Answer(Question(About.Number("steps"), Want.DAYS), Said.Count(3, 7))
        val told = words(Answer(Question(About.Goals, Want.AMOUNT), Said.Report(listOf(days))))
        assertEquals("${told.rows}", 1, told.rows.size)
        assertTrue("${told.rows}", "3" in told.rows.single().second && "7" in told.rows.single().second)
    }

    @Test
    fun `week by week in a report still says what it is of`() {
        open("en-rUS")
        val row = Row(100, 106, amount = Amount(5000.0))
        val weeks = Answer(Question(About.Number("steps"), Want.EACH), Said.Rows(listOf(row)))
        val told = words(Answer(Question(About.Everything, Want.EACH), Said.Report(listOf(weeks))))
        assertTrue("${told.rows}", "step" in told.rows.single().first.lowercase())
    }

    @Test
    fun `a year with nothing known keeps one place in a chart of years`() {
        val year = { y: Int -> ExternalDays.Point(LocalDate.of(y, 1, 1).toEpochDay(), LocalDate.of(y, 12, 31).toEpochDay(), 1.0, null) }
        assertEquals(3, spaced(listOf(year(2023), year(2025))).size)
    }

    @Test
    fun `days that nothing is known of keep their place in the chart`() {
        val of = { day: Long -> ExternalDays.Point(day, day, 1.0, null) }
        assertEquals(listOf(100L, null, null, 103L), spaced(listOf(of(100), of(103))).map { it?.from })
        val week = { from: Long, to: Long -> ExternalDays.Point(from, to, 1.0, null) }
        assertEquals(listOf(100L, null, 110L), spaced(listOf(week(100, 102), week(110, 116))).map { it?.from })
    }
}
