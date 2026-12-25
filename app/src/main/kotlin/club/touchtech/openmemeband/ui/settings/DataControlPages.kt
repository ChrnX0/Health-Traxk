package club.touchtech.openmemeband.ui.settings

import club.touchtech.openmemeband.ui.band.ConfirmDialog
import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.backup.AppBackup.RestoreResult
import club.touchtech.openmemeband.backup.PreferencesTransfer
import club.touchtech.openmemeband.data.PermissionHistory
import club.touchtech.openmemeband.data.RetentionPrefs
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.diagnostics.LogExport
import club.touchtech.openmemeband.health.AssistantVault
import club.touchtech.openmemeband.health.DiscoveryHistory
import club.touchtech.openmemeband.health.GuidancePrefs
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.PersonalAlertNotifier
import club.touchtech.openmemeband.health.ReadinessFeedbackStore
import club.touchtech.openmemeband.health.ReadinessCalc
import club.touchtech.openmemeband.health.ReadinessDay
import club.touchtech.openmemeband.health.SleepAdjustmentsStore
import club.touchtech.openmemeband.health.SleepAssistantProvider
import club.touchtech.openmemeband.health.SleepReferences
import club.touchtech.openmemeband.health.SportZonesStore
import club.touchtech.openmemeband.health.UsualChanges
import club.touchtech.openmemeband.health.countSpentRawFiles
import club.touchtech.openmemeband.protocol.activity.Guidance
import club.touchtech.openmemeband.protocol.activity.PersonalAlerts
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.data.PermissionLog
import club.touchtech.openmemeband.protocol.data.PermissionLog.Access
import club.touchtech.openmemeband.protocol.data.PermissionLog.Level
import club.touchtech.openmemeband.protocol.data.Retention
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.features.DayTime
import club.touchtech.openmemeband.ui.AppMessages
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.beforeDays
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.components.onDays
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.ui.components.retainScope
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.code
import club.touchtech.openmemeband.ui.today.readinessFactorName
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.today.dateTimeText
import club.touchtech.openmemeband.ui.today.startOfRange
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ------------------------------------------------------------------ Permission history (082)

