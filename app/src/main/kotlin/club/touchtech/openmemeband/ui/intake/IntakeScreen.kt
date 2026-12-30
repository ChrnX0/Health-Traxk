package club.touchtech.openmemeband.ui.intake

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.WristClock
import club.touchtech.openmemeband.health.IntakeStore
import club.touchtech.openmemeband.health.WristQuestionStore
import club.touchtech.openmemeband.protocol.activity.WristQuestions
import club.touchtech.openmemeband.protocol.intake.Intake
import club.touchtech.openmemeband.protocol.intake.IntakeKind
import club.touchtech.openmemeband.protocol.intake.IntakeText
import club.touchtech.openmemeband.protocol.intake.ReadIntake
import club.touchtech.openmemeband.ui.AppMessages
import club.touchtech.openmemeband.ui.alerts.clockText
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbTimePickerDialog
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.today.Shortcuts
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/** How many days of notes the page lists. Older ones stay saved, and count. */
private const val SHOWN_DAYS = 14L

/** Coffee, drink, meal or medicine: one tap notes it with the time of now, or a sentence says it all. */
@Composable
internal fun IntakeScreen() {
    val navigator = nav
    val context = LocalContext.current
    val resources = LocalResources.current
    val messages: AppMessages = viewModel()
    val changed by IntakeStore.changes.collectAsStateWithLifecycle()
    val zone = currentZone()
    val format = timeFormat()
    val all = remember(changed) { IntakeStore.all(context) }
    var written by rememberSaveable { mutableStateOf("") }
    var asked by rememberSaveable { mutableStateOf("") }
    var askedAt by rememberSaveable { mutableLongStateOf(0L) }
    var opened by rememberSaveable { mutableStateOf<Long?>(null) }

    fun at(epoch: Long) = Instant.ofEpochSecond(epoch).atZone(zone)

    fun saved(list: List<Intake>) {
        val text = list.singleOrNull()?.let { resources.getString(R.string.intake_saved, resources.getString(it.kind.title), at(it.at).format(format)) }
            ?: resources.getString(R.string.intake_saved_many, list.size)
        messages.show(text, resources.getString(R.string.intake_undo)) { IntakeStore.remove(context, list.mapTo(HashSet()) { it.id }) }
    }

    fun note(kind: IntakeKind, name: String = "") = saved(listOf(IntakeStore.add(context, kind, System.currentTimeMillis() / 1000, name = name)))

    fun understand(text: String) {
        asked = text
        askedAt = System.currentTimeMillis() / 1000
    }

    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (result.resultCode == Activity.RESULT_OK && heard != null) {
            written = heard
            understand(heard)
        }
    }
    // Read against the moment the question was asked, so turning the phone doesn't move "now".
    val read = remember(asked, askedAt) { if (asked.isEmpty()) emptyList() else IntakeText.read(asked, LocalDateTime.ofInstant(Instant.ofEpochSecond(askedAt), zone)) }

    PushedScreen(stringResource(R.string.intake_title), onBack = { navigator.back() }) {
        item(key = "taps") {
            Shortcuts(IntakeKind.entries.map { kind -> Triple(kind.icon, kind.title, { note(kind) }) })
        }
        val medicines = all.filter { it.kind == IntakeKind.MEDICINE && it.name.isNotEmpty() }.asReversed().distinctBy { it.name.lowercase() }.take(5)
        if (medicines.isNotEmpty()) item(key = "medicines") {
            RowGroup { medicines.forEach { one -> row { NavRow(one.name, stringResource(R.string.intake_medicines), IntakeKind.MEDICINE.icon) { note(IntakeKind.MEDICINE, one.name) } } } }
        }
        item(key = "reminders") { Reminders() }
        item(key = "say") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OmbField(stringResource(R.string.intake_say), written, { written = it }, placeholder = stringResource(R.string.intake_example), max = 120)
                LineButton(stringResource(R.string.intake_read), { understand(written) }, enabled = written.isNotBlank())
                LineButton(stringResource(R.string.intake_mic), { if (!listen(context) { voice.launch(it) }) messages.show(resources.getString(R.string.intake_no_mic)) }, icon = R.drawable.ic_mic)
                if (asked.isNotEmpty() && read.isEmpty()) BodyNote(stringResource(R.string.intake_not_read), Modifier.onPage(), error = true)
            }
        }
        if (read.isNotEmpty()) item(key = "read") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(stringResource(R.string.intake_understood))
                RowGroup {
                    read.forEach { one ->
                        row {
                            val moment = one.at.atZone(zone)
                            NavRow(told(one.kind, one.count, one.name), stringResource(R.string.workouts_day_at, dayName(moment.toLocalDate()), moment.format(format)), one.kind.icon, onClick = null)
                        }
                    }
                }
                LineButton(stringResource(R.string.intake_confirm), {
                    saved(read.map { IntakeStore.add(context, it.kind, it.at.atZone(zone).toEpochSecond(), it.count, it.name) })
                    asked = ""
                    written = ""
                })
            }
        }
        val since = System.currentTimeMillis() / 1000 - SHOWN_DAYS * 86_400
        val days = all.asReversed().filter { it.at >= since }.groupBy { at(it.at).toLocalDate() }
        if (days.isEmpty()) item(key = "empty") { EmptyCard(stringResource(R.string.intake_empty), stringResource(R.string.intake_empty_sub)) }
        days.forEach { (day, notes) ->
            item(key = "title $day") { SectionTitle(dayName(day)) }
            item(key = "day $day") {
                RowGroup {
                    notes.forEach { one -> row { NavRow(told(one.kind, one.count, one.name), at(one.at).format(format), one.kind.icon) { opened = one.id } } }
                }
            }
        }
        item(key = "feeds") { BodyNote(stringResource(R.string.intake_feeds), Modifier.onPage()) }
    }

    opened?.let { id -> all.firstOrNull { it.id == id } }?.let { one -> Change(one, zone, onDismiss = { opened = null }) }
}

