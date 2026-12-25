package club.touchtech.openmemeband.ui.alerts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.appLabel
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.ui.components.AdaptiveCards
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbTopBar
import club.touchtech.openmemeband.ui.components.PageColumn
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.WordsField
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.saidWhenChanged
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.ChoicePills
import club.touchtech.openmemeband.ui.theme.Omb

/** Changes one app's rule from the latest saved state; default rules are dropped from storage. */
internal fun FeaturesViewModel.editRule(packageName: String, change: (AppRule) -> AppRule) = update { s ->
    val r = change(s.ruleFor(packageName))
    s.copy(appRules = if (r.isDefault) s.appRules - packageName else s.appRules + (packageName to r))
}

/** "Priority · repeat 2× every 5 min", or "No rules". */
@Composable
internal fun ruleSummary(r: AppRule): String {
    if (r.isDefault) return stringResource(R.string.nr_no_rules)
    val parts = buildList {
        if (r.priority) add(stringResource(R.string.alerts_rules_s_priority))
        if (r.onlyIf.isNotEmpty()) add(stringResource(R.string.alerts_rules_s_only, r.onlyIf.size))
        if (r.neverIf.isNotEmpty()) add(stringResource(R.string.alerts_rules_s_never, r.neverIf.size))
        if (r.titleOnly) add(stringResource(R.string.alerts_rules_s_title_only))
        if (r.cooldownSeconds > 0) add(stringResource(R.string.alerts_rules_s_cooldown, durationLabel(r.cooldownSeconds)))
        if (r.repeatTimes > 0) add(stringResource(R.string.alerts_rules_s_repeat, r.repeatTimes, r.repeatEveryMinutes))
    }
    return parts.joinToString("\u00A0· ").replaceFirstChar { it.uppercase() }
}

@Composable
private fun durationLabel(seconds: Int): String =
    if (seconds < 60) stringResource(R.string.alerts_rules_seconds, seconds) else stringResource(R.string.alerts_rules_minutes, seconds / 60)

private val COOLDOWNS = listOf(0, 60, 300, 900)
private val EVERY_MINUTES = listOf(1, 2, 3, 5, 10, 15, 20, 30, 60)
private const val MAX_REPEATS = 10
private const val DEFAULT_EVERY = 5

/** One app's notification rules: words, priority, title only, cooldown and repeats. Changes save as you go. */
@Composable
fun AppRulesScreen(packageName: String) {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val navigator = nav
    val context = LocalContext.current
    val label = remember(packageName) { context.appLabel(packageName) }
    val rule = s.ruleFor(packageName)
    val c = Omb.colors
    fun edit(change: (AppRule) -> AppRule) = viewModel.editRule(packageName, change)

    PageColumn(Modifier.screenSurface(c.surface)) {
        OmbTopBar(
            stringResource(R.string.alerts_rules_title, label),
            onBack = { navigator.back() },
            icon = { AppIcon(packageName, 32.dp, RoundedCornerShape(10.dp)) },
        )
        LazyColumn(
            Modifier.page(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.primary).padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        stringResource(R.string.alerts_rules_in_short).uppercase(),
                        style = Omb.text.meta.copy(fontWeight = Omb.text.eyebrow.fontWeight, letterSpacing = 1.2.sp),
                        color = c.onPrimary,
                    )
                    Text(
                        if (rule.isDefault) stringResource(R.string.alerts_rules_none) else ruleSummary(rule),
                        style = Omb.text.cardTitle.copy(fontSize = 17.sp, lineHeight = 23.sp),
                        color = c.onPrimary,
                    )
                }
            }
            item {
                Column(
                    Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    WordsField(
                        label = stringResource(R.string.alerts_rules_only),
                        words = rule.onlyIf,
                        onAdd = { add -> edit { it.copy(onlyIf = (it.onlyIf + add).distinct()) } },
                        onRemove = { w -> edit { it.copy(onlyIf = it.onlyIf - w) } },
                    )
                    WordsField(
                        label = stringResource(R.string.alerts_rules_never),
                        words = rule.neverIf,
                        onAdd = { add -> edit { it.copy(neverIf = (it.neverIf + add).distinct()) } },
                        onRemove = { w -> edit { it.copy(neverIf = it.neverIf - w) } },
                    )
                }
            }
            item {
                RowGroup {
                    row {
                        SwitchListRow(
                            stringResource(R.string.alerts_rules_priority),
                            stringResource(R.string.alerts_rules_priority_sub),
                            checked = rule.priority,
                        ) { on -> edit { it.copy(priority = on) } }
                    }
                    row {
                        SwitchListRow(
                            stringResource(R.string.alerts_rules_title_only),
                            stringResource(R.string.alerts_rules_title_only_sub),
                            checked = rule.titleOnly,
                        ) { on -> edit { it.copy(titleOnly = on) } }
                    }
                }
            }
            item { BuzzCard(rule) { edit(it) } }
            if (!rule.isDefault) {
                item {
                    PillButton(
                        stringResource(R.string.alerts_rules_clear),
                        onClick = { edit { AppRule() } },
                        modifier = Modifier.onPage().inLine(),
                        style = PillStyle.TEXT,
                        content = c.onRoseContainer,
                    )
                }
            }
            item { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
        }
    }
}

