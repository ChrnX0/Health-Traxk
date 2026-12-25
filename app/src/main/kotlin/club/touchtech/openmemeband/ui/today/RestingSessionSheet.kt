package club.touchtech.openmemeband.ui.today

import android.content.Context
import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.RestingMeasurement
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.settings.ChoicePills
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.delay

/** A local, explicitly saved observation; never changes the band records. */
@Composable
internal fun RestingSessionSheet(health: HealthViewModel, connected: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("resting_session", Context.MODE_PRIVATE) }
    var posture by rememberSaveable { mutableIntStateOf(0) }
    var running by rememberSaveable { mutableStateOf(false) }
    var startedWall by rememberSaveable { mutableLongStateOf(0L) }
    var startedElapsed by rememberSaveable { mutableLongStateOf(0L) }
    var seconds by rememberSaveable { mutableIntStateOf(0) }
    val samples = rememberSaveable(
        saver = listSaver<SnapshotStateList<RestingMeasurement.Sample>, Long>(
            { list -> list.flatMap { listOf(it.epochSeconds, it.bpm.toLong()) } },
            { flat -> flat.chunked(2) { RestingMeasurement.Sample(it[0], it[1].toInt()) }.toMutableStateList() },
        ),
    ) { mutableStateListOf() }
    var savedAt by remember { mutableLongStateOf(prefs.getLong("started", 0L)) }

    LaunchedEffect(running) {
        while (running) {
            seconds = ((SystemClock.elapsedRealtime() - startedElapsed) / 1000).toInt().coerceAtMost(60)
            if (seconds >= 60) running = false else delay(250)
        }
    }
    LaunchedEffect(running, connected) {
        if (running && connected) health.liveUpdates.collect { packet ->
            val bpm = packet.heartRate
            val elapsed = (SystemClock.elapsedRealtime() - startedElapsed) / 1000
            val timestamp = startedWall / 1000 + elapsed
            if (bpm != null && elapsed in 0 until 60 && samples.lastOrNull()?.epochSeconds != timestamp) {
                samples.add(RestingMeasurement.Sample(timestamp, bpm))
            }
        }
    }

    OmbSheet(onDismiss) {
        Text(stringResource(R.string.phase9_rest_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
        Text(stringResource(R.string.phase9_rest_explain), style = Omb.text.body, color = Omb.colors.textSecondary)
        Text(stringResource(R.string.phase9_rest_posture), style = Omb.text.cardTitle, color = Omb.colors.text)
        ChoicePills(
            listOf(0 to stringResource(R.string.phase9_rest_sitting), 1 to stringResource(R.string.phase9_rest_lying)),
            posture, enabled = !running && seconds == 0,
        ) { posture = it }
        if (!connected) Text(stringResource(R.string.phase9_rest_disconnected), style = Omb.text.body, color = Omb.colors.textSecondary)
        Text(stringResource(R.string.phase9_rest_timer, seconds), style = Omb.text.cardTitle, color = Omb.colors.text)
        val validCount = if (startedWall > 0L) RestingMeasurement.summarize(startedWall / 1000, startedWall / 1000 + 60, samples)?.samples ?: 0 else 0
        Text(stringResource(R.string.phase9_rest_updates, validCount), style = Omb.text.body, color = Omb.colors.textSecondary)
        if (!running && seconds == 0) {
            PillButton(stringResource(R.string.phase9_rest_start), {
                samples.clear()
                startedWall = System.currentTimeMillis()
                startedElapsed = SystemClock.elapsedRealtime()
                running = true
            }, Modifier.fillMaxWidth(), large = true, enabled = connected)
        }
        if (running) {
            PillButton(stringResource(R.string.phase9_rest_cancel), { running = false; seconds = 0; samples.clear() }, Modifier.fillMaxWidth(), style = PillStyle.OUTLINED, large = true)
        }
        if (!running && seconds >= 60) {
            val summary = RestingMeasurement.summarize(startedWall / 1000, startedWall / 1000 + 60, samples)
            if (summary == null) Text(stringResource(R.string.phase9_rest_no_data), style = Omb.text.body, color = Omb.colors.textSecondary)
            else {
                WholeText(stringResource(R.string.phase9_rest_result, summary.medianBpm, summary.minimumBpm, summary.maximumBpm), style = Omb.text.body, color = Omb.colors.text)
                Text(stringResource(R.string.phase9_rest_span, summary.observedSeconds), style = Omb.text.body, color = Omb.colors.textSecondary)
                PillButton(stringResource(R.string.phase9_rest_save), {
                    prefs.edit().putLong("started", startedWall).putInt("posture", posture)
                        .putInt("count", summary.samples).putInt("median", summary.medianBpm)
                        .putInt("min", summary.minimumBpm).putInt("max", summary.maximumBpm).putLong("span", summary.observedSeconds).apply()
                    savedAt = startedWall
                    seconds = 0
                    samples.clear()
                }, Modifier.fillMaxWidth(), large = true)
            }
            PillButton(stringResource(R.string.phase9_rest_retry), { seconds = 0; samples.clear() }, Modifier.fillMaxWidth(), style = PillStyle.OUTLINED)
        }
        if (savedAt > 0) {
            val position = stringResource(if (prefs.getInt("posture", 0) == 0) R.string.phase9_rest_sitting else R.string.phase9_rest_lying)
            val whenText = dateTimeText(
                context, savedAt,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH,
            )
            WholeText(stringResource(R.string.phase9_rest_last, whenText, position, prefs.getInt("count", 0), prefs.getInt("median", 0), prefs.getInt("min", 0), prefs.getInt("max", 0)), style = Omb.text.body, color = Omb.colors.textSecondary)
            Text(stringResource(R.string.phase9_rest_span, prefs.getLong("span", 0L)), style = Omb.text.body, color = Omb.colors.textSecondary)
            PillButton(stringResource(R.string.phase9_rest_delete), { prefs.edit().clear().apply(); savedAt = 0L }, style = PillStyle.OUTLINED)
        }
    }
}
