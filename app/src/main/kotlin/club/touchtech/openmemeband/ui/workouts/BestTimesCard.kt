package club.touchtech.openmemeband.ui.workouts

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.BestTimes
import club.touchtech.openmemeband.protocol.activity.BestTimes.Distance
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.theme.Omb

/** In how long the usual distances were gone within a workout, and where in it. */
@Composable
internal fun BestTimesCard(times: List<BestTimes.Time>) = Card {
    CardHead(stringResource(R.string.times_title), null, R.drawable.ic_timer, Omb.colors.move)
    MeasureGrid(
        times.map { t ->
            val from = if (t.start < FROM_START_M) stringResource(R.string.times_from_start) else stringResource(R.string.times_from, km(t.start))
            Measure(name(t.distance), clock(t.seconds), listOfNotNull(from, t.drop?.let { down(it) }).joinToString("\u00A0· "))
        },
        maxColumns = times.size.coerceAtMost(2), labelColor = Omb.colors.textSecondary, valueColor = Omb.colors.text, rowGap = 14.dp,
    )
    Explain(
        stringResource(R.string.times_how_stretch), stringResource(R.string.times_how_stops), stringResource(R.string.times_how_whole),
        stringResource(R.string.times_how_wrong), stringResource(R.string.times_how_down),
    )
}

/** "5 km", "Half marathon". */
@Composable
private fun name(distance: Distance): String = when (distance) {
    Distance.HALF_MARATHON -> stringResource(R.string.wrace_half)
    Distance.MARATHON -> stringResource(R.string.wrace_marathon)
    else -> stringResource(R.string.workouts_value_km, count(distance.km))
}

/** "Fastest 5 km", "Fastest half marathon". */
@Composable
internal fun fastest(distance: Distance): String = when (distance) {
    Distance.HALF_MARATHON -> stringResource(R.string.records_fastest_half)
    Distance.MARATHON -> stringResource(R.string.records_fastest_marathon)
    else -> counted(R.plurals.records_fastest, distance.km)
}

/** How far down a stretch went, which makes it faster than the same one on the level. */
@Composable
internal fun down(metres: Int): String = stringResource(R.string.times_down, count(metres))

private val Distance.km get() = (metres / 1000).toInt()

/** Less than this would read "from km 0.0". */
private const val FROM_START_M = 50
