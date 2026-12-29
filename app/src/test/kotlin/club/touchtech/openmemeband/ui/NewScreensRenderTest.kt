package club.touchtech.openmemeband.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.protocol.activity.DayAhead
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.RibbonField
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.StrengthRecords
import club.touchtech.openmemeband.protocol.activity.TodayStory
import club.touchtech.openmemeband.protocol.activity.WorkoutStory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.ui.discoveries.Answer
import club.touchtech.openmemeband.ui.discoveries.ExplorerData
import club.touchtech.openmemeband.ui.discoveries.Measure
import club.touchtech.openmemeband.ui.discoveries.MeasurePair
import club.touchtech.openmemeband.ui.discoveries.PairChart
import club.touchtech.openmemeband.ui.ribbon.Field
import club.touchtech.openmemeband.ui.ribbon.FieldSpan
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.today.AlarmMove
import club.touchtech.openmemeband.ui.today.LivingRibbon
import club.touchtech.openmemeband.ui.today.Vital
import club.touchtech.openmemeband.ui.trends.NightStory
import club.touchtech.openmemeband.ui.trends.NightStoryCards
import club.touchtech.openmemeband.ui.workouts.LiftedExercise
import club.touchtech.openmemeband.ui.workouts.WorkoutConclusion
import club.touchtech.openmemeband.ui.workouts.WorkoutLifts
import club.touchtech.openmemeband.ui.workouts.WorkoutRibbon
import club.touchtech.openmemeband.ui.workouts.WorkoutStoryPage
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sin
import kotlin.random.Random

/** The night, a workout, days side by side and the explorer, with made-up numbers. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "pt-rBR-w411dp-h2000dp-xhdpi")
class NewScreensRenderTest {
    private val zone = ZoneId.systemDefault()
    private val date = LocalDate.of(2026, 12, 15)
    private val random = Random(3)

    private fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(zone).toEpochSecond()

    private fun readings(day: LocalDate, step: Int, odd: Boolean = false) = (0 until 1440 step step).map { m ->
        val asleep = m < 400
        val hr = (if (asleep) 52 else 74) + (5 * sin(m / 90.0)).toInt() + random.nextInt(-3, 4) + if (odd && m in 1080..1200) 45 else 0
        DayRibbon.Reading(at(day, 0) + m * 60L, hr, if (asleep) 0 else random.nextInt(0, step * 40), null)
    }

    private fun night(day: LocalDate) = DayRibbon.Night(at(day, 0, 10), at(day, 6, 40), false, (0 until 6).map { i ->
        val from = at(day, 0, 10) + i * 3_900L
        SleepSegment(from, from + 3_900, listOf(SleepStage.LIGHT, SleepStage.DEEP, SleepStage.REM)[i % 3])
    })

    private fun ribbon(): DayRibbon.Day {
        val before = (1..20L).flatMap { readings(date.minusDays(it), 10) }
        val nights = (0..20L).map { night(date.minusDays(it)) }
        return DayRibbon.build(date, zone, readings(date, 5), nights, emptyList(), DayRibbon.normal(before, nights, emptyList(), zone))
    }

    private fun field(span: FieldSpan): List<RibbonField.Column> {
        val window = span.window(date, 0)
        val days = generateSequence(window.start) { it.plusDays(1) }.takeWhile { it <= window.endInclusive }.toList()
        val read = days.flatMapIndexed { i, d -> if (i % 40 == 17) emptyList() else readings(d, 30, odd = i % 6 == 2) }
        val nights = days.map(::night)
        return RibbonField.build(window.start, window.endInclusive, read, nights, emptyList(), zone)
    }

    @Test
    fun `days side by side`() {
        FieldSpan.entries.forEach { span ->
            val columns = field(span)
            assertTrue(span.name, render("dias-${span.name.lowercase()}", dark = span == FieldSpan.MONTH) { SettingsCard(null) { Field(columns) {} } }.colours() > 20)
        }
    }

    @Test
    fun `two measures together`() {
        val steps = (0L until 365).associate { date.toEpochDay() - it to 4_000.0 + random.nextInt(9_000) }
        val sleep = steps.entries.filter { it.key % 9 != 0L }.associate { it.key + 1 to 330 + it.value / 90 + random.nextInt(60) }
        val data = ExplorerData(date, Measure.entries.associateWith { m -> if (m == Measure.STEPS) steps else if (m == Measure.SLEEP) sleep else emptyMap() })
        val linked = MeasurePair.of(data, Measure.STEPS, Measure.SLEEP, 90, 1)
        val empty = MeasurePair.of(data, Measure.STEPS, Measure.HRV, 90, 0)
        val drawn = render("explorador") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Answer(linked)
                SettingsCard(null) { PairChart(linked) }
                Answer(empty)
            }
        }
        assertTrue(drawn.colours() > 20)
    }

    @Test
    fun `the alarm while it is moved`() {
        val now = at(date, 21)
        val drawn = render("hoje-despertador") {
            LivingRibbon(
                ribbon().until(now), emptyMap(),
                listOf(DayAhead.Item(DayAhead.Kind.BEDTIME, at(date, 23, 20)), DayAhead.Item(DayAhead.Kind.ALARM, at(date.plusDays(1), 5, 40))),
                now, "agora", alarm = AlarmMove("40 min a menos que o normal", {}, {}, {}),
            ) {}
        }
        assertTrue(drawn.colours() > 50)
    }

    @Test
    fun `the night and the workout`() {
        fun vital(metric: NightMetric, value: Double, usual: Double) =
            Vital(metric, value, PersonalRange.of(metric, (0L until 30).map { Reading(it, usual + it % 5 - 2, "band") }))
        val story = NightStory(
            TodayStory.past(TodayStory.Facts(sleptMinutes = 390, sleepNormal = TodayStory.Normal(400.0, 430.0, 460.0))),
            listOf(vital(NightMetric.RESTING_HR, 61.0, 54.0), vital(NightMetric.HRV, 41.0, 44.0), vital(NightMetric.BREATHING, 14.2, 14.0)),
            NightStory.Resemblance(SleepDiaryStore.Factor.entries.first().key, 4, 5),
            ribbon().between(at(date, 0), at(date, 7)),
        )
        assertTrue(render("sono") { NightStoryCards(story, zone) }.colours() > 50)

        val start = at(date, 18)
        val efforts = (0 until 40).map { DayRibbon.Effort(start + it * 60L, 120 + (25 * sin(it / 5.0)).toInt(), 140 + it % 20) }
        val sets = listOf(StrengthLog.Entry(10, 40.0, start), StrengthLog.Entry(8, 45.0, start + 120))
        val page = WorkoutStoryPage(
            WorkoutStory.Story(WorkoutStory.Kind.FASTER_SAME_HEART, 342, 358, 6),
            DayRibbon.workout(date, start, start + 2_400, efforts, 130), true,
            listOf(LiftedExercise("Supino", sets, sets.map { it.copy(reps = it.reps - 1) }, listOf(StrengthRecords.Kind.LOAD), start, 142)), at(date.plusDays(1), 14),
        )
        assertTrue(render("treino", dark = true) {
            Column {
                WorkoutConclusion(page, zone)
                WorkoutRibbon(page.ribbon!!, page, 2_400)
                WorkoutLifts(page.lifts, zone, onSession = {}) {}
            }
        }.colours() > 50)
    }
}
