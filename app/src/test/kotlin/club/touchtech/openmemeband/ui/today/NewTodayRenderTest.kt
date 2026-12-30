package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.protocol.activity.DayAhead
import club.touchtech.openmemeband.protocol.activity.DayPace
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.TodayStory
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.ui.colours
import club.touchtech.openmemeband.ui.render
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import club.touchtech.openmemeband.protocol.activity.DayLine
import club.touchtech.openmemeband.protocol.activity.HeartRates
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sin

/** The new Today with made-up days: it draws, in both forms and both themes. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "pt-rBR-w411dp-h2000dp-xhdpi")
class NewTodayRenderTest {
    private val zone = ZoneId.systemDefault()
    private val date = LocalDate.of(2026, 12, 15)
    private fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(zone).toEpochSecond()

    private fun readings(day: LocalDate, shift: Int) = (0 until 1440 step 5).filter { it !in 700..790 || shift != 3 }.map { m ->
        val asleep = m < 400 || m > 1410
        val hr = (if (asleep) 52 else 74) + (6 * sin(m / 90.0 + shift)).toInt() + if (shift == 3 && m in 1080..1130) 60 else 0
        val steps = if (asleep) 0 else if (m in 480..510 || m in 1080..1130) 450 else (m * 7 + shift * 13) % 60
        DayRibbon.Reading(day.atStartOfDay(zone).toEpochSecond() + m * 60L, hr, steps, null)
    }

    private fun page(): TodayPage {
        val days = (1..20L).flatMap { readings(date.minusDays(it), it.toInt()) }
        val night = DayRibbon.Night(at(date.minusDays(1), 23, 20), at(date, 6, 40), false, (0 until 8).map { i ->
            val from = at(date.minusDays(1), 23, 20) + i * 3300L
            SleepSegment(from, from + 3300, listOf(SleepStage.LIGHT, SleepStage.DEEP, SleepStage.LIGHT, SleepStage.REM)[i % 4])
        })
        val workout = DayRibbon.Span(at(date, 18), at(date, 18, 50))
        val normal = DayRibbon.normal(days, emptyList(), emptyList(), zone)
        val ribbon = DayRibbon.build(date, zone, readings(date.minusDays(1), 2) + readings(date, 3), listOf(night), listOf(workout), normal)
        fun vital(metric: NightMetric, value: Double, usual: Double) =
            Vital(metric, value, PersonalRange.of(metric, (0L until 30).map { Reading(it, usual + it % 5 - 2, "band") }))
        return TodayPage(
            date, TodayStory.Facts(sleptMinutes = 384, sleepNormal = TodayStory.Normal(370.0, 412.0, 455.0), alarmAt = at(date.plusDays(1), 6)),
            listOf(vital(NightMetric.SLEEP_MINUTES, 384.0, 412.0), vital(NightMetric.RESTING_HR, 61.0, 54.0), vital(NightMetric.HRV, 41.0, 44.0), vital(NightMetric.SPO2, 97.0, 97.0)),
            30, ribbon, mapOf(workout.start to 1),
            listOf(
                DayAhead.Item(DayAhead.Kind.MEETING, at(date, 16), at(date, 17), "Reunião com o contador"),
                DayAhead.Item(DayAhead.Kind.BEDTIME, at(date, 23, 20)),
                DayAhead.Item(DayAhead.Kind.ALARM, at(date.plusDays(1), 6)),
            ),
            DayPace.of(days, zone), null, false, emptyList(),
            line = line(listOf(night)),
        )
    }

    private fun line(nights: List<DayRibbon.Night>): LineData {
        val days = (1..20L).map { date.minusDays(it) }
        fun rates(of: List<DayRibbon.Reading>) = of.sortedBy { it.time }.let { rows -> HeartRates(rows.map { it.time }.toLongArray(), rows.map { it.hr!! }.toIntArray()) }
        val history = rates(days.flatMapIndexed { i, day -> readings(day, i + 1) })
        return LineData(
            at(date, 0), DayLine.of(date, zone, rates(readings(date, 3))), DayLine.usual(days, zone, history),
            nights.first().let { LineNight(it.start, it.end, it.stages) },
        )
    }

    private fun draw(name: String, dark: Boolean, list: Boolean, now: Long?) = render(name, dark) {
        val p = page()
        val shown = if (now != null) p.ribbon.until(now) else p.ribbon
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StoryCard(p, null, 4_812, null, now)
            DayPulse(p, null, 4_812, null, now, {}, {}, {}, {}, {})
            if (list) {
                LivingList(shown, p.sports, p.ahead, now, "agora, 72 bpm") {}
            } else {
                LivingRibbon(shown, p.sports, if (now != null) p.ahead else emptyList(), now, "agora, 72 bpm") {}
            }
            VitalGrid(p.vitals)
        }
    }

    @Test
    fun `the ribbon draws at every hour`() {
        assertTrue(draw("hoje-manha", false, false, at(date, 8)).colours() > 50)
        assertTrue(draw("hoje-tarde", true, false, at(date, 15)).colours() > 50)
        assertTrue(draw("hoje-noite", false, false, at(date, 22)).colours() > 50)
        assertTrue(draw("hoje-passado", false, false, null).colours() > 50)
    }

    @Test
    @Config(fontScale = 1.5f)
    fun `large text still fits`() {
        assertTrue(draw("hoje-letra-grande", false, false, at(date, 15)).colours() > 50)
    }

    @Test
    fun `the list draws the same day`() {
        assertTrue(draw("hoje-lista", false, true, at(date, 15)).colours() > 20)
    }
}
