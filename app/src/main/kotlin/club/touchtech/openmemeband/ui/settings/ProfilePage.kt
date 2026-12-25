package club.touchtech.openmemeband.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.protocol.activity.Weights
import club.touchtech.openmemeband.protocol.features.GoalAlertSettings
import club.touchtech.openmemeband.protocol.features.GoalsShown
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.features.VitalitySettings
import club.touchtech.openmemeband.ui.components.AdaptiveFields
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.FitText
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.control.GoalConflict
import club.touchtech.openmemeband.ui.control.goalsDiffer
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.lists.PickDateDialog
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.formatInt
import club.touchtech.openmemeband.ui.today.fullDate
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.LocalDate

/** The Settings row's line: "178 cm · 74 kg · stays on phone and band". */
@Composable
internal fun profileSummary(p: UserProfile?): String =
    if (p == null) {
        stringResource(R.string.settings_profile_none)
    } else {
        stringResource(R.string.settings_profile_summary, p.heightCm, weightText(p.weightKg))
    }

/** Profile and goals (sent to the band with the user info) plus the goal-reached vibration. */
@Composable
internal fun ProfilePage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val s by features.settings.collectAsStateWithLifecycle()
    val unsupported by features.unsupportedSettings.collectAsStateWithLifecycle()
    val bandSettings by features.bandSettings.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }
    val p = s.profile
    PushedScreen(stringResource(R.string.settings_profile), onBack = { navigator.back() }) {
        item {
            Column(
                Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BothEnds(
                    start = { Text(stringResource(R.string.settings_profile_you), style = Omb.text.cardTitle, color = Omb.colors.text) },
                    end = { Text(stringResource(R.string.settings_profile_where), style = Omb.text.meta, color = Omb.colors.textSecondary) },
                )
                if (p == null) {
                    Text(stringResource(R.string.prof_none), style = Omb.text.body, color = Omb.colors.textSecondary)
                } else {
                    InnerGroup {
                        ValueRow(stringResource(R.string.settings_profile_height), stringResource(R.string.settings_cm, p.heightCm))
                        InnerDivider()
                        ValueRow(
                            stringResource(R.string.settings_profile_weight), stringResource(R.string.settings_kg, weightText(p.weightKg)),
                            s.weights.now?.run { app?.let { stringResource(R.string.prof_weight_measured, sourceText(it, at)) } },
                        )
                        InnerDivider()
                        ValueRow(stringResource(R.string.prof_birthday), p.birthday.format(fullDate(uiLocale())))
                        InnerDivider()
                        ValueRow(stringResource(R.string.settings_profile_sex), stringResource(if (p.sex == 2) R.string.prof_female else R.string.prof_male))
                    }
                }
                PillButton(
                    stringResource(if (p == null) R.string.prof_set else R.string.prof_edit),
                    onClick = { editing = true },
                    icon = R.drawable.ic_edit,
                )
            }
        }
        if (s.goalsDiffer) item { RowGroup { row { GoalConflict(s, features) } } }
        if (p != null) {
            item { SectionTitle(stringResource(R.string.settings_profile_band_goals)) }
            item {
                RowGroup {
                    row { ValueRow(stringResource(R.string.prof_steps), formatInt(p.goalSteps)) }
                    row { ValueRow(stringResource(R.string.prof_calories), formatInt(p.goalCalories)) }
                    row { ValueRow(stringResource(R.string.prof_standing), p.goalStandingHours.toString()) }
                    row { ValueRow(stringResource(R.string.prof_moving), p.goalMovingMinutes.toString()) }
                }
            }
        }
        if (SettingKind.GOAL_ALERT !in unsupported) {
            item {
                BandSettingCard(stringResource(R.string.settings_goal_alert_title), SettingKind.GOAL_ALERT, features) { raw ->
                    val alert = GoalAlertSettings.read(raw)
                    InnerGroup {
                        InnerSwitch(stringResource(R.string.prof_goal_alert), null, checked = alert.enabled) { on ->
                            features.changeSetting(SettingKind.GOAL_ALERT) { GoalAlertSettings.read(it).copy(enabled = on).applyTo(it) }
                        }
                    }
                }
            }
        }
        // Only shown once the band has answered: it isn't known yet whether every Band 10 has these two.
        if (bandSettings[SettingKind.GOALS_SHOWN]?.let { GoalsShown.read(it).canChoose } == true) {
            item {
                BandSettingCard(stringResource(R.string.gaps_goal_shown_title), SettingKind.GOALS_SHOWN, features) { raw ->
                    val shown = GoalsShown.read(raw)
                    ChoiceLabel(stringResource(R.string.gaps_goal_shown_sub))
                    ChoicePills(
                        listOf(
                            GoalsShown.MOVING to stringResource(R.string.gaps_goal_moving),
                            GoalsShown.STANDING to stringResource(R.string.gaps_goal_standing),
                        ),
                        shown.chosen,
                    ) { goal -> if (goal != null) features.changeSetting(SettingKind.GOALS_SHOWN) { GoalsShown.read(it).choose(goal, it) } }
                }
            }
        }
        if (SettingKind.VITALITY in bandSettings) {
            item {
                BandSettingCard(stringResource(R.string.gaps_vitality_title), SettingKind.VITALITY, features) { raw ->
                    val vitality = VitalitySettings.read(raw)
                    InnerGroup {
                        InnerSwitch(stringResource(R.string.gaps_vitality_week), stringResource(R.string.gaps_vitality_week_sub), checked = vitality.sevenDay) { on ->
                            features.changeSetting(SettingKind.VITALITY) { VitalitySettings.read(it).copy(sevenDay = on).applyTo(it) }
                        }
                        InnerDivider()
                        InnerSwitch(stringResource(R.string.gaps_vitality_day), stringResource(R.string.gaps_vitality_day_sub), checked = vitality.daily) { on ->
                            features.changeSetting(SettingKind.VITALITY) { VitalitySettings.read(it).copy(daily = on).applyTo(it) }
                        }
                    }
                }
            }
        }
    }
    if (editing) {
        ProfileEditorSheet(p, s.weights.now?.kg, s.dailyGoals, onSave = { features.saveProfile(it); editing = false }, onDismiss = { editing = false })
    }
}

