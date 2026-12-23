package club.touchtech.openmemeband.ui.today

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.BedtimeReminder
import club.touchtech.openmemeband.health.recordedSleepMinutes
import club.touchtech.openmemeband.protocol.activity.SleepRoutineComparison
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

@Composable
internal fun BedtimeRoutineSheet(health: HealthViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val nights by health.nights.collectAsStateWithLifecycle()
    var enabled by remember { mutableStateOf(BedtimeReminder.enabled(context)) }
    var minute by rememberSaveable { mutableIntStateOf(BedtimeReminder.minute(context)) }
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val notificationsAvailable = remember(lifecycleState, enabled, permissionDenied) { BedtimeReminder.notificationsAvailable(context) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionDenied = !granted
        if (granted) { BedtimeReminder.set(context, true, minute); enabled = true }
    }
    val comparison = remember(nights) {
        val entries = nights.orEmpty().map { it.session }.filter { !it.nap && it.tz in -64_800..64_800 }
            .map { sleep ->
                val date = Instant.ofEpochSecond(sleep.start).atOffset(ZoneOffset.ofTotalSeconds(sleep.tz)).toLocalDate()
                val duration = sleep.recordedSleepMinutes?.toLong() ?: ((sleep.end - sleep.start) / 60).coerceAtLeast(0)
                SleepRoutineComparison.Start(date, SleepTiming.localMinute(sleep.start, sleep.tz), duration)
            }
        SleepRoutineComparison.compare(LocalDate.now(), entries)
    }
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.phase9_routine_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
        Text(stringResource(R.string.phase9_routine_explain), style = Omb.text.body, color = Omb.colors.textSecondary)
        Text(String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60), style = Omb.text.cardTitle, color = Omb.colors.text)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { minute = Math.floorMod(minute - 60, 1440) }) { Text("−1 h") }
            TextButton(onClick = { minute = Math.floorMod(minute + 60, 1440) }) { Text("+1 h") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { minute = Math.floorMod(minute - 15, 1440) }) { Text("−15 min") }
            TextButton(onClick = { minute = Math.floorMod(minute + 15, 1440) }) { Text("+15 min") }
        }
        if (permissionDenied || (enabled && !notificationsAvailable)) Text(stringResource(R.string.phase9_routine_permission), color = Omb.colors.textSecondary)
        TextButton(onClick = {
            if (Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else { BedtimeReminder.set(context, true, minute); enabled = true }
        }) { Text(stringResource(if (enabled) R.string.phase9_routine_update else R.string.phase9_routine_enable)) }
        if (enabled) TextButton(onClick = { BedtimeReminder.set(context, false, minute); enabled = false }) { Text(stringResource(R.string.phase9_routine_disable)) }
        if (comparison == null) Text(stringResource(R.string.phase9_routine_insufficient), color = Omb.colors.textSecondary)
        else {
            fun clock(value: Int) = String.format(Locale.ROOT, "%02d:%02d", value / 60, value % 60)
            Text(stringResource(R.string.phase9_routine_comparison, clock(comparison.recentMinute), counted(R.plurals.count_nights, comparison.recentNights), clock(comparison.earlierMinute), counted(R.plurals.count_nights, comparison.earlierNights)), color = Omb.colors.text)
            val delta = comparison.differenceMinutes
            Text(if (delta == 0) stringResource(R.string.phase9_routine_same)
                else stringResource(if (delta > 0) R.string.phase9_routine_later else R.string.phase9_routine_earlier, kotlin.math.abs(delta)), color = Omb.colors.text)
            Text(stringResource(R.string.phase9_routine_caveat), color = Omb.colors.textSecondary)
        }
    }
}
