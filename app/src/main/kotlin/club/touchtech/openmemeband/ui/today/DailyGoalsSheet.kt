package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import club.touchtech.openmemeband.ui.bandsettings.ReorderRow
import club.touchtech.openmemeband.ui.bandsettings.moved
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.largeText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.AppMessages
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.READ_SETTING_MS
import club.touchtech.openmemeband.ui.components.ReadWhileOpen
import club.touchtech.openmemeband.ui.components.anyDigits
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.saidWhenChanged
import club.touchtech.openmemeband.ui.components.switched
import club.touchtech.openmemeband.ui.components.wordWidth
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Daily goals: up to three, in order, with steppers. Drag the grip to reorder; the minus button
 * turns into a remove button at a goal's minimum. Chips add a goal, or swap one in for the last.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DailyGoalsSheet(vm: TodayViewModel, onDismiss: () -> Unit) {
    val c = Omb.colors
    val settings by vm.settings.collectAsStateWithLifecycle()
    val values by vm.bandSettings.collectAsStateWithLifecycle()
    val unsupported by vm.unsupportedSettings.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    ReadWhileOpen(connected, READ_SETTING_MS) { vm.readGoalAlertAgain() }
    val goals = rememberSaveable(saver = listSaver<SnapshotStateList<DailyGoal>, DailyGoal>({ it.toList() }, { it.toMutableStateList() })) {
        settings.dailyGoals.toMutableStateList()
    }
    var send by rememberSaveable { mutableStateOf(settings.sendGoalsToBand) }
    val bandBuzz = vm.goalAlert(values)
    var buzz by rememberSaveable(bandBuzz) { mutableStateOf(bandBuzz) }
    val messages: AppMessages = viewModel()
    val texts = mapOf(
        TodayViewModel.SaveResult.SAVED to stringResource(R.string.today_goals_saved),
        TodayViewModel.SaveResult.SENT to stringResource(R.string.today_goals_sent),
        TodayViewModel.SaveResult.SEND_LATER to stringResource(R.string.today_goals_send_later),
    )

    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.today_goals_title), style = Omb.text.sheetTitle, color = c.text)
            Text(stringResource(R.string.today_goals_sub), style = Omb.text.chip.copy(fontWeight = Omb.text.body.fontWeight, lineHeight = 20.sp), color = c.textSecondary)
        }
        GoalRows(goals, Modifier.bleed(8.dp))
        Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                (if (goals.size < DailyGoal.MAX) stringResource(R.string.today_goals_add) else stringResource(R.string.today_goals_swap, stringResource(goals.last().kind.label))).uppercase(),
                style = Omb.text.eyebrow.copy(letterSpacing = 1.3.sp),
                color = c.textSecondary,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GoalKind.entries.filter { k -> goals.none { it.kind == k } }.forEach { kind ->
                    GoalChip(kind) {
                        val goal = DailyGoal(kind, DailyGoal.defaultTarget(kind))
                        if (goals.size < DailyGoal.MAX) goals += goal else goals[goals.lastIndex] = goal
                    }
                }
            }
        }
        Column(Modifier.bleed(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val hasProfile = settings.profile != null
            ToggleRow(
                R.drawable.ic_nav_band,
                stringResource(R.string.today_goals_send),
                stringResource(if (hasProfile) R.string.today_goals_send_sub else R.string.today_goals_send_no_profile),
                checked = send && hasProfile,
                enabled = hasProfile,
            ) { send = it }
            if (SettingKind.GOAL_ALERT !in unsupported) {
                ToggleRow(
                    R.drawable.ic_vibration,
                    stringResource(R.string.today_goals_buzz),
                    stringResource(
                        when {
                            !connected -> R.string.today_goals_buzz_connect
                            buzz == null -> R.string.today_goals_buzz_reading
                            else -> R.string.today_goals_buzz_sub
                        },
                    ),
                    checked = buzz == true,
                    enabled = connected && buzz != null,
                ) { buzz = it }
            }
            PillButton(
                stringResource(R.string.today_goals_save),
                onClick = {
                    val result = vm.saveGoals(goals.toList(), send, buzz.takeIf { connected })
                    messages.show(texts.getValue(result))
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(56.dp),
                large = true,
                enabled = goals.isNotEmpty(),
            )
        }
    }
}

