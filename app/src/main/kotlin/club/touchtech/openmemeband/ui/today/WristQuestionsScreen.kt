package club.touchtech.openmemeband.ui.today

import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.PillStyle
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.WristClock
import club.touchtech.openmemeband.health.WristQuestionStore
import club.touchtech.openmemeband.protocol.activity.WristQuestions
import club.touchtech.openmemeband.protocol.features.DayTime
import club.touchtech.openmemeband.ui.alerts.clockText
import club.touchtech.openmemeband.ui.band.is24Hour
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.lists.PickTimeDialog
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.Labelled
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.lists.PickerField
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.InnerDivider
import club.touchtech.openmemeband.ui.settings.InnerGroup
import club.touchtech.openmemeband.ui.settings.InnerSwitch
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.settings.TimePickRow
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.LocalTime
import java.util.UUID

private const val TEXT_MAX = 60

/** Daily questions answered with one tap on the band or the phone. A day without an answer stays unknown. */
@Composable
internal fun WristQuestionsScreen() {
    val n = nav
    val context = LocalContext.current
    val changed by WristQuestionStore.changes.collectAsStateWithLifecycle()
    val questions = remember(changed) { WristQuestionStore.questions(context) }
    val answers = remember(changed) { WristQuestionStore.answers(context) }
    val today = currentDate()
    var text by rememberSaveable { mutableStateOf("") }
    var minute by rememberSaveable { mutableIntStateOf(9 * 60) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var allowed by remember { mutableStateOf(WristClock.allowed(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = WristClock.allowed(context) }

    fun save(q: WristQuestions.Question) {
        WristQuestionStore.save(context, q)
        WristClock.schedule(context)
        if (!q.on) WristClock.withdraw(context, q.id)
    }

    PushedScreen(stringResource(R.string.wrist_title), onBack = { n.back() }) {
        questions.forEach { q ->
            item(key = q.id) {
                val (yes, answered) = WristQuestions.tally(answers, q.id, today.toEpochDay())
                SettingsCard(q.text) {
                    Labelled(stringResource(R.string.h_today)) {
                        val now = answers.firstOrNull { it.question == q.id && it.day == today.toEpochDay() }?.yes
                        ChoicePills(
                            listOf(true to stringResource(R.string.wrist_yes), false to stringResource(R.string.wrist_no), null to stringResource(R.string.wrist_unanswered)), now,
                        ) { WristClock.answer(context, q.id, today.toEpochDay(), it) }
                    }
                    BodyNote(
                        if (answered == 0) stringResource(R.string.wrist_none_yet) else stringResource(R.string.wrist_week, yes, counted(R.plurals.count_days, answered)),
                    )
                    InnerGroup {
                        InnerSwitch(stringResource(R.string.wrist_ask), null, q.on) { save(q.copy(on = it)) }
                        InnerDivider()
                        TimePickRow(stringResource(R.string.wrist_every_day), DayTime(q.minute / 60, q.minute % 60)) { save(q.copy(minute = it.hour * 60 + it.minute)) }
                    }
                    PillButton(stringResource(R.string.alarms_delete), { deleting = q.id }, Modifier.inLine(), PillStyle.TEXT, content = Omb.colors.onRoseContainer)
                }
            }
        }
        item(key = "new") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionTitle(stringResource(R.string.wrist_new))
                val asked = questions.any { it.text.trim().equals(text.trim(), ignoreCase = true) }
                OmbField(
                    stringResource(R.string.wrist_text), text, { text = it }, placeholder = stringResource(R.string.wrist_example), max = TEXT_MAX,
                    error = if (asked) stringResource(R.string.wrist_already) else null,
                )
                PickerField(stringResource(R.string.wrist_every_day), clockText(minute), R.drawable.ic_schedule, { picking = true }, Modifier.fillMaxWidth())
                PillButton(stringResource(R.string.wrist_add), {
                    save(WristQuestions.Question(UUID.randomUUID().toString(), text.trim(), minute))
                    text = ""
                    if (!allowed && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }, Modifier.fillMaxWidth(), large = true, enabled = text.isNotBlank() && !asked)
            }
        }
        if (!allowed && questions.isNotEmpty()) item(key = "permission") { Footnote(stringResource(R.string.wrist_no_permission)) }
        item(key = "how") { Footnote(stringResource(R.string.wrist_how)) }
    }
    if (picking) PickTimeDialog(LocalTime.of(minute / 60, minute % 60), is24Hour(), { minute = it.hour * 60 + it.minute }) { picking = false }
    deleting?.let { id ->
        ConfirmDialog(
            question = stringResource(R.string.wrist_delete),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                deleting = null
                WristQuestionStore.delete(context, id)
                WristClock.schedule(context)
                WristClock.withdraw(context, id)
            },
            onDismiss = { deleting = null },
        )
    }
}