@Composable
private fun ValueRow(label: String, value: String, note: String? = null) = TextWithSide(
    Modifier.fillMaxWidth().saidAsOne().padding(horizontal = 16.dp, vertical = 14.dp),
    side = { Text(value, style = Omb.text.figureS, color = Omb.colors.text) },
) {
    Column {
        Text(label, style = Omb.text.rowTitle, color = Omb.colors.text)
        if (note != null) Text(note, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    }
}

@Composable
internal fun ProfileEditorSheet(
    current: UserProfile?,
    /** The weight that counts, also before there is a profile: a scale may have told it. */
    weightKg: Float?,
    goals: List<DailyGoal>,
    onSave: (UserProfile) -> Unit,
    onDismiss: () -> Unit,
) {
    // A first profile starts from the daily goals already chosen in the app.
    fun start(saved: Int?, kind: GoalKind) = (saved ?: goals.firstOrNull { it.kind == kind }?.target ?: DailyGoal.defaultTarget(kind)).toString()
    var height by rememberSaveable { mutableStateOf(current?.heightCm?.toString() ?: "") }
    // As the pages write it, but always in the digits the field reads: some languages have their own.
    val known = weightKg?.let { weightText(it) }.orEmpty().map { it.digitToIntOrNull()?.digitToChar() ?: if (it == ',') ',' else '.' }.joinToString("")
    val offered = rememberSaveable { known }
    var weight by rememberSaveable { mutableStateOf(offered) }
    var birthday by rememberSaveable { mutableStateOf(current?.birthday ?: LocalDate.of(1995, 1, 1)) }
    var sex by rememberSaveable { mutableIntStateOf(current?.sex ?: 1) }
    var steps by rememberSaveable { mutableStateOf(start(current?.goalSteps, GoalKind.STEPS)) }
    var calories by rememberSaveable { mutableStateOf(start(current?.goalCalories, GoalKind.CALORIES)) }
    var standing by rememberSaveable { mutableStateOf(start(current?.goalStandingHours, GoalKind.STANDING)) }
    var moving by rememberSaveable { mutableStateOf((current?.goalMovingMinutes ?: 30).toString()) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }

    val parsed = run {
        val h = height.trim().toIntOrNull()?.takeIf { it in 100..250 }
        // Left as it was offered, it is saved as it is: the field has a tenth at most, and a scale may tell more.
        val w = if (weight == offered) weightKg else weight.trim().replace(',', '.').toFloatOrNull()?.takeIf { it in Weights.RANGE }
        // No higher than the goals of the app, which follow these. The band has no room for a number of steps above 65,535.
        val st = steps.trim().toIntOrNull()?.takeIf { it in 1..GoalKind.STEPS.max }
        val ca = calories.trim().toIntOrNull()?.takeIf { it in 1..GoalKind.CALORIES.max }
        val sh = standing.trim().toIntOrNull()?.takeIf { it in 1..GoalKind.STANDING.max }
        val mm = moving.trim().toIntOrNull()?.takeIf { it in 1..1_440 }
        if (h == null || w == null || st == null || ca == null || sh == null || mm == null) {
            null
        } else {
            UserProfile(h, w, birthday, sex, st, ca, sh, mm, current?.maxHeartRateOverride)
        }
    }

    OmbSheet(onDismiss) {
        Text(stringResource(R.string.prof_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
        TwoFields(R.string.prof_height, R.string.prof_weight, { label, room -> NumberField(label, height, room) { height = it } }) { label, room ->
            NumberField(label, weight, room, decimal = true) { weight = it }
        }
        InnerGroupOnContainer {
            TimeLikeRow(stringResource(R.string.prof_birthday), birthday.format(fullDate(uiLocale()))) { pickingDate = true }
        }
        ChoiceLabel(stringResource(R.string.prof_sex))
        ChoicePillsOnSheet(listOf(1 to stringResource(R.string.prof_male), 2 to stringResource(R.string.prof_female)), sex) { sex = it }
        SectionTitle(stringResource(R.string.settings_profile_band_goals), Modifier.padding(start = 0.dp))
        TwoFields(R.string.prof_steps, R.string.prof_calories, { label, room -> NumberField(label, steps, room) { steps = it } }) { label, room ->
            NumberField(label, calories, room) { calories = it }
        }
        TwoFields(R.string.prof_standing, R.string.prof_moving, { label, room -> NumberField(label, standing, room) { standing = it } }) { label, room ->
            NumberField(label, moving, room) { moving = it }
        }
        // Only complain once something's been typed; a fresh editor just has Save disabled.
        if (parsed == null && (height.isNotBlank() || weight.isNotBlank())) {
            val most = listOf(GoalKind.STEPS, GoalKind.CALORIES, GoalKind.STANDING).map { formatInt(it.max) }
            WholeText(stringResource(R.string.prof_invalid, most[0], most[1], most[2]), style = Omb.text.rowSub, color = Omb.colors.error)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.alarms_save), { parsed?.let(onSave) }, Modifier.fillMaxWidth(), large = true, enabled = parsed != null)
            PillButton(stringResource(R.string.cancel), onDismiss, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
        }
    }

    if (pickingDate) {
        val today = currentDate()
        PickDateDialog(birthday, { birthday = it }, { pickingDate = false }, latest = today, years = 1900..today.year)
    }
}

@Composable
private fun InnerGroupOnContainer(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(OmbShapes.inner).background(Omb.colors.surfaceContainer)) { content() }
}

@Composable
private fun TimeLikeRow(label: String, value: String, onClick: () -> Unit) {
    TextWithSide(
        Modifier.fillMaxWidth().clip(OmbShapes.inner).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 14.dp),
        side = { Text(value, style = Omb.text.chip, color = Omb.colors.primary) },
    ) { Text(label, style = Omb.text.rowTitle, color = Omb.colors.text) }
}