/** Lets a child run wider than the sheet's 24 dp side padding (the designs' 16 dp rows). */
private fun Modifier.bleed(each: Dp) = layout { measurable, constraints ->
    val extra = (each * 2).roundToPx()
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

/**
 * Whether the buttons of each goal have room beside its name, in a list [width] wide. The same for all of them, and with the most that each can
 * be: a button must not go away from under the finger that holds it as the number grows.
 */
@Composable
private fun stepperBeside(width: Dp): Boolean {
    val needs = GoalKind.entries.map { kind ->
        val words = maxOf(wordWidth(listOf(stringResource(kind.label)), Omb.text.cardTitle), wordWidth(listOf(stringResource(kind.unitLabel)), Omb.text.rowSub))
        words + STEP_WIDTH * 2 + maxOf(NUMBER_WIDTH, labelWidth(anyDigits(formatInt(kind.max)), stepFigure))
    }
    // The rest is what the row has around them: its sides, the grip, the icon and three gaps.
    return !largeText && needs.max() <= width - 126.dp
}

@Composable
private fun GoalRows(goals: MutableList<DailyGoal>, modifier: Modifier) = BoxWithConstraints(modifier) {
    val beside = stepperBeside(maxWidth)
    val gap = with(LocalDensity.current) { 8.dp.toPx() }
    // Each row is as tall as its texts, so the one that is dragged goes past each of the others by a height of its own.
    val heights = remember { mutableMapOf<GoalKind, Int>() }
    var dragging by remember { mutableStateOf<GoalKind?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        goals.forEachIndexed { i, goal ->
            key(goal.kind) {
                val isDragging = dragging == goal.kind
                fun move(to: Int): (() -> Unit)? = if (dragging == null && to in goals.indices) ({ goals.add(to, goals.removeAt(i)) }) else null
                GoalRow(
                    goal = goal,
                    beside = beside,
                    canRemove = goals.size > 1,
                    modifier = Modifier.zIndex(if (isDragging) 1f else 0f).graphicsLayer { translationY = if (isDragging) offset else 0f }.onSizeChanged { heights[goal.kind] = it.height },
                    r = ReorderRow(
                        handle = Modifier.pointerInput(goal.kind) {
                            detectDragGestures(
                                onDragStart = {
                                    dragging = goal.kind
                                    offset = 0f
                                },
                                onDragEnd = {
                                    dragging = null
                                    offset = 0f
                                },
                                onDragCancel = {
                                    dragging = null
                                    offset = 0f
                                },
                            ) { change, amount ->
                                change.consume()
                                offset += amount.y
                                val at = goals.indexOfFirst { it.kind == goal.kind }
                                val next = if (offset > 0) at + 1 else at - 1
                                val step = goals.getOrNull(next)?.let { (heights[it.kind] ?: 0) + gap }
                                if (at >= 0 && step != null && abs(offset) > step / 2) {
                                    goals.add(next, goals.removeAt(at))
                                    offset -= if (next > at) step else -step
                                }
                            }
                        },
                        dragging = isDragging,
                        moveUp = move(i - 1),
                        moveDown = move(i + 1),
                    ),
                    onChange = { target -> goals.indexOfFirst { it.kind == goal.kind }.takeIf { it >= 0 }?.let { goals[it] = goal.copy(target = target) } },
                    onRemove = { goals.removeAll { it.kind == goal.kind } },
                )
            }
        }
    }
}

@Composable
private fun GoalRow(goal: DailyGoal, beside: Boolean, canRemove: Boolean, modifier: Modifier, r: ReorderRow, onChange: (Int) -> Unit, onRemove: () -> Unit) {
    val c = Omb.colors
    val kind = goal.kind
    val name = stringResource(kind.label)
    val (disc, onDisc) = kind.discColors()
    Row(
        modifier.fillMaxWidth().heightIn(min = 76.dp).clip(OmbShapes.group).background(c.surfaceContainer).padding(start = 8.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(r.handle.size(width = 24.dp, height = 48.dp), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_drag_indicator), null, Modifier.size(20.dp), tint = c.textSecondary)
        }
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(disc), contentAlignment = Alignment.Center) {
            Icon(painterResource(kind.icon), null, Modifier.size(22.dp), tint = onDisc)
        }
        val stepper: @Composable () -> Unit = {
            Row(Modifier.height(44.dp).clip(CircleShape).background(c.surface), verticalAlignment = Alignment.CenterVertically) {
                val atMin = goal.target <= kind.min
                val number = formatInt(goal.target)
                if (atMin && canRemove) {
                    StepButton(R.drawable.ic_close, stringResource(R.string.today_goals_remove, name), repeat = false, onStep = onRemove)
                } else {
                    StepButton(R.drawable.ic_remove, stringResource(R.string.today_goals_less) + ", " + name, enabled = !atMin) { onChange((goal.target - kind.step).coerceAtLeast(kind.min)) }
                }
                Text(
                    number,
                    style = stepFigure,
                    color = c.text,
                    textAlign = TextAlign.Center,
                    // A screen reader comes to it between the two buttons, away from its name.
                    modifier = Modifier.widthIn(min = NUMBER_WIDTH).saidWhenChanged().semantics { contentDescription = "$name, $number" },
                    maxLines = 1,
                )
                StepButton(R.drawable.ic_add, stringResource(R.string.today_goals_more) + ", " + name, enabled = goal.target < kind.max) { onChange((goal.target + kind.step).coerceAtMost(kind.max)) }
            }
        }
        Column(Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth().saidAsOne().moved(name, r)) {
                Text(name, style = Omb.text.cardTitle, color = c.text)
                Text(stringResource(kind.unitLabel), style = Omb.text.rowSub, color = c.textSecondary)
            }
            if (!beside) {
                Spacer(Modifier.height(4.dp))
                stepper()
            }
        }
        if (beside) stepper()
    }
}

