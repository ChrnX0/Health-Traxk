package club.touchtech.openmemeband.ui.rules

import android.Manifest
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.AutomationNotifier
import club.touchtech.openmemeband.features.Automations
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationProof
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Screen
import club.touchtech.openmemeband.protocol.rules.Trigger
import club.touchtech.openmemeband.ui.alerts.Access
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.alerts.WordsField
import club.touchtech.openmemeband.ui.alerts.granted
import club.touchtech.openmemeband.ui.alerts.openAppInfo
import club.touchtech.openmemeband.ui.alerts.openNotificationSettings
import club.touchtech.openmemeband.ui.alerts.rememberResumeTick
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import java.util.UUID

private val LEADS = listOf(5, 10, 15, 30)
private val LIMITS = listOf(100, 110, 120)
private val STILLS = listOf(5, 10)
private val STATES = listOf(Trigger.FellAsleep, Trigger.TookOff, Trigger.WorkoutStarted)

private fun newId() = UUID.randomUUID().toString()

private fun Automations.change(id: String, change: (AutomationRule) -> AutomationRule) =
    edit { rules -> rules.map { if (it.id == id) change(it) else it } }

/** The user's rules, each a sentence whose words can be tapped, with what it has really done under it. */
@Composable
internal fun AutomationsScreen(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val automations = features.automations
    val view by automations.view.collectAsStateWithLifecycle()
    val settings by features.settings.collectAsStateWithLifecycle()
    val support by features.bandSupport.collectAsStateWithLifecycle()
    val untold = untold(support)
    val templates = ruleTemplates.filter { (trigger, _) -> trigger.kind !in untold }
    var adding by rememberSaveable { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<Pair<String, Slot>?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val rules = view?.rules.orEmpty()

    PushedScreen(stringResource(R.string.rules_title), onBack = { navigator.back() }, subtitle = stringResource(R.string.rules_sub).takeIf { rules.isNotEmpty() }) {
        val v = view ?: return@PushedScreen
        if (v.rules.isEmpty()) {
            item(key = "empty") {
                SettingsCard(stringResource(R.string.ux_rules_empty_title)) { BodyNote(stringResource(R.string.rules_empty)) }
            }
        }
        items(v.rules, key = { it.id }) { rule ->
            RuleCard(
                rule = rule,
                proof = AutomationProof.of(rule, v.state, v.log, v.trials?.of(rule.trigger.kind), untold),
                settings = settings,
                onWord = { open = rule.id to it },
                onEnabled = { on -> automations.change(rule.id) { it.copy(enabled = on) } },
                onDelete = { deleting = rule.id },
                onCalendar = automations::checkMeetings,
            )
        }
        val add = { trigger: Trigger, action: Action -> automations.edit { it + AutomationRule(newId(), trigger, action) } }
        // With no rule yet the ready ones are the screen: a tap is enough, no button and sheet in between.
        if (v.rules.isEmpty()) {
            item(key = "ready") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionTitle(stringResource(R.string.ux_rules_ready))
                    Templates(templates, add)
                    Footnote(stringResource(R.string.ux_rules_ready_sub))
                }
            }
        } else {
            item(key = "add") {
                PillButton(stringResource(R.string.rules_add), { adding = true }, Modifier.fillMaxWidth(), large = true, icon = R.drawable.ic_add)
            }
        }
        item(key = "notes") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val kinds = v.rules.map { it.trigger.kind }
                if (v.rules.any { it.action is Action.LetThrough }) Footnote(stringResource(R.string.rules_note_held))
                if (kinds.any { it in AutomationProof.NEEDS_TRIAL && it !in untold }) {
                    Footnote(stringResource(if (Trigger.Kind.TOOK_OFF in untold) R.string.rules_note_trial_sleep else R.string.rules_note_trial))
                }
                if (Trigger.Kind.BEFORE_MEETING in kinds) Footnote(stringResource(R.string.rules_note_meeting))
                if (Trigger.Kind.HEART_HIGH in kinds) Footnote(stringResource(R.string.rules_note_heart))
            }
        }
    }

    if (adding) {
        AddSheet(templates, rules, onDismiss = { adding = false }) { trigger, action ->
            adding = false
            automations.edit { it + AutomationRule(newId(), trigger, action) }
        }
    }
    open?.let { (id, slot) ->
        val rule = rules.firstOrNull { it.id == id }
        if (rule != null) WordSheet(rule, slot, untold, { change -> automations.change(id, change) }) { open = null }
    }
    deleting?.let { id ->
        // The whole sentence: two rules may begin alike.
        val rule = rules.firstOrNull { it.id == id } ?: return@let
        ConfirmDialog(
            question = stringResource(R.string.rules_delete_question, rulePieces(rule).joinToString("") { it.text }.trimEnd('.')),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                deleting = null
                automations.edit { rules -> rules.filterNot { it.id == id } }
            },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun RuleCard(
    rule: AutomationRule,
    proof: AutomationProof,
    settings: FeatureState,
    onWord: (Slot) -> Unit,
    onEnabled: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onCalendar: () -> Unit,
) {
    val c = Omb.colors
    val navigator = nav
    val pieces = rulePieces(rule)
    // The sentence is said where its words are tapped. Its switch and its bin are told from those of the other rules by when it acts.
    val name = pieces.takeWhile { it.slot != Slot.ACTION }.joinToString("") { it.text }.trimEnd(' ', ',').ifEmpty { pieces.joinToString("") { it.text } }
    val linked = buildAnnotatedString {
        pieces.forEach { piece ->
            if (piece.slot == null) {
                append(piece.text)
            } else {
                val style = TextLinkStyles(SpanStyle(color = c.primary, textDecoration = TextDecoration.Underline))
                withLink(LinkAnnotation.Clickable(piece.slot.name, style) { onWord(piece.slot) }) { append(piece.text) }
            }
        }
    }
    Column(Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer)) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // Each word is tapped on its own, so the lines keep apart.
                Text(linked, Modifier.weight(1f), style = Omb.text.body.copy(lineHeight = 30.sp), color = if (rule.enabled) c.text else c.textSecondary)
                OmbSwitch(name, rule.enabled, onEnabled)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(proofText(proof), Modifier.weight(1f), style = Omb.text.rowSub, color = if (proof is AutomationProof.Now) c.primary else c.textSecondary)
                IconButton(onDelete) {
                    Icon(painterResource(R.drawable.ic_delete_outline), stringResource(R.string.rules_delete, name), Modifier.size(20.dp), tint = c.textSecondary)
                }
            }
        }
        when {
            proof == AutomationProof.Never -> HintRow(stringResource(R.string.rules_hint_off_wrist), stringResource(R.string.rules_hint_open)) { navigator.push(Route.Alerts) }
            rule.enabled -> RuleHints(rule, settings, onCalendar)
        }
    }
}

