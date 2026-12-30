package club.touchtech.openmemeband.ui.cpap

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.CpapWithSleep
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.airsense.AirSenseSettings
import club.touchtech.openmemeband.protocol.airsense.MaskKind
import club.touchtech.openmemeband.protocol.airsense.TherapyMode
import club.touchtech.openmemeband.protocol.cpap.CpapMinute
import club.touchtech.openmemeband.protocol.cpap.byHour
import club.touchtech.openmemeband.protocol.cpap.highestPressure
import club.touchtech.openmemeband.protocol.cpap.over
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.DataTableSheet
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.TableButton
import club.touchtech.openmemeband.ui.components.TableRow
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.shortRange
import club.touchtech.openmemeband.ui.today.timeFormat
import club.touchtech.openmemeband.ui.trends.TimeAxis
import club.touchtech.openmemeband.ui.trends.everyStageLook
import club.touchtech.openmemeband.ui.trends.lengthOf
import club.touchtech.openmemeband.ui.workouts.oneDecimal
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/** The leak from which it is large for a mask of this kind, litres a minute. Null when no published limit is known for it. */
private val MaskKind.leakLimit: Double?
    get() = when (this) {
        MaskKind.NASAL, MaskKind.PILLOWS -> 24.0
        MaskKind.FULL_FACE -> 36.0
        MaskKind.PEDIATRIC -> null
    }

internal fun leakLimit(settings: AirSenseSettings?): Double? = settings?.mask?.leakLimit

private class Lane(val name: String, val values: (CpapMinute) -> Double?, val unit: Int, val tip: Int, val color: Color, val limit: Double? = null)

/** One minute as the chart tells it under a finger. Null when nothing was measured in it. */
@Composable
private fun lineOf(minute: CpapMinute, lanes: List<Lane>, hour: (Long) -> String): String? {
    val parts = lanes.mapNotNull { lane ->
        lane.values(minute)?.let { v ->
            val said = if (lane.tip == R.string.cpap_tip_breaths) v.roundToInt().toString() else stringResource(lane.unit, oneDecimal(v))
            stringResource(lane.tip, said)
        }
    }
    return if (parts.isEmpty()) null else (listOf(hour(minute.time)) + parts).joinToString("\u00A0· ")
}

