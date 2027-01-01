package club.touchtech.openmemeband.ui.workouts

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.shownDistance
import club.touchtech.openmemeband.protocol.activity.RacePrediction
import club.touchtech.openmemeband.protocol.activity.WorkoutField
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.roundToInt

/** One number of a workout and, in small print under it, its highest, its best or what it was counted in. */
internal data class Measure(val label: String, val value: String, val note: String? = null)

/** A cadence with its unit: turns of the pedal on a bike, steps everywhere else. */
@Composable
internal fun cadence(sport: Sports.Sport, value: Int): String =
    stringResource(if (sport.gpxType == "cycling") R.string.workouts_value_rpm else R.string.workouts_value_spm, value)

/**
 * The numbers of the workout's own sport. The band fills in only what the sport has, and sends zeros for some of the
 * rest: those stay out. [fields] is empty for a workout that didn't come from the band.
 */
@Composable
internal fun measures(w: HealthStore.Workout, fields: Map<WorkoutField, Double>): List<Measure> {
    val sport = Sports.of(w)
    val distance = w.shownDistance()
    fun sent(field: WorkoutField): Int? = fields[field]?.roundToInt()?.takeIf { it > 0 }

    @Composable
    fun counted(label: Int, field: WorkoutField, note: String? = null) = sent(field)?.let { Measure(stringResource(label), count(it), note) }

    @Composable
    fun highest(value: Int?, average: Int?) = value?.takeIf { it > (average ?: 0) }?.let { stringResource(R.string.wmeasure_max, count(it)) }

    /** "28 a minute · max 34", for what goes under how many there were. */
    @Composable
    fun rates(average: WorkoutField, most: WorkoutField): String? =
        listOfNotNull(sent(average)?.let { stringResource(R.string.wmeasure_per_min, count(it)) }, highest(sent(most), sent(average))).joinToString("\u00A0· ").ifEmpty { null }

    val swolf = sent(WorkoutField.AVG_SWOLF)
    val stride = if (distance != null && sport.pace) w.steps?.takeIf { it > 0 }?.let { distance.toDouble() / it } else null
    val speed = fields[WorkoutField.AVG_SPEED]?.takeIf { it > 0 && distance != null && !sport.pace && sport.gpxType != "swimming" }
    return listOfNotNull(
        counted(R.string.wmeasure_lengths, WorkoutField.LENGTHS, sent(WorkoutField.POOL_LENGTH)?.let { stringResource(R.string.wmeasure_pool, count(it)) }),
        counted(R.string.wmeasure_strokes, WorkoutField.STROKES, rates(WorkoutField.AVG_STROKE_RATE, WorkoutField.MAX_STROKE_RATE)),
        counted(R.string.wmeasure_swolf, WorkoutField.AVG_SWOLF, sent(WorkoutField.BEST_SWOLF)?.takeIf { swolf != null && it < swolf }?.let { stringResource(R.string.wmeasure_best, count(it)) }),
        counted(R.string.wmeasure_rowing, WorkoutField.ROWING_STROKES, rates(WorkoutField.AVG_ROWING_RATE, WorkoutField.MAX_ROWING_RATE)),
        counted(R.string.wmeasure_jumps, WorkoutField.JUMPS, rates(WorkoutField.AVG_JUMP_RATE, WorkoutField.MAX_JUMP_RATE)),
        counted(R.string.wmeasure_interruptions, WorkoutField.JUMP_INTERRUPTIONS),
        counted(R.string.wmeasure_sets, WorkoutField.SETS),
        counted(R.string.wmeasure_punches, WorkoutField.PUNCHES),
        counted(R.string.wmeasure_punches_perfect, WorkoutField.PERFECT_PUNCHES),
        counted(R.string.wmeasure_punches_good, WorkoutField.GOOD_PUNCHES),
        counted(R.string.wmeasure_punches_missed, WorkoutField.MISSED_PUNCHES),
        counted(R.string.wmeasure_throws_light, WorkoutField.LIGHT_THROWS),
        counted(R.string.wmeasure_throws_medium, WorkoutField.MEDIUM_THROWS),
        counted(R.string.wmeasure_throws_hard, WorkoutField.HARD_THROWS),
        speed?.let { avg ->
            val top = fields[WorkoutField.MAX_SPEED]?.takeIf { it > avg }?.let { stringResource(R.string.wmeasure_max, oneDecimal(it)) }
            Measure(stringResource(R.string.wmeasure_speed), stringResource(R.string.traxk_splits_kmh, oneDecimal(avg)), top)
        },
        w.avgCadence?.takeIf { it > 0 }?.let { Measure(stringResource(R.string.h_cadence), cadence(sport, it), highest(sent(WorkoutField.MAX_CADENCE), it)) },
        w.steps?.takeIf { it > 0 }?.let { Measure(stringResource(R.string.h_steps), count(it)) },
        stride?.let { Measure(stringResource(R.string.workouts_stride), stringResource(R.string.workouts_value_m, twoDecimals(it))) },
        sent(WorkoutField.AVG_GROUND_CONTACT)?.let { Measure(stringResource(R.string.wmeasure_ground), stringResource(R.string.wmeasure_ms, count(it))) },
        sent(WorkoutField.FASTEST_PACE)?.takeIf { sport.pace && it < (w.avgPaceS ?: Int.MAX_VALUE) }?.let { Measure(stringResource(R.string.wmeasure_fastest), stringResource(R.string.workouts_value_pace, pace(it))) },
        w.ascentM?.takeIf { it > 0 && sport.outdoor }?.let { up ->
            Measure(stringResource(R.string.h_ascent), stringResource(R.string.workouts_value_m, count(up)), w.descentM?.takeIf { it > 0 }?.let { stringResource(R.string.wmeasure_descent, count(it)) })
        },
        sent(WorkoutField.MAX_ALTITUDE)?.takeIf { sport.outdoor }?.let { top ->
            Measure(stringResource(R.string.wmeasure_top), stringResource(R.string.workouts_value_m, count(top)), sent(WorkoutField.MIN_ALTITUDE)?.takeIf { it < top }?.let { stringResource(R.string.wmeasure_bottom, count(it)) })
        },
    )
}