/** What the app may reach now, a shortcut to take each back, and the changes it noticed. */
@Composable
internal fun PermissionHistoryPage() {
    val navigator = nav
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick = rememberSettingsResumeTick()
    val changes by PermissionHistory.changes.collectAsStateWithLifecycle()
    var refresh by remember { mutableStateOf(0) }
    val now by produceState<Map<Access, Level>>(emptyMap(), tick, refresh) {
        value = withContext(Dispatchers.IO) { PermissionHistory.current(context) }
    }
    LaunchedEffect(tick) { PermissionHistory.observe(context) }
    val log by produceState<List<PermissionLog.Entry>>(emptyList(), changes) {
        value = withContext(Dispatchers.IO) { PermissionHistory.list(context) }
    }
    var removingKeys by rememberSaveable { mutableStateOf(false) }

    PushedScreen(stringResource(R.string.traxk_perm_title), onBack = { navigator.back() }) {
        settingsSection(R.string.traxk_perm_now) {
            Access.entries.forEach { access ->
                row {
                    val level = now[access]
                    SettingsNavRow(
                        accessLabel(access),
                        level?.let { levelLabel(access, it) } ?: stringResource(R.string.traxk_perm_unknown),
                        icon = accessIcon(access),
                        enabled = access != Access.EXTERNAL_AI || level == Level.ON,
                    ) {
                        when (access) {
                            Access.HEALTH_CONNECT -> context.openSafely(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
                            Access.EXTERNAL_AI -> removingKeys = true
                            else -> context.openAppDetails()
                        }
                    }
                }
            }
        }
        item { Footnote(stringResource(R.string.traxk_perm_note)) }
        if (log.isNotEmpty()) {
            settingsSection(R.string.traxk_perm_changes) {
                log.take(60).forEach { entry ->
                    row {
                        val level = levelLabel(entry.access, entry.level)
                        ListRow(
                            title = accessLabel(entry.access),
                            subtitle = "${if (entry.first) stringResource(R.string.traxk_perm_first, level) else level}\u00A0· ${dateTime(context, entry.at)}",
                        )
                    }
                }
            }
        }
    }
    if (removingKeys) {
        ConfirmSheet(
            title = stringResource(R.string.traxk_perm_ai_remove_q),
            body = stringResource(R.string.traxk_perm_ai_remove_body),
            action = stringResource(R.string.traxk_perm_ai_remove),
            onDismiss = { removingKeys = false },
        ) {
            SleepAssistantProvider.entries.forEach { AssistantVault.remove(context, it) }
            refresh++
            scope.launch { PermissionHistory.observe(context) }
        }
    }
}

@Composable
private fun accessLabel(access: Access) = stringResource(
    when (access) {
        Access.BLUETOOTH -> R.string.traxk_perm_bluetooth
        Access.LOCATION -> R.string.traxk_perm_location
        Access.NOTIFICATIONS -> R.string.traxk_perm_notifications
        Access.HEALTH_CONNECT -> R.string.h_hc_title
        Access.EXTERNAL_AI -> R.string.traxk_perm_ai
    },
)

private fun accessIcon(access: Access) = when (access) {
    Access.BLUETOOTH -> R.drawable.ic_bluetooth
    Access.LOCATION -> R.drawable.ic_gps_fixed
    Access.NOTIFICATIONS -> R.drawable.ic_notifications
    Access.HEALTH_CONNECT -> R.drawable.ic_sync
    Access.EXTERNAL_AI -> R.drawable.ic_public
}

@Composable
private fun levelLabel(access: Access, level: Level) = stringResource(
    // Saved keys aren't something Android allows or not.
    if (access == Access.EXTERNAL_AI) (if (level == Level.OFF) R.string.traxk_perm_ai_none else R.string.traxk_perm_ai_some) else when (level) {
        Level.OFF -> R.string.traxk_perm_off
        Level.PARTIAL -> R.string.traxk_perm_partial
        Level.ON -> R.string.traxk_perm_on
    },
)

internal fun dateTime(context: Context, millis: Long): String =
    dateTimeText(context, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

/** Asks before something that can't be taken back. */
@Composable
private fun ConfirmSheet(title: String, body: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    OmbSheet(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = Omb.text.sheetTitle, color = Omb.colors.text)
            BodyNote(body)
            PillButton(action, { onDismiss(); onConfirm() }, Modifier.fillMaxWidth(), large = true)
            PillButton(stringResource(R.string.cancel), onDismiss, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
        }
    }
}

// ------------------------------------------------------------------ Retention (083)

@Composable
internal fun RetentionPage() {
    val navigator = nav
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var days by remember { mutableStateOf(Retention.Kind.entries.associateWith { RetentionPrefs.days(context, it) }) }
    var asking by rememberSaveable { mutableStateOf<Pair<Retention.Kind, Int>?>(null) }
    fun set(kind: Retention.Kind, value: Int) {
        RetentionPrefs.setDays(context, kind, value)
        days = days + (kind to value)
        if (value > 0) scope.launch(Dispatchers.IO) { RetentionPrefs.apply(context, force = true) }
    }

    PushedScreen(stringResource(R.string.traxk_keep_title), onBack = { navigator.back() }) {
        item { Footnote(stringResource(R.string.traxk_keep_intro)) }
        Retention.Kind.entries.forEach { kind ->
            item {
                val (title, body) = when (kind) {
                    Retention.Kind.DIAGNOSTICS -> R.string.traxk_keep_diag to R.string.traxk_keep_diag_sub
                    Retention.Kind.ASSISTANT -> R.string.traxk_keep_ai to R.string.traxk_keep_ai_sub
                    Retention.Kind.EXPORTS -> R.string.traxk_keep_exports to R.string.traxk_keep_exports_sub
                    Retention.Kind.RAW_FILES -> R.string.traxk_keep_raw to R.string.traxk_keep_raw_sub
                }
                SettingsCard(stringResource(title)) {
                    BodyNote(stringResource(body))
                    ChoicePills(
                        Retention.options(kind).map {
                            it to if (it == 0) stringResource(R.string.traxk_keep_all) else stringResource(R.string.traxk_keep_days, it)
                        },
                        days.getValue(kind),
                    ) { choice ->
                        // Only a shorter period takes anything away.
                        val current = days.getValue(kind)
                        if (choice == 0 || current in 1..choice) set(kind, choice) else asking = kind to choice
                    }
                }
            }
        }
        item { Footnote(stringResource(R.string.traxk_keep_backups)) }
    }
    asking?.let { (kind, picked) ->
        val spent by produceState<Int?>(null, kind, picked) {
            val cutoff = System.currentTimeMillis() - picked * 86_400_000L
            value = withContext(Dispatchers.IO) { runCatching { RetentionPrefs.count(context, kind, cutoff) }.getOrNull() }
        }
        val body = stringResource(R.string.traxk_keep_confirm_body, picked)
        ConfirmSheet(
            title = stringResource(R.string.traxk_keep_confirm),
            body = spent?.let { "$body ${stringResource(R.string.traxk_keep_count, it)}" } ?: body,
            action = stringResource(R.string.traxk_keep_confirm_button),
            onDismiss = { asking = null },
        ) { set(kind, picked) }
    }
}

// ------------------------------------------------------------------ Diagnostic report (087)

/** Hands the app's own report to another app: the given parts of it, or without them the usual ones. Says so when it couldn't be written. */
@Composable
internal fun rememberLogSharing(): (parts: List<String>?) -> Unit {
    val app = LocalContext.current.applicationContext
    val messages: AppMessages = viewModel()
    val failed = stringResource(R.string.traxk_export_failed)
    val scope = retainScope()
    return { parts ->
        scope.launch {
            try {
                if (parts == null) LogExport.share(app) else LogExport.share(app, parts)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                LogBook.w("Log export failed", error)
                messages.show(failed)
            }
        }
    }
}

/** Every part of the report as it will be shared, each with its own switch. */
@Composable
internal fun DiagnosticsPage() {
    val navigator = nav
    val context = LocalContext.current
    val share = rememberLogSharing()
    val guard = rememberSensitiveExport()
    val parts by produceState<Map<LogExport.Part, String>?>(null) { value = LogExport.collect(context) }
    var chosen by rememberSaveable { mutableStateOf(LogExport.DEFAULT) }
    var open by rememberSaveable { mutableStateOf<LogExport.Part?>(null) }
    val mono = Omb.text.meta.code()

    PushedScreen(stringResource(R.string.traxk_report_title), onBack = { navigator.back() }) {
        item { Footnote(stringResource(R.string.traxk_report_intro)) }
        LogExport.Part.entries.forEach { part ->
            item {
                val text = parts?.get(part)
                SettingsCard(null) {
                    InnerGroup {
                        InnerSwitch(
                            partLabel(part),
                            text?.let { it.lines().size }?.let { counted(R.plurals.count_lines, it) },
                            checked = part in chosen,
                        ) { on -> chosen = if (on) chosen + part else chosen - part }
                    }
                    if (text != null) {
                        PillButton(
                            stringResource(if (open == part) R.string.traxk_report_hide else R.string.traxk_report_show),
                            { open = if (open == part) null else part },
                            Modifier.inLine(),
                            style = PillStyle.TEXT,
                        )
                        if (open == part) {
                            if (text.length > PREVIEW) BodyNote(stringResource(R.string.traxk_report_tail))
                            SelectionContainer { Text(text.takeLast(PREVIEW), style = mono, color = Omb.colors.text) }
                        }
                    }
                }
            }
        }
        item {
            PillButton(
                stringResource(R.string.share_logs),
                {
                    val picked = parts?.let { all -> LogExport.Part.entries.filter { it in chosen }.mapNotNull(all::get) }.orEmpty()
                    guard { share(picked) }
                },
                Modifier.fillMaxWidth(),
                enabled = parts != null && chosen.isNotEmpty(),
                large = true,
            )
        }
    }
}

private const val PREVIEW = 6_000

@Composable
private fun partLabel(part: LogExport.Part) = stringResource(
    when (part) {
        LogExport.Part.PHONE -> R.string.traxk_report_phone
        LogExport.Part.LINK -> R.string.traxk_report_link
        LogExport.Part.FEATURES -> R.string.traxk_report_features
        LogExport.Part.MESSAGES -> R.string.traxk_report_messages
        LogExport.Part.LOG -> R.string.traxk_report_log
        LogExport.Part.SYSTEM -> R.string.traxk_report_system
        LogExport.Part.CONNECTIONS -> R.string.traxk_report_connections
    },
)

// ------------------------------------------------------------------ Guidance and what the app learned (042, 043, 047)

private data class Learned(val sleep: SleepReferences?, val day: ReadinessDay?, val zones: Int, val adjusted: Int)

/** What was learned to be usual: the range most nights fall in and how many of them tell it, or that there are too few. */
@Composable
private fun LearnedRange(title: String, usual: PersonalRange?, value: @Composable (Int) -> String) = LearnedRanges(title, listOfNotNull(usual), value)

/** One line for each of the [usual] ranges, such as the ones before a day of work and before a day off. */
@Composable
private fun LearnedRanges(title: String, usual: List<PersonalRange>, value: @Composable (Int) -> String) = ListRow(
    title = title,
    subtitle = usual.map {
        val high = value(it.high.roundToInt())
        stringResource(R.string.traxk_learned_range, startOfRange(value(it.low.roundToInt()), high), onDays(high, it.of), counted(R.plurals.count_days, it.typical.nights))
    }.joinToString("\n").ifEmpty { stringResource(R.string.traxk_learned_none) },
)

@Composable
internal fun GuidancePage() {
    val navigator = nav
    val context = LocalContext.current
    val changes by GuidancePrefs.changes.collectAsStateWithLifecycle()
    val morning = remember(changes) { GuidancePrefs.morning(context) }
    val tone = remember(changes) { GuidancePrefs.tone(context) }
    val choices = remember(changes) { GuidancePrefs.Task.entries.mapNotNull { t -> GuidancePrefs.choice(context, t)?.let { t to it } } }
    val stored by HealthStore.get(context).changes.collectAsStateWithLifecycle()
    // A night marked as unusual teaches nothing of what is usual, and one before a day off only what is usual before those.
    val said by UsualChanges.flow.collectAsStateWithLifecycle(UsualChanges.now)
    val learned by produceState<Learned?>(null, stored, said) {
        value = withContext(Dispatchers.IO) {
            val store = HealthStore.get(context)
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            Learned(
                SleepReferences.latest(context, store),
                ReadinessCalc.days(store, listOf(today), zone, history = DiscoveryHistory.upTo(context, store, today, zone)).firstOrNull(),
                SportZonesStore.all(context).map { it.sport }.distinct().size,
                SleepAdjustmentsStore.count(context),
            )
        }
    }

    var resetting by rememberSaveable { mutableStateOf(false) }
    val messages: AppMessages = viewModel()
    val resetDone = stringResource(R.string.traxk_guide_reset_done)

    PushedScreen(stringResource(R.string.traxk_guide_title), onBack = { navigator.back() }) {
        item {
            SettingsCard(stringResource(R.string.traxk_guide_morning)) {
                BodyNote(stringResource(R.string.traxk_guide_morning_sub))
                ChoiceLabel(stringResource(R.string.traxk_guide_topics))
                InnerGroup {
                    Guidance.Topic.entries.forEachIndexed { i, topic ->
                        val on = topic in morning.topics
                        if (i > 0) InnerDivider()
                        InnerSwitch(
                            stringResource(
                                when (topic) {
                                    Guidance.Topic.DURATION -> R.string.traxk_guide_duration
                                    Guidance.Topic.BEDTIME -> R.string.traxk_guide_bedtime
                                    Guidance.Topic.COVERAGE -> R.string.traxk_guide_coverage
                                },
                            ),
                            null,
                            checked = on,
                            // One topic always stays: with none, the switch for the whole notification is the way.
                            enabled = !on || morning.topics.size > 1,
                        ) { wanted -> GuidancePrefs.changeMorning(context) { it.copy(topics = if (wanted) it.topics + topic else it.topics - topic) } }
                    }
                }
                if (morning.topics.size == 1) BodyNote(stringResource(R.string.traxk_guide_one_topic))
                ChoiceLabel(stringResource(R.string.traxk_guide_frequency))
                ChoicePills(
                    listOf(
                        Guidance.Frequency.DAILY to stringResource(R.string.traxk_guide_daily),
                        Guidance.Frequency.WEEKDAYS to stringResource(R.string.traxk_guide_weekdays),
                        Guidance.Frequency.CHANGES to stringResource(R.string.traxk_guide_changes),
                    ),
                    morning.frequency,
                ) { frequency -> GuidancePrefs.changeMorning(context) { it.copy(frequency = frequency) } }
                InnerGroup {
                    InnerSwitch(stringResource(R.string.traxk_guide_short), null, morning.short) { short ->
                        GuidancePrefs.changeMorning(context) { it.copy(short = short) }
                    }
                }
            }
        }
        item {
            SettingsCard(stringResource(R.string.traxk_guide_ai)) {
                BodyNote(stringResource(R.string.traxk_guide_ai_sub))
                ChoicePills(
                    listOf(
                        Guidance.Tone.NEUTRAL to stringResource(R.string.traxk_guide_tone_neutral),
                        Guidance.Tone.SHORT to stringResource(R.string.traxk_guide_tone_short),
                        Guidance.Tone.ENCOURAGING to stringResource(R.string.traxk_guide_tone_encouraging),
                        Guidance.Tone.DETAILED to stringResource(R.string.traxk_guide_tone_detailed),
                    ),
                    tone,
                ) { GuidancePrefs.setTone(context, it) }
                ChoiceLabel(stringResource(R.string.traxk_guide_providers))
                if (choices.isEmpty()) BodyNote(stringResource(R.string.traxk_guide_providers_none))
                choices.forEach { (task, choice) ->
                    BodyNote(
                        stringResource(
                            if (task == GuidancePrefs.Task.SLEEP) R.string.traxk_guide_task_sleep else R.string.traxk_guide_task_second,
                            choice.provider.label, choice.model,
                        ),
                    )
                }
                if (choices.isNotEmpty()) {
                    PillButton(stringResource(R.string.traxk_guide_forget), { GuidancePrefs.forgetChoices(context) }, Modifier.inLine(), style = PillStyle.TEXT)
                }
            }
        }
        item { ReadinessChoiceCard() }
        item { PersonalAlertsCard() }
        settingsSection(R.string.traxk_learned_title) {
            row {
                LearnedRanges(stringResource(R.string.traxk_learned_sleep), learned?.sleep?.learned.orEmpty()) { formatMinutes(it) }
            }
            row {
                ListRow(
                    title = stringResource(R.string.traxk_learned_bedtime),
                    subtitle = learned?.sleep?.learnedBedtimes.orEmpty().map {
                        val time = formatDayTime(DayTime(it.typicalMinute / 60, it.typicalMinute % 60))
                        stringResource(R.string.traxk_learned_value, beforeDays(time, it.of), counted(R.plurals.count_days, it.nights))
                    }.joinToString("\n").ifEmpty { stringResource(R.string.traxk_learned_none) },
                )
            }
            row {
                LearnedRange(stringResource(R.string.traxk_learned_hrv), learned?.day?.hrvUsual) { "$it\u00A0ms" }
            }
            row {
                LearnedRange(stringResource(R.string.traxk_learned_resting), learned?.day?.restingUsual) { "$it\u00A0bpm" }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.traxk_learned_zones),
                    learned?.zones?.let { if (it == 0) stringResource(R.string.traxk_learned_zones_none) else counted(R.plurals.sport_count, it) },
                ) { navigator.push(Route.SportZones) }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.traxk_learned_adjusted),
                    learned?.adjusted?.let { if (it == 0) stringResource(R.string.traxk_learned_adjusted_none) else counted(R.plurals.count_nights, it) },
                ) { navigator.push(Route.Sleep()) }
            }
            row { SettingsNavRow(stringResource(R.string.traxk_learned_tips), stringResource(R.string.traxk_learned_tips_sub)) { navigator.push(Route.Tips()) } }
        }
        item { Footnote(stringResource(R.string.traxk_learned_note)) }
        item { PillButton(stringResource(R.string.traxk_guide_reset), { resetting = true }, Modifier.onPage().inLine(), style = PillStyle.TEXT) }
    }
    if (resetting) {
        ConfirmDialog(
            question = stringResource(R.string.traxk_guide_reset_q),
            confirm = stringResource(R.string.traxk_guide_reset_yes),
            onConfirm = {
                resetting = false
                GuidancePrefs.resetGuidance(context)
                messages.show(resetDone)
            },
            onDismiss = { resetting = false },
        )
    }
}