/** What keeps a rule from working, with the way to fix it. */
@Composable
private fun RuleHints(rule: AutomationRule, settings: FeatureState, onCalendar: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val navigator = nav
    var answers by remember { mutableStateOf(0) }
    val resumes = rememberResumeTick()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        answers++
        if (result[Manifest.permission.READ_CALENDAR] == true) onCalendar()
        // Android stops asking after a second no: only its settings can change it then.
        if (result.any { (permission, given) -> !given && activity?.shouldShowRequestPermissionRationale(permission) == false }) context.openAppInfo()
    }
    // Read again after an answer here or a visit to the settings.
    key(answers, resumes) {
        val allow = stringResource(R.string.alerts_allow)
        val action = rule.action
        if (rule.trigger is Trigger.BeforeMeeting && !context.granted(Manifest.permission.READ_CALENDAR)) {
            HintRow(stringResource(R.string.rules_hint_calendar), allow) { ask.launch(arrayOf(Manifest.permission.READ_CALENDAR)) }
        }
        if (action is Action.LetThrough) {
            val names = listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.READ_CALL_LOG).filterNot(context::granted)
            // What is on without its permission lets nothing through either, and its page shows it as off.
            val notifications = settings.notificationsOn && Access.NOTIFICATIONS.given(context)
            val calls = settings.callsOn && Access.CALLS.given(context)
            if (!notifications && !calls) {
                HintRow(stringResource(R.string.rules_hint_nothing), stringResource(R.string.rules_hint_open)) { navigator.push(Route.Alerts) }
            } else if (action.who == Audience.PEOPLE && calls && names.isNotEmpty()) {
                HintRow(stringResource(R.string.rules_hint_contacts), allow) { ask.launch(names.toTypedArray()) }
            }
        }
        if (action is Action.Open && !AutomationNotifier.allowed(context)) {
            HintRow(stringResource(R.string.rules_hint_notify), stringResource(R.string.rules_hint_open)) { context.openNotificationSettings() }
        }
    }
}

@Composable
private fun AddSheet(templates: List<Pair<Trigger, Action>>, rules: List<AutomationRule>, onDismiss: () -> Unit, onPick: (Trigger, Action) -> Unit) {
    // The same rule twice would do nothing more.
    val left = templates.filter { (trigger, action) -> rules.none { it.trigger == trigger && it.action == action } }
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.rules_add), style = Omb.text.sheetTitle, color = Omb.colors.text)
        BodyNote(stringResource(R.string.rules_add_sub))
        if (left.isEmpty()) Footnote(stringResource(R.string.rules_add_none)) else Templates(left, onPick)
    }
}

@Composable
private fun Templates(templates: List<Pair<Trigger, Action>>, onPick: (Trigger, Action) -> Unit) = RowGroup {
    templates.forEach { (trigger, action) ->
        row {
            ListRow(
                rulePieces(AutomationRule("", trigger, action)).joinToString("") { it.text },
                onClick = { onPick(trigger, action) },
                leading = { IconTile(trigger.icon()) },
                trailing = { Icon(painterResource(R.drawable.ic_add), null, tint = Omb.colors.primary) },
            )
        }
    }
}