@Composable
internal fun WorkoutMeasuresCard(cells: List<Measure>, fields: Map<WorkoutField, Double>) {
    Card {
        CardHead(stringResource(R.string.wmeasure_title), null)
        MeasureGrid(cells, maxColumns = 2, labelColor = Omb.colors.textSecondary, valueColor = Omb.colors.text, rowGap = 14.dp)
        val terms = listOfNotNull(
            if (cells.any { it.label == stringResource(R.string.h_cadence) }) stringResource(R.string.wfig_cadence) else null,
            if (cells.any { it.label == stringResource(R.string.workouts_stride) }) stringResource(R.string.wfig_stride) else null,
            if (fields.filled(WorkoutField.AVG_SWOLF)) stringResource(R.string.wmeasure_swolf_how) else null,
            if (fields.filled(WorkoutField.AVG_GROUND_CONTACT)) stringResource(R.string.wmeasure_ground_how) else null,
        )
        if (terms.isNotEmpty()) Explain(*terms.toTypedArray())
    }
}

private fun Map<WorkoutField, Double>.filled(field: WorkoutField) = (this[field] ?: 0.0) > 0

/** The race times the band forecasts. It never says how it gets them, and neither can this card. */
@Composable
internal fun RaceForecastCard(races: List<RacePrediction>) {
    Card {
        CardHead(stringResource(R.string.wrace_title), null, R.drawable.ic_flag, Omb.colors.primary)
        val cells = races.map { race ->
            val name = when (race.metres) {
                HALF_M -> stringResource(R.string.wrace_half)
                MARATHON_M -> stringResource(R.string.wrace_marathon)
                else -> stringResource(R.string.workouts_value_km, count(race.metres / 1000))
            }
            name to clock(race.seconds)
        }
        StatGrid(cells, maxColumns = 2, labelColor = Omb.colors.textSecondary, valueColor = Omb.colors.text, rowGap = 14.dp)
        Text(stringResource(R.string.wrace_how), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    }
}

private const val HALF_M = 21_097
private const val MARATHON_M = 42_195