/** Which inputs make up the recovery score (035). */
@Composable
private fun ReadinessChoiceCard() {
    val context = LocalContext.current
    val changes by GuidancePrefs.changes.collectAsStateWithLifecycle()
    val leftOut = remember(changes) { GuidancePrefs.leftOut(context) }
    val feedback by ReadinessFeedbackStore.changes.collectAsStateWithLifecycle()
    val weights = remember(feedback) { ReadinessFeedbackStore.weights(context) }
    val total = Readiness.Factor.entries.filter { it !in leftOut }.sumOf(weights::getValue)
    SettingsCard(stringResource(R.string.traxk_ready_choose)) {
        BodyNote(stringResource(R.string.traxk_ready_choose_sub))
        InnerGroup {
            Readiness.Factor.entries.forEachIndexed { i, factor ->
                val on = factor !in leftOut
                if (i > 0) InnerDivider()
                InnerSwitch(
                    stringResource(readinessFactorName(factor)),
                    if (on) stringResource(R.string.traxk_ready_weight, (weights.getValue(factor) * 100f / total).roundToInt())
                    else stringResource(R.string.traxk_ready_out),
                    checked = on,
                    enabled = factor != Readiness.Factor.HRV,
                ) { counts ->
                    GuidancePrefs.changeLeftOut(context) { if (counts) it - factor else it + factor }
                    HealthStore.get(context).notifyChanged()
                }
            }
        }
        if (weights != Readiness.DEFAULT_WEIGHTS) {
            PillButton(stringResource(R.string.ready_original), {
                ReadinessFeedbackStore.setWeights(context, null, LocalDate.now().toEpochDay())
                HealthStore.get(context).notifyChanged()
            }, Modifier.inLine(), style = PillStyle.TEXT)
        }
    }
}

