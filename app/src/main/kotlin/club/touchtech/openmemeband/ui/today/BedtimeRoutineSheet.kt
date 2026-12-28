package club.touchtech.openmemeband.ui.today

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.BedtimeReminder
import club.touchtech.openmemeband.health.NightHabits
import club.touchtech.openmemeband.health.UsualChanges
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.ui.alerts.TimePickerDialog
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.lists.PickerField
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.BedtimeCard
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun BedtimeRoutineSheet(health: HealthViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(BedtimeReminder.enabled(context)) }
    var minute by rememberSaveable { mutableIntStateOf(BedtimeReminder.minute(context)) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val notificationsAvailable = remember(lifecycleState, enabled, permissionDenied) { BedtimeReminder.notificationsAvailable(context) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionDenied = !granted
        if (granted) { BedtimeReminder.set(context, true, minute); enabled = true }
    }
    val today = currentDate()
    val clock = timeFormat()
    fun time(minute: Int) = clock.format(LocalTime.ofSecondOfDay(minute * 60L))
    val zone = currentZone()
    val stored by health.store.changes.collectAsStateWithLifecycle(0L)
    val said by UsualChanges.flow.collectAsStateWithLifecycle(UsualChanges.now)
    val lately by produceState<Habits.Found?>(null, stored, said, today, zone) {
        value = withContext(Dispatchers.IO) { NightHabits.lately(context, health.store, today, zone, everyNight = false) }
    }
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.phase9_routine_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
        Text(stringResource(R.string.phase9_routine_explain), style = Omb.text.body, color = Omb.colors.textSecondary)
        PickerField(stringResource(R.string.phase9_routine_time), time(minute), R.drawable.ic_schedule, { picking = true }, Modifier.fillMaxWidth())
        if (permissionDenied || (enabled && !notificationsAvailable)) Text(stringResource(R.string.phase9_routine_permission), color = Omb.colors.textSecondary)
        TextButton(onClick = {
            if (Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else { BedtimeReminder.set(context, true, minute); enabled = true }
        }, Modifier.inLine()) { Text(stringResource(if (enabled) R.string.phase9_routine_update else R.string.phase9_routine_enable)) }
        if (enabled) TextButton(onClick = { BedtimeReminder.set(context, false, minute); enabled = false }, Modifier.inLine()) { Text(stringResource(R.string.phase9_routine_disable)) }
        lately?.let { BedtimeCard(it) }
    }
    if (picking) {
        TimePickerDialog(
            minute = minute,
            onPick = {
                minute = it
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}