@Composable
private fun BuzzCard(rule: AppRule, edit: ((AppRule) -> AppRule) -> Unit) {
    val c = Omb.colors
    var everyIdle by rememberSaveable { mutableIntStateOf(if (rule.repeatEveryMinutes > 0) rule.repeatEveryMinutes else DEFAULT_EVERY) }
    val repeating = rule.repeatTimes > 0
    val every = if (repeating && rule.repeatEveryMinutes > 0) rule.repeatEveryMinutes else everyIdle
    fun stepEvery(up: Boolean) {
        val options = (EVERY_MINUTES + every).distinct().sorted()
        val i = options.indexOf(every)
        val next = options[(if (up) i + 1 else i - 1).coerceIn(0, options.lastIndex)]
        everyIdle = next
        if (repeating) edit { it.copy(repeatEveryMinutes = next) }
    }
    fun stepTimes(up: Boolean) {
        val next = (rule.repeatTimes + if (up) 1 else -1).coerceIn(0, MAX_REPEATS)
        edit { if (next == 0) it.copy(repeatTimes = 0, repeatEveryMinutes = 0) else it.copy(repeatTimes = next, repeatEveryMinutes = every) }
    }

    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.alerts_rules_cooldown), style = Omb.text.chip, color = c.text)
            val options = (COOLDOWNS + rule.cooldownSeconds).distinct().sorted()
            ChoicePills(options.map { it to if (it == 0) stringResource(R.string.alerts_rules_no_limit) else durationLabel(it) }, rule.cooldownSeconds) { seconds ->
                edit { it.copy(cooldownSeconds = seconds) }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.alerts_rules_repeat), style = Omb.text.chip, color = c.text)
            AdaptiveCards(
                { m ->
                    Stepper(
                        label = stringResource(R.string.band_repeat),
                        value = if (repeating) pluralStringResource(R.plurals.alerts_rules_times, rule.repeatTimes, rule.repeatTimes) else stringResource(R.string.alerts_rules_no_repeat),
                        dimmed = false,
                        canDown = repeating,
                        canUp = rule.repeatTimes < MAX_REPEATS,
                        onDown = { stepTimes(false) },
                        onUp = { stepTimes(true) },
                        modifier = m,
                    )
                },
                { m ->
                    Stepper(
                        label = stringResource(R.string.alerts_rules_every),
                        value = stringResource(R.string.alerts_rules_minutes, every),
                        dimmed = !repeating,
                        enabled = repeating,
                        canDown = every > EVERY_MINUTES.min(),
                        canUp = every < EVERY_MINUTES.max(),
                        onDown = { stepEvery(false) },
                        onUp = { stepEvery(true) },
                        modifier = m,
                    )
                },
            )
        }
    }
}

@Composable
private fun Stepper(label: String, value: String, dimmed: Boolean, onDown: () -> Unit, onUp: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, canDown: Boolean = true, canUp: Boolean = true) {
    val c = Omb.colors
    Row(
        modifier.heightIn(min = 56.dp).clip(OmbShapes.inner).background(c.surface).padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepButton(R.drawable.ic_remove, stringResource(R.string.alerts_rules_decrease) + ", " + label, enabled && canDown, onDown)
        Column(Modifier.weight(1f).alpha(if (dimmed) 0.5f else 1f).saidAsOne(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = Omb.text.meta, color = c.textSecondary)
            Text(value, Modifier.saidWhenChanged(), style = Omb.text.rowTitle.copy(fontSize = 16.sp, lineHeight = 18.sp), color = c.text)
        }
        StepButton(R.drawable.ic_add, stringResource(R.string.alerts_rules_increase) + ", " + label, enabled && canUp, onUp)
    }
}

@Composable
private fun StepButton(icon: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), description, Modifier.size(18.dp), tint = Omb.colors.primary.copy(alpha = if (enabled) 1f else 0.4f))
    }
}