/** Alerts about repeated patterns, with the days they take and the quiet hours (034). */
@Composable
private fun PersonalAlertsCard() {
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    val changes by PersonalAlertNotifier.changes.collectAsStateWithLifecycle()
    val choices = remember(changes) { PersonalAlertNotifier.choices(context) }
    var answered by remember { mutableIntStateOf(0) }
    val allowed = remember(tick, answered) { PersonalAlertNotifier.allowed(context) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { answered++ }
    fun save(change: (PersonalAlertNotifier.Choices) -> PersonalAlertNotifier.Choices) = PersonalAlertNotifier.change(context, change)

    SettingsCard(stringResource(R.string.traxk_alert_title)) {
        BodyNote(stringResource(R.string.traxk_alert_sub))
        InnerGroup {
            PersonalAlerts.Kind.entries.forEachIndexed { i, kind ->
                if (i > 0) InnerDivider()
                InnerSwitch(
                    stringResource(
                        when (kind) {
                            PersonalAlerts.Kind.RESTING_HR_UP -> R.string.traxk_alert_resting
                            PersonalAlerts.Kind.HRV_DOWN -> R.string.traxk_alert_hrv
                            PersonalAlerts.Kind.SHORT_SLEEP -> R.string.traxk_alert_sleep
                        },
                    ),
                    null,
                    checked = kind in choices.kinds,
                ) { on ->
                    save { it.copy(kinds = if (on) it.kinds + kind else it.kinds - kind) }
                    if (on && !allowed && Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
        if (choices.kinds.isNotEmpty()) {
            if (!allowed) BodyNote(stringResource(R.string.traxk_alert_need_perm))
            ChoiceLabel(stringResource(R.string.traxk_alert_days))
            ChoicePills(PersonalAlerts.DAY_CHOICES.map { it to stringResource(R.string.traxk_alert_days_n, it) }, choices.days) { days ->
                save { it.copy(days = days) }
            }
            ChoiceLabel(stringResource(R.string.traxk_alert_quiet))
            InnerGroup {
                TimePickRow(stringResource(R.string.traxk_alert_quiet_from), DayTime(choices.quietFrom / 60, choices.quietFrom % 60)) { time ->
                    save { it.copy(quietFrom = time.hour * 60 + time.minute) }
                }
                InnerDivider()
                TimePickRow(stringResource(R.string.traxk_alert_quiet_until), DayTime(choices.quietUntil / 60, choices.quietUntil % 60)) { time ->
                    save { it.copy(quietUntil = time.hour * 60 + time.minute) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Settings on their own (072)

@Composable
internal fun PreferencesExportRow(health: HealthViewModel = viewModel()) {
    val context = LocalContext.current.applicationContext
    val resources = LocalResources.current
    val guard = rememberSensitiveExport()
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Not of this row, as in [BackupRow].
        health.viewModelScope.launch {
            val files = withContext(Dispatchers.IO) { runCatching { PreferencesTransfer.export(context, uri) }.getOrNull() }
            health.tell(resources.getString(if (files != null) R.string.traxk_prefs_saved else R.string.backup_failed))
        }
    }
    SettingsNavRow(
        stringResource(R.string.traxk_prefs_export),
        stringResource(R.string.traxk_prefs_export_sub),
        icon = R.drawable.ic_settings,
    ) { guard { create.launch("health-traxk-settings-${LocalDate.now()}.zip") } }
}

@Composable
internal fun PreferencesImportRow() {
    val context = LocalContext.current.applicationContext
    val resources = LocalResources.current
    val messages: AppMessages = viewModel()
    val scope = retainScope()
    var staged by retain { mutableStateOf<AppBackup.Summary?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            when (val read = withContext(Dispatchers.IO) { runCatching { PreferencesTransfer.stage(context, uri) }.getOrDefault(RestoreResult.NotABackup) }) {
                is RestoreResult.Staged -> staged = read.summary
                RestoreResult.NotABackup -> messages.show(resources.getString(R.string.traxk_prefs_invalid))
                RestoreResult.TooNew -> messages.show(resources.getString(R.string.restore_too_new))
            }
        }
    }
    SettingsNavRow(
        stringResource(R.string.traxk_prefs_import),
        stringResource(R.string.traxk_prefs_import_sub),
        icon = R.drawable.ic_refresh,
        iconContainer = Omb.colors.sunContainer,
        iconContent = Omb.colors.onSunContainer,
    ) { pick.launch(arrayOf("application/zip", "application/octet-stream")) }
    staged?.let { summary ->
        val cancel = {
            staged = null
            PreferencesTransfer.cancel(context)
        }
        OmbSheet(onDismiss = cancel) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.traxk_prefs_import), style = Omb.text.sheetTitle, color = Omb.colors.text)
                BodyNote(stringResource(R.string.restore_confirm_from, dateTime(context, summary.createdAt), summary.versionName))
                BodyNote(stringResource(R.string.traxk_prefs_confirm))
                PillButton(stringResource(R.string.restore_confirm_button), { PreferencesTransfer.confirmAndRestart(context) }, Modifier.fillMaxWidth(), large = true)
                PillButton(stringResource(R.string.cancel), cancel, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
            }
        }
    }
}