/** The night by the minute: what the machine measured, over the same hours as the chart above, with the pauses across. */
@Composable
internal fun ColumnScope.CpapMinutes(both: CpapWithSleep, minutes: List<CpapMinute>, settings: AirSenseSettings?, zone: ZoneId) {
    val span = both.hours ?: return
    val c = Omb.colors
    val clock = timeFormat().withZone(zone)
    fun hour(time: Long) = clock.format(Instant.ofEpochSecond(time))
    val limit = leakLimit(settings)
    Said(both, minutes, settings, limit) { hour(it) }
    val lanes = listOf(
        Lane(stringResource(R.string.cpap_lane_pressure), { it.pressure }, R.string.cpap_pressure_value, R.string.cpap_tip_pressure, c.water),
        Lane(stringResource(R.string.cpap_lane_leak), { it.leak }, R.string.cpap_air_value, R.string.cpap_tip_leak, c.heart, limit),
        Lane(stringResource(R.string.cpap_lane_breaths), { it.breaths }, R.string.cpap_breaths_value, R.string.cpap_tip_breaths, c.sleep),
        Lane(stringResource(R.string.cpap_lane_air), { it.ventilation }, R.string.cpap_litres, R.string.cpap_tip_air, c.textSecondary),
    ).filter { lane -> minutes.any { lane.values(it) != null } }
    if (lanes.isEmpty()) return
    val tops = lanes.map { lane -> maxOf(minutes.maxOf { lane.values(it) ?: 0.0 }, lane.limit ?: 0.0).coerceAtLeast(1.0) }
    val under = lanes.map { lane -> minutes.maxOf { lane.values(it) ?: 0.0 }.let { top -> stringResource(R.string.cpap_top, if (lane.tip == R.string.cpap_tip_breaths) top.roundToInt().toString() else oneDecimal(top)) } }
    val laneTall = 56.dp
    val names = labelWidth(lanes.map { it.name } + under, Omb.text.meta).coerceIn(64.dp, 140.dp)
    val total = (span.end - span.start).toFloat()
    fun at(time: Long) = ((time - span.start) / total).coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.width(names)) {
                lanes.forEachIndexed { i, lane ->
                    Box(Modifier.height(laneTall), contentAlignment = Alignment.CenterStart) {
                        Column {
                            Text(lane.name, Modifier.forTheEye(), style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false)
                            Text(under[i], Modifier.forTheEye(), style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            ChartScrub(
                slots = minutes.size,
                name = stringResource(R.string.cpap_minutes_chart),
                tip = { minutes.getOrNull(it)?.let { minute -> lineOf(minute, lanes) { hour(it) } } },
                modifier = Modifier.weight(1f),
                center = { at(minutes[it].time + 30) },
                slotAt = { f -> minutes.indices.minByOrNull { kotlin.math.abs(at(minutes[it].time + 30) - f) } ?: 0 },
                guide = c.text.copy(alpha = 0.5f),
                lead = names + 4.dp,
            ) {
                Canvas(Modifier.fillMaxWidth().height(laneTall * lanes.size)) {
                    val tall = size.height / lanes.size
                    val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
                    lanes.forEachIndexed { row, lane ->
                        fun y(value: Double) = tall * (row + 1) - (tall - 6.dp.toPx()) * (value / tops[row]).toFloat() - 3.dp.toPx()
                        drawLine(c.textSecondary.copy(alpha = 0.2f), Offset(0f, tall * (row + 1)), Offset(size.width, tall * (row + 1)), 1.dp.toPx())
                        lane.limit?.let { drawLine(lane.color.copy(alpha = 0.7f), Offset(0f, y(it)), Offset(size.width, y(it)), 1.dp.toPx(), pathEffect = dash) }
                        // Where a minute is missing, the line is broken.
                        val path = Path()
                        var before: Long? = null
                        minutes.forEach { minute ->
                            val value = lane.values(minute)
                            if (value == null) before = null else {
                                val x = size.width * at(minute.time + 30)
                                if (before == null || minute.time - before!! > 90) path.moveTo(x, y(value)) else path.lineTo(x, y(value))
                                before = minute.time
                            }
                        }
                        drawPath(path, lane.color, style = Stroke(1.5.dp.toPx()))
                    }
                    both.events.forEach { event ->
                        val x = size.width * at(event.time!!)
                        drawLine(c.text.copy(alpha = 0.35f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    }
                }
            }
        }
        TimeAxis(span.start, span.end, zone, clock, Modifier.fillMaxWidth().padding(start = names + 4.dp))
    }
    var table by rememberSaveable { mutableStateOf(false) }
    TableButton({ table = true })
    if (table) {
        val ahead = zone.rules.getOffset(Instant.ofEpochSecond(span.start)).totalSeconds
        val rows = minutes.byHour(ahead).map { row ->
            val said = listOfNotNull(
                row.pressure?.let { stringResource(R.string.cpap_tip_pressure, stringResource(R.string.cpap_pressure_value, oneDecimal(it))) },
                row.leak?.let { stringResource(R.string.cpap_tip_leak, stringResource(R.string.cpap_air_value, oneDecimal(it))) },
                row.breaths?.let { stringResource(R.string.cpap_tip_breaths, stringResource(R.string.cpap_breaths_value, oneDecimal(it))) },
                row.ventilation?.let { stringResource(R.string.cpap_tip_air, stringResource(R.string.cpap_air_value, oneDecimal(it))) },
            ).joinToString("\u00A0· ")
            TableRow(shortRange(hour(row.time), hour(row.time + 3600)), said)
        }
        DataTableSheet(stringResource(R.string.cpap_minutes_table_title), rows) { table = false }
    }
    Explain(stringResource(R.string.cpap_minutes_how))
}

/** What the minutes say, before the chart: when the leak was large, and when the pressure was highest. */
@Composable
private fun Said(both: CpapWithSleep, minutes: List<CpapMinute>, settings: AirSenseSettings?, limit: Double?, hour: (Long) -> String) {
    val c = Omb.colors
    if (limit != null) minutes.over(limit)?.let { over ->
        val rate = stringResource(R.string.cpap_air_value, oneDecimal(limit))
        val said = when {
            // A tenth of the night may be missing and it is still the night; with more gone, only what was measured is told.
            over.minutes == 0 && minutes.count { it.leak != null } * 10 >= (both.night.usageMinutes ?: 0) * 9 -> stringResource(R.string.cpap_leak_stayed, rate)
            over.minutes == 0 -> stringResource(R.string.cpap_leak_stayed_measured, rate)
            over.near == null -> stringResource(R.string.cpap_leak_passed, rate, lengthOf(over.minutes))
            else -> stringResource(R.string.cpap_leak_passed_near, rate, lengthOf(over.minutes), hour(over.near!!))
        }
        Text(said, style = Omb.text.body, color = c.text)
    }
    if (settings?.mode == TherapyMode.AUTOSET || settings?.mode == TherapyMode.AUTOSET_FOR_HER) minutes.highestPressure()?.let { top ->
        val value = stringResource(R.string.cpap_pressure_value, oneDecimal(top.pressure!!))
        val stage = both.stages.firstOrNull { top.time >= it.start && top.time < it.end }?.stage?.takeUnless { it == SleepStage.AWAKE || it == SleepStage.OUT_OF_BED }
        val look = stage?.let { found -> everyStageLook().values.firstOrNull { it.stage == found } }
        val said = if (look == null) stringResource(R.string.cpap_peak, value, hour(top.time))
        else stringResource(R.string.cpap_peak_stage, value, hour(top.time), stringResource(look.label))
        Text(said, style = Omb.text.body, color = c.text)
    }
}
