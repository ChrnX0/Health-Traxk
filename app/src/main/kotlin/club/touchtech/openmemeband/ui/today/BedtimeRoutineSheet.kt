package club.touchtech.openmemeband.ui.today

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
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
import club.touchtech.openmemeband.ui.alerts.granted
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.lists.PickerField
import club.touchtech.openmemeband.ui.settings.BodyNote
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
    // Each change counts at once.
    fun set(on: Boolean, at: Int) {
        BedtimeReminder.set(context, on, at)
        enabled = on
        minute = at
    }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val notificationsAvailable = remember(lifecycleState, enabled, permissionDenied) { BedtimeReminder.notificationsAvailable(context) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionDenied = !granted
        if (granted) set(true, minute)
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
        SheetHead(stringResource(R.string.phase9_routine_title), stringResource(R.string.phase9_routine_explain))
        RowGroup {
            row {
                SwitchListRow(stringResource(R.string.phase9_routine_channel), checked = enabled, icon = R.drawable.ic_bedtime) { on ->
                    if (on && Build.VERSION.SDK_INT >= 33 && !context.granted(Manifest.permission.POST_NOTIFICATIONS)) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else set(on, minute)
                }
            }
        }
        if (permissionDenied || (enabled && !notificationsAvailable)) BodyNote(stringResource(R.string.phase9_routine_permission))
        PickerField(stringResource(R.string.phase9_routine_time), time(minute), R.drawable.ic_schedule, { picking = true }, Modifier.fillMaxWidth())
        lately?.let { BedtimeCard(it) }
    }
    if (picking) {
        TimePickerDialog(
            minute = minute,
            onPick = {
                set(enabled, it)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}