/** Pills on a sheet: unselected ones on the container colour so they show against the surface. */
@Composable
private fun <T> ChoicePillsOnSheet(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            PillButton(
                label,
                { onSelect(value) },
                Modifier.semantics { this.selected = on },
                style = PillStyle.FILLED,
                container = if (on) Omb.colors.primary else Omb.colors.surfaceContainer,
                content = if (on) Omb.colors.onPrimary else Omb.colors.text,
            )
        }
    }
}

/** Two fields with their names whole. */
@Composable
private fun TwoFields(@StringRes one: Int, @StringRes other: Int, first: @Composable (String, Modifier) -> Unit, second: @Composable (String, Modifier) -> Unit) {
    val names = listOf(stringResource(one), stringResource(other))
    // Material writes the name of a filled field in this style, 16 dp from each side.
    AdaptiveFields(names, MaterialTheme.typography.bodySmall, gap = 12.dp, inset = 32.dp, { first(names[0], it) }) { second(names[1], it) }
}

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier = Modifier, decimal: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() || (decimal && (it == '.' || it == ',')) }.take(7)) },
        singleLine = true,
        // A second line of the name would be under the number.
        label = { FitText(label, LocalTextStyle.current, LocalContentColor.current) },
        textStyle = Omb.text.rowTitle.copy(color = Omb.colors.text),
        shape = OmbShapes.small,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = modifier,
    )
}