private const val HOLD_MS = 450L
private val STEP_WIDTH = 40.dp
private val NUMBER_WIDTH = 40.dp
private val stepFigure get() = OmbType.figureM.copy(letterSpacing = 0.sp)

/** A 40×44 stepper button; holding it repeats. */
@Composable
private fun StepButton(icon: Int, description: String, enabled: Boolean = true, repeat: Boolean = true, onStep: () -> Unit) {
    val c = Omb.colors
    val scope = rememberCoroutineScope()
    val step by rememberUpdatedState(onStep)
    val on by rememberUpdatedState(enabled)
    Box(
        Modifier
            .width(STEP_WIDTH)
            .height(44.dp)
            .semantics {
                contentDescription = description
                role = Role.Button
                if (!enabled) disabled()
                onClick {
                    if (on) step()
                    on
                }
            }
            .pointerInput(repeat) {
                awaitEachGesture {
                    awaitFirstDown()
                    if (!on) return@awaitEachGesture
                    // A finger that lands here to scroll changes nothing: only lifting it in place, or holding, does.
                    var held = false
                    val up = try {
                        withTimeout(HOLD_MS) { waitForUpOrCancellation() }
                    } catch (_: PointerEventTimeoutCancellationException) {
                        held = true
                        null
                    }
                    if (!held) {
                        up?.consume()
                        if (up != null) step()
                        return@awaitEachGesture
                    }
                    val job = if (repeat) {
                        scope.launch {
                            while (on) {
                                step()
                                delay(70)
                            }
                        }
                    } else {
                        null
                    }
                    val late = waitForUpOrCancellation()
                    if (job == null && late != null) step()
                    job?.cancel()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = c.primary.copy(alpha = if (enabled) 1f else 0.35f))
    }
}

@Composable
private fun GoalChip(kind: GoalKind, onClick: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, c.textSecondary.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(painterResource(kind.icon), null, Modifier.size(16.dp), tint = c.primary)
        Text(stringResource(kind.label), style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight), color = c.text)
    }
}

@Composable
private fun ToggleRow(icon: Int, title: String, subtitle: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val c = Omb.colors
    val alpha = if (enabled) 1f else 0.5f
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).switched(checked).clickable(enabled = enabled) { onChange(!checked) }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = c.textSecondary.copy(alpha = alpha))
        Column(Modifier.weight(1f)) {
            Text(title, style = Omb.text.rowTitle.copy(fontWeight = Omb.text.meta.fontWeight), color = c.text.copy(alpha = alpha))
            Text(subtitle, style = Omb.text.rowSub, color = c.textSecondary.copy(alpha = alpha))
        }
        OmbSwitch(null, checked, onChange, enabled)
    }
}