/** The medicines to be reminded of each day. The answer "I took it", on the phone or the wrist, notes it. */
@Composable
private fun Reminders() {
    val context = LocalContext.current
    val resources = LocalResources.current
    val changed by WristQuestionStore.changes.collectAsStateWithLifecycle()
    val reminders = remember(changed) { WristQuestionStore.questions(context).filter { it.medicine.isNotEmpty() } }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var allowed by remember { mutableStateOf(WristClock.allowed(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = WristClock.allowed(context) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (reminders.isNotEmpty()) {
            SectionTitle(stringResource(R.string.medicine_reminders))
            RowGroup {
                reminders.forEach { q -> row { NavRow(q.medicine, stringResource(R.string.medicine_daily, clockText(q.minute)), IntakeKind.MEDICINE.icon) { opened = q.id } } }
            }
            if (!allowed) BodyNote(stringResource(R.string.medicine_no_permission), Modifier.onPage(), error = true)
        }
        LineButton(stringResource(R.string.medicine_add), { adding = true }, icon = R.drawable.ic_add)
    }

    if (adding) {
        var name by rememberSaveable { mutableStateOf("") }
        var minute by rememberSaveable { mutableIntStateOf(8 * 60) }
        var picking by rememberSaveable { mutableStateOf(false) }
        OmbSheet({ adding = false }) {
            SheetHead(stringResource(R.string.medicine_add), stringResource(R.string.medicine_daily, clockText(minute)))
            OmbField(stringResource(R.string.medicine_name), name, { name = it }, max = IntakeText.MAX_NAME)
            LineButton(stringResource(R.string.intake_change_time), { picking = true }, icon = R.drawable.ic_schedule)
            LineButton(stringResource(R.string.intake_confirm), {
                val medicine = name.trim()
                val text = resources.getString(R.string.medicine_question, medicine)
                WristQuestionStore.save(context, WristQuestions.Question(UUID.randomUUID().toString(), text, minute, medicine = medicine))
                WristClock.schedule(context)
                adding = false
                if (!allowed && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }, enabled = name.isNotBlank())
            Cancel { adding = false }
        }
        if (picking) OmbTimePickerDialog(minute / 60, minute % 60, onPick = { h, m -> minute = h * 60 + m; picking = false }, onDismiss = { picking = false })
    }

    reminders.firstOrNull { it.id == opened }?.let { q ->
        var picking by rememberSaveable { mutableStateOf(false) }
        OmbSheet({ opened = null }) {
            SheetHead(q.medicine, stringResource(R.string.medicine_daily, clockText(q.minute)))
            LineButton(stringResource(R.string.intake_change_time), { picking = true }, icon = R.drawable.ic_schedule)
            LineButton(stringResource(R.string.medicine_delete), {
                WristQuestionStore.delete(context, q.id)
                WristClock.schedule(context)
                WristClock.withdraw(context, q.id)
                opened = null
            }, icon = R.drawable.ic_delete_outline, erases = true)
            Cancel { opened = null }
        }
        if (picking) {
            OmbTimePickerDialog(q.minute / 60, q.minute % 60, onPick = { h, m ->
                WristQuestionStore.save(context, q.copy(minute = h * 60 + m))
                WristClock.schedule(context)
                picking = false
            }, onDismiss = { picking = false })
        }
    }
}

/** "2× Bebida", "Remédio: losartana". */
@Composable
private fun told(kind: IntakeKind, count: Int, name: String): String {
    val what = stringResource(kind.title).let { if (name.isEmpty()) it else stringResource(R.string.intake_named, it, name) }
    return if (count > 1) stringResource(R.string.intake_times, count, what) else what
}

/** One note: its time, how many, or gone. */
@Composable
private fun Change(one: Intake, zone: ZoneId, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var picking by rememberSaveable { mutableStateOf(false) }
    val moment = Instant.ofEpochSecond(one.at).atZone(zone)
    OmbSheet(onDismiss) {
        SheetHead(told(one.kind, one.count, one.name), stringResource(R.string.workouts_day_at, dayName(moment.toLocalDate()), moment.format(timeFormat())))
        LineButton(stringResource(R.string.intake_change_time), { picking = true }, icon = R.drawable.ic_schedule)
        if (one.count < IntakeText.MAX_COUNT) LineButton(stringResource(R.string.intake_one_more), { IntakeStore.update(context, one.id) { it.copy(count = (it.count + 1).coerceAtMost(IntakeText.MAX_COUNT)) } }, icon = R.drawable.ic_add)
        if (one.count > 1) LineButton(stringResource(R.string.intake_one_less), { IntakeStore.update(context, one.id) { it.copy(count = (it.count - 1).coerceAtLeast(1)) } })
        LineButton(stringResource(R.string.intake_delete), {
            IntakeStore.remove(context, setOf(one.id))
            onDismiss()
        }, icon = R.drawable.ic_delete_outline, erases = true)
        Cancel(onDismiss)
    }
    if (picking) {
        OmbTimePickerDialog(moment.hour, moment.minute, onPick = { hour, minute ->
            var picked = moment.toLocalDate().atTime(hour, minute).atZone(zone)
            // A note is of what was had: a time still to come was the day before.
            if (picked.toEpochSecond() > System.currentTimeMillis() / 1000) picked = picked.minusDays(1)
            IntakeStore.update(context, one.id) { it.copy(at = picked.toEpochSecond()) }
            picking = false
        }, onDismiss = { picking = false })
    }
}

/** Opens the phone's own voice typing, which needs no permission of the microphone here. False when the phone has none. */
private fun listen(context: Context, open: (Intent) -> Unit): Boolean = try {
    open(
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, context.resources.configuration.locales[0].toLanguageTag()),
    )
    true
} catch (_: ActivityNotFoundException) {
    false
}