private fun Trigger.icon(): Int = when (this) {
    Trigger.FellAsleep -> R.drawable.ic_bedtime
    Trigger.TookOff -> R.drawable.ic_watch
    Trigger.WorkoutStarted -> R.drawable.ic_directions_run
    is Trigger.BeforeMeeting -> R.drawable.ic_calendar_today
    is Trigger.HeartHigh -> R.drawable.ic_favorite
}

/** The other words that fit where [slot] is. */
@Composable
private fun WordSheet(rule: AutomationRule, slot: Slot, untold: Set<Trigger.Kind>, onChange: ((AutomationRule) -> AutomationRule) -> Unit, onDismiss: () -> Unit) {
    fun pick(change: (AutomationRule) -> AutomationRule) {
        onChange(change)
        onDismiss()
    }
    OmbSheet(onDismiss) {
        val trigger = rule.trigger
        when (slot) {
            Slot.TRIGGER -> Options(R.string.rules_pick_when, STATES.filter { it.kind !in untold || it == trigger }, trigger, { triggerWord(it) }) { new -> pick { it.with(new, ::newId) } }
            Slot.LEAD -> if (trigger is Trigger.BeforeMeeting) {
                Options(R.string.rules_pick_lead, (LEADS + trigger.minutes).distinct().sorted(), trigger.minutes, { minutesWord(it) }) { new ->
                    pick { it.copy(trigger = Trigger.BeforeMeeting(new)) }
                }
            }
            Slot.BPM -> if (trigger is Trigger.HeartHigh) {
                Options(R.string.rules_pick_bpm, (LIMITS + trigger.bpm).distinct().sorted(), trigger.bpm, { bpmWord(it) }) { new ->
                    pick { it.copy(trigger = trigger.copy(bpm = new)) }
                }
            }
            Slot.STILL -> if (trigger is Trigger.HeartHigh) {
                Options(R.string.rules_pick_still, (STILLS + trigger.minutes).distinct().sorted(), trigger.minutes, { minutesWord(it) }) { new ->
                    pick { it.copy(trigger = trigger.copy(minutes = new)) }
                }
            }
            Slot.ACTION -> when (val action = rule.action) {
                is Action.Open -> Options(R.string.rules_pick_do, Screen.entries, action.screen, { actionWord(Action.Open(it), emptyList()) }) { new ->
                    pick { it.copy(action = Action.Open(new)) }
                }
                is Action.LetThrough -> AudienceOptions(rule, action.who, onChange, onDismiss)
            }
        }
    }
}

/** Only calls, nothing, or some people. The last one needs a name before it changes the rule. */
@Composable
private fun AudienceOptions(rule: AutomationRule, now: Audience, onChange: ((AutomationRule) -> AutomationRule) -> Unit, onDismiss: () -> Unit) {
    var people by rememberSaveable { mutableStateOf(now == Audience.PEOPLE) }
    val label: @Composable (Audience) -> String = { who ->
        if (who == Audience.PEOPLE) stringResource(R.string.rules_pick_people) else actionWord(Action.LetThrough(who), emptyList())
    }
    Options(R.string.rules_pick_do, listOf(Audience.CALLS, Audience.PEOPLE, Audience.NOBODY), if (people) Audience.PEOPLE else now, label) { who ->
        people = who == Audience.PEOPLE
        if (!people || rule.people.isNotEmpty()) onChange { it.copy(action = Action.LetThrough(who)) }
        if (!people) onDismiss()
    }
    if (!people) return
    WordsField(
        label = stringResource(R.string.rules_people_label),
        words = rule.people,
        onAdd = { names -> onChange { it.copy(action = Action.LetThrough(Audience.PEOPLE), people = (it.people + names).distinct()) } },
        onRemove = { name ->
            onChange { r ->
                val left = r.people - name
                r.copy(action = Action.LetThrough(if (left.isEmpty()) Audience.CALLS else Audience.PEOPLE), people = left)
            }
        },
        placeholder = stringResource(R.string.rules_people_add),
        container = Omb.colors.surfaceContainer,
    )
    Footnote(stringResource(R.string.rules_people_note))
    PillButton(stringResource(R.string.ok), onDismiss, Modifier.fillMaxWidth(), style = PillStyle.TONAL, large = true)
}

@Composable
private fun <T> Options(title: Int, options: List<T>, selected: T, label: @Composable (T) -> String, onPick: (T) -> Unit) {
    Text(stringResource(title), style = Omb.text.sheetTitle, color = Omb.colors.text)
    RowGroup {
        options.forEach { option ->
            row {
                val on = option == selected
                ListRow(
                    title = label(option),
                    modifier = Modifier.selectable(selected = on, role = Role.RadioButton) { onPick(option) },
                    trailing = { if (on) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = Omb.colors.primary) },
                )
            }
        }
    }
}
