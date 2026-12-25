package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.WorkoutFalls
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.PulseFalls
import club.touchtech.openmemeband.protocol.activity.UsualDrop
import club.touchtech.openmemeband.protocol.activity.WorkoutStory
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Columns
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.standingOut
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.trends.SealedTitle
import java.time.ZoneId

/** How far the heart rate fell in the workouts like one and in that one, the last of [each] (when it began, bpm), against the [usual] of the others. */
internal data class DropsAlike(val usual: UsualDrop, val each: List<Pair<Long, Int>>) {
    companion object {
        /** Null when nothing in [mine] can be compared, or when too few of the [others] can be to call anything usual. */
        fun of(mine: WorkoutStory.Effort, others: List<WorkoutStory.Effort>): DropsAlike? {
            val drop = mine.drop ?: return null
            val like = others.sortedBy { it.start }.mapNotNull { o -> o.drop?.takeIf(drop::isLike)?.let { o.start to it } }
            return UsualDrop.of(drop, like.map { it.second })?.let { usual -> DropsAlike(usual, (like + (mine.start to drop)).map { (at, it) -> at to it.bpm }) }
        }
    }
}

/**
 * How far the heart rate came down in a minute: in the rests of the workout that began at [begin], after its end, and in the workouts like it. The
 * number on top is the one the workouts are compared by, when something was read closely enough for that.
 */
@Composable
internal fun WorkoutFallsCard(falls: WorkoutFalls, begin: Long, alike: DropsAlike?, zone: ZoneId) {
    val c = Omb.colors
    val title = stringResource(R.string.wfall_title)
    val rests = falls.rests?.rests.orEmpty()
    val usual = falls.rests?.usual
    val biggest = falls.rests?.biggest
    // A few rests say less than the minute after the end, once that one was read to the second.
    val inRests = usual?.bpm ?: biggest?.drop?.takeIf { falls.drop == null }
    val after = listOf(1 to falls.after?.oneMinute, 2 to falls.after?.twoMinutes).mapNotNull { (minutes, drop) -> drop?.let { minutes to it } }
    val ended = after.map { (minutes, drop) -> stringResource(if (drop.exact) R.string.workouts_value_bpm else R.string.wfall_about, drop.bpm) to formatMinutes(minutes) }

    fun at(r: PulseFalls.Rest) = clock((r.at - begin).toInt())

    @Composable
    fun told(r: PulseFalls.Rest) = stringResource(R.string.workouts_value_level, at(r), stringResource(R.string.wfall_rest, r.drop, r.fromBpm, r.toBpm))
    Column(
        Modifier.fillMaxWidth().chartCard(OmbShapes.group).clip(OmbShapes.group).background(c.surfaceContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SealedTitle(R.drawable.ic_favorite, title, c.heart, falls.rests?.quality?.takeIf { inRests != null })
        if (inRests != null) {
            Figure(stringResource(R.string.workouts_value_bpm, inRests), formatMinutes(1))
            Note(
                when {
                    usual != null -> stringResource(R.string.wfall_usual_rest, rests.size)
                    rests.size > 1 -> stringResource(R.string.wfall_biggest_rest, rests.size)
                    else -> stringResource(R.string.wfall_one_rest)
                },
            )
        } else {
            ended.firstOrNull()?.let { (drop, time) ->
                Figure(drop, time)
                Note(stringResource(R.string.wfall_after))
            }
            ended.getOrNull(1)?.let { (drop, time) -> Note(stringResource(R.string.wfall_after_in, time, drop)) }
        }
        if (usual != null && biggest != null) {
            ChartScrub(slots = rests.size, name = title, tip = { i -> rests.getOrNull(i)?.let { told(it) } }, modifier = Modifier.fillMaxWidth(), mirrorInRtl = true) { picked ->
                Bars(rests.map { it.drop }, biggest.drop, rests.indexOf(biggest), picked)
            }
            LabelsAlong(listOf(at(rests.first()), at(rests.last())), Omb.text.meta, c.textSecondary)
            Note(stringResource(R.string.wfall_biggest, biggest.drop, at(biggest)))
        } else if (rests.isNotEmpty()) {
            if (inRests == null) Text(stringResource(R.string.wfall_rests), style = Omb.text.chip, color = c.text)
            rests.forEach { Note(told(it)) }
        }
        if (inRests != null) when (ended.size) {
            1 -> Note(stringResource(R.string.wfall_after_one, ended[0].first, ended[0].second))
            2 -> Note(stringResource(R.string.wfall_after_both, ended[0].first, ended[0].second, ended[1].first, ended[1].second))
        }
        if (alike != null) Alike(alike, zone)
        Explain(
            *listOfNotNull(
                if (rests.isEmpty()) null else stringResource(R.string.wfall_how_rests),
                if (usual == null) null else stringResource(R.string.wfall_how_usual, rests.size),
                falls.rests?.quality?.takeIf { rests.isNotEmpty() && it.grade != MetricQuality.Grade.GOOD }?.let { stringResource(R.string.wfall_how_part, it.coveragePercent) },
                if (after.none { (_, drop) -> drop.exact }) null else stringResource(R.string.wfall_how_heard),
                if (after.all { (_, drop) -> drop.exact }) null else stringResource(R.string.wfall_how_after),
                if (alike == null) null else stringResource(R.string.wfall_how_alike),
                stringResource(R.string.wfall_how_limits),
            ).toTypedArray(),
        )
    }
}

@Composable
private fun Figure(drop: String, time: String) =
    Text(stringResource(R.string.wfall_down, drop, time).replaceFirstChar(Char::uppercase), style = Omb.text.figureS, color = Omb.colors.text)

@Composable
internal fun Note(text: String) = WholeText(text, style = Omb.text.rowSub, color = Omb.colors.textSecondary)

/** One bar for each of [drops], as shares of [top]. The [strong] one stands out. */
@Composable
private fun Bars(drops: List<Int>, top: Int, strong: Int, picked: Int?, line: Int? = null) {
    val heart = Omb.colors.heart
    Columns(drops.size, 72.dp, 2.dp, line = line?.let { it / top.toFloat() }) { i ->
        listOf(drops[i] / top.toFloat() to heart.standingOut(i == strong, i == picked, picked != null))
    }
}

/** This workout is the last bar; the line across is the usual of the others. */
@Composable
private fun Alike(alike: DropsAlike, zone: ZoneId) {
    val c = Omb.colors
    val title = stringResource(R.string.wfall_alike)
    val each = alike.each
    Text(title, style = Omb.text.chip, color = c.text)
    ChartScrub(
        slots = each.size,
        name = title,
        tip = { i -> each.getOrNull(i)?.let { (at, bpm) -> stringResource(R.string.workouts_value_level, dayName(at, zone), stringResource(R.string.workouts_value_bpm, bpm)) } },
        modifier = Modifier.fillMaxWidth(),
        mirrorInRtl = true,
    ) { picked ->
        Bars(each.map { it.second }, maxOf(each.maxOf { it.second }, alike.usual.bpm), each.lastIndex, picked, line = alike.usual.bpm)
    }
    LabelsAlong(listOf(dayName(each.first().first, zone), stringResource(R.string.wfall_this)), Omb.text.meta, c.textSecondary)
    Note(stringResource(R.string.wcal_usual, stringResource(R.string.workouts_value_bpm, alike.usual.bpm), counted(R.plurals.count_workouts, alike.usual.workouts)))
}
