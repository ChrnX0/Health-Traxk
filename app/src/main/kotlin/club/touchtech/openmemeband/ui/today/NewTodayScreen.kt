package club.touchtech.openmemeband.ui.today

import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.health.morningAfter
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import android.Manifest
import android.content.ContentUris
import android.content.Intent
import android.provider.AlarmClock
import android.provider.CalendarContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.protocol.activity.AlarmDrag
import club.touchtech.openmemeband.protocol.activity.BodyEnergy
import club.touchtech.openmemeband.protocol.activity.DayAhead
import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.DayRibbon.MomentKind
import club.touchtech.openmemeband.protocol.activity.TodayStory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.ui.band.AlarmsViewModel
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.band.locale
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.TabScreen
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.onDays
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.lists.PickDateDialog
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.ribbon.RibbonLegend
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Today: what matters at this hour, said first; the number behind it with the user's own normal beside it;
 * then sleep, recovery and
 * steps, the night's numbers, the day itself as a ribbon or a list, the goals, and the detail cards.
 */
@Composable
internal fun NewTodayTab(
    health: HealthViewModel = viewModel(),
    vm: TodayViewModel = viewModel(),
    setup: SetupViewModel = viewModel(),
    model: NewTodayViewModel = viewModel(),
    alarms: AlarmsViewModel = viewModel(),
) {
    CollectBandMessages(alarms.messages)
    val navigator = nav
    val context = LocalContext.current
    val link by vm.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val setupState by setup.state.collectAsStateWithLifecycle()
    val battery by vm.battery.collectAsStateWithLifecycle()
    val sync by health.sync.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val day by health.day.collectAsStateWithLifecycle()
    val today by health.today.collectAsStateWithLifecycle()
    val isToday = day == today
    // Another one every second with the band near: read only where they are shown, or the whole page would be done again for each.
    val live = health.live.collectAsStateWithLifecycle()
    val counted = health.counted.collectAsStateWithLifecycle()
    LaunchedEffect(day) { vm.setDay(day) }
    LiveWatch(health, connected && isToday)

    val pageFlow = remember(model, day) { model.page(day) }
    val page by pageFlow.collectAsStateWithLifecycle(remember(model, day) { model.cached(day) })
    val effortFlow = remember(model, day) { model.effort(day) }
    val effort by effortFlow.collectAsStateWithLifecycle(remember(model, day) { model.cachedEffort(day) })
    val extras = dayExtrasOf(vm, day)
    fun dayLive() = live.value.takeIf { isToday }
    fun steps() = extras?.inputs?.let { if (isToday) it.withLive(dayLive()) else it }?.steps
    val now = rememberMillis(60_000L) / 1000

    // The cards of the detail wait for the story. Theirs also changes with each count of the band.
    val data = if (page == null) null else dayDataState(health, day)
    val empty by remember(data, extras, isToday) { derivedStateOf { data?.value?.hasData == false && extras?.night == null && dayLive() == null } }
    val light = if (page == null) null else lightDayOf(day)?.takeIf { it.light != null }
    val tiles by remember(data, settings, light != null) {
        derivedStateOf {
            data?.value?.let { tileRows(settings.todayCardOrder, settings.hiddenTodayCards, BodyEnergy.of(it.energy) != null, light != null) }.orEmpty()
        }
    }

    val ring = page?.takeIf { it.bandAlarm != null }?.ahead?.firstOrNull { it.kind == DayAhead.Kind.ALARM }?.start
    var alarmSteps by rememberSaveable(ring) { mutableIntStateOf(0) }
    var askAlarm by rememberSaveable(ring) { mutableStateOf(false) }

    var sheet by rememberSaveable { mutableStateOf<TodaySheet?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var legend by rememberSaveable { mutableStateOf(false) }
    var whole by rememberSaveable { mutableStateOf(true) }
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { model.refresh() }

    val syncCard: @Composable () -> Unit = {
        TodaySyncCard(
            link, sync, health::syncNow, setup::retryNow, onDetails = { sheet = TodaySheet.SYNC },
            onSetup = if (setupState.isReady) null else ({ navigator.push(Route.Setup) }),
        )
    }

    TabScreen {
        item(key = "date") {
            DateRow(day, today, battery, connected, onDay = health::showDay, onPick = { picking = true }) { navigator.select(Tab.BAND) }
        }
        // Without the band the first thing to know is that what follows may be old.
        if (!connected) item(key = "sync") { syncCard() }
        if (isToday) item(key = "mode") { LifeModeRow { navigator.push(Route.LifeModes) } }
        val p = page
        if (p == null) {
            item(key = "loading") { Text(stringResource(R.string.day_loading), Modifier.padding(16.dp), style = Omb.text.body, color = Omb.colors.textSecondary) }
        } else {
            if (p.rhythm.isNotEmpty()) item(key = "rhythm") { RhythmRow(p.rhythm) { navigator.push(Route.MetricDetail(Metric.HEART_RATE, p.date)) } }
            item(key = "story") {
                StoryCard(p, extras, steps(), counted.value?.takeIf { it.date == day && it.stats.steps != null }?.at, now.takeIf { isToday }, settings.todayTone)
            }
            item(key = "day") {
                val shown = remember(p, now, isToday) { if (isToday) p.ribbon.until(now) else p.ribbon }
                val steps = steps()
                val pulse = dayLive()?.heartRate?.takeIf { it > 0 }
                val nowText = if (pulse != null) stringResource(R.string.day_now_pulse, pulse) else stringResource(R.string.day_now)
                val movedTo = ring?.let { AlarmDrag.move(it, alarmSteps, now, ZoneId.systemDefault()) }
                val move = if (ring == null || movedTo == null || !isToday || !connected || settings.todayList) {
                    null
                } else {
                    val note = if (movedTo == ring) null else sleepLeft(p, movedTo, now, short = true)
                    remember(ring, note, now) {
                        AlarmMove(
                            note = note,
                            onSteps = { alarmSteps = it },
                            onDrop = { if (AlarmDrag.move(ring, alarmSteps, now, ZoneId.systemDefault()) != ring) askAlarm = true else alarmSteps = 0 },
                            onCancel = { alarmSteps = 0 },
                        )
                    }
                }
                val ahead = remember(p, now, movedTo) {
                    p.ahead.filter { it.start > now }
                        .map { if (it.kind == DayAhead.Kind.ALARM && movedTo != null) it.copy(start = movedTo) else it }.sortedBy { it.start }
                }
                val open = { item: DayItem -> openItem(item, day, navigator) { context.startActivity(it) } }
                Column(
                    Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer)
                        .daySwipe(day, today, health::showDay).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlanceDials(
                        extras, steps, vm.target(GoalKind.STEPS), onSleep = { navigator.push(Route.Sleep(day)) },
                        onRecovery = { sheet = TodaySheet.RECOVERY }, onSteps = { navigator.push(Route.MetricDetail(Metric.STEPS, day)) },
                    )
                    BothEnds(
                        Modifier.heightIn(min = 48.dp),
                        start = { Text(stringResource(R.string.day_section), style = Omb.text.cardTitle, color = Omb.colors.text) },
                        end = { if (!settings.todayList) TextButton(onClick = { legend = true }) { Text(stringResource(R.string.ribbon_legend_title)) } },
                    )
                    if (settings.todayList) {
                        LivingList(shown, p.sports, p.ahead.filter { it.start > now }, now.takeIf { isToday }, nowText, onOpen = open)
                    } else if (whole) {
                        LivingRibbon(shown, p.sports, ahead, now.takeIf { isToday }, nowText, alarm = move, nowNote = steps?.let { stringResource(R.string.day_steps, formatInt(it)) }, onOpen = open)
                    } else {
                        // Lying down the whole day fits in a glance; standing up it has room for every name and for moving the alarm.
                        Box(Modifier.clickable(onClickLabel = stringResource(R.string.ux_day_open), role = Role.Button) { whole = true }) {
                            DayStrip(shown, p.sports, ahead, now.takeIf { isToday })
                        }
                        ComingUp(ahead, open)
                    }
                    if (!settings.todayList) {
                        PillButton(
                            stringResource(if (whole) R.string.ux_day_close else R.string.ux_day_open), { whole = !whole }, Modifier.fillMaxWidth().heightIn(min = 44.dp),
                            style = PillStyle.TONAL, icon = if (whole) R.drawable.ic_expand_less else R.drawable.ic_expand_more,
                        )
                    }
                    if (move != null && whole) Text(stringResource(R.string.day_alarm_hint), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
                    if (isToday) {
                        shown.readUntil?.takeIf { now - it > STALE_SECONDS }?.let {
                            Text(stringResource(R.string.day_read_until, rememberClock().at(it)), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
                        }
                        if (!p.calendar) {
                            TextButton(onClick = { askCalendar.launch(Manifest.permission.READ_CALENDAR) }) { Text(stringResource(R.string.day_show_calendar)) }
                        }
                    }
                }
            }
            effort?.let { e ->
                item(key = "effort") { EffortCard(e, isToday) { navigator.push(Route.SettingsSub(SettingsPage.PROFILE)) } }
            }
            if (p.vitals.any { it.metric != NightMetric.SLEEP_MINUTES }) item(key = "vitals") {
                VitalGrid(p.vitals) { navigator.push(if (it == NightMetric.RESTING_HR) Route.MetricDetail(Metric.HEART_RATE, day) else Route.Sleep(day)) }
            }
        }
        if (extras != null) item(key = "goals") {
            val inputs = extras.inputs.let { if (isToday) it.withLive(dayLive()) else it }
            val progress = inputs.progress(settings.dailyGoals)
            val changed by WellbeingStore.changes.collectAsStateWithLifecycle()
            val paused = remember(changed, day) { Wellbeing.isPaused(WellbeingStore.pauses(context), day.toEpochDay()) }
            // On a paused day what is missing is not asked for: the title says the goals don't count.
            val headline = if (paused) stringResource(R.string.traxk_pause_today) else goalHeadline(progress, isToday, inputs.hasData || dayLive() != null)
            GoalBars(progress, headline) { sheet = TodaySheet.GOALS }
        }
        item(key = "tools") {
            ToolShortcuts(
                onBreathe = { navigator.push(Route.Breathing) }, onSymptom = { navigator.push(Route.Symptoms) },
                onRest = { sheet = TodaySheet.RESTING }, onAll = { sheet = TodaySheet.TOOLS },
            )
        }
        item(key = "cards") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(stringResource(R.string.ux_details_section), Modifier.weight(1f))
                TextButton(onClick = { sheet = TodaySheet.CARDS }) { Text(stringResource(R.string.ux_goals_edit)) }
            }
        }
        // Each row by itself, made as it comes into sight: all of them at once held the list up while it scrolled.
        if (empty) item(key = "empty") { data?.value?.let { EmptyDay(it) } } else tiles.forEach { row ->
            item(key = "cards ${row.first()}") {
                data?.value?.let { TileRow(row, TileData(it, extras, dayLive(), counted.value, isToday, vm.target(GoalKind.STANDING), light)) }
            }
        }
        if (isToday) item(key = "notes") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                extras?.let { PersonalPatternsCard(it) }
                OtherAppsAndTip(health, settings.weights, today)
            }
        }
        if (connected) item(key = "sync") { syncCard() }
    }
    TodaySheets(sheet, health, vm, setup) { sheet = it }
    val asked = page
    val alarm = asked?.bandAlarm
    if (askAlarm && alarm != null && ring != null) {
        val to = AlarmDrag.move(ring, alarmSteps, now, ZoneId.systemDefault())
        val clock = rememberClock()
        val question = listOfNotNull(
            stringResource(R.string.day_alarm_ask, clock.at(ring), clock.at(to)),
            sleepLeft(asked, to, now)?.let { "$it." },
            if (alarm.repeat == AlarmRepeat.ONCE) null else stringResource(R.string.day_alarm_ask_repeats),
            stringResource(R.string.day_alarm_ask_testing),
        ).joinToString(" ")
        ConfirmDialog(
            question, stringResource(R.string.band_save_to_band),
            onConfirm = {
                minuteOf(to).let { alarms.move(alarm, it / 60, it % 60) }
                askAlarm = false
                alarmSteps = 0
            },
            onDismiss = {
                askAlarm = false
                alarmSteps = 0
            },
        )
    }
    if (picking) PickDateDialog(day, onPick = health::showDay, onDismiss = { picking = false }, latest = today)
    if (legend) {
        OmbSheet(onDismiss = { legend = false }) {
            Text(stringResource(R.string.ribbon_legend_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
            RibbonLegend()
            Text(stringResource(R.string.day_legend_ahead), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
    }
}

/**
 * "6 h 40 in bed, 50 min less than you usually sleep on days off", going to bed at the usual time and up on the day it rings. [short] keeps
 * only the difference: beside the ribbon there is one line for it, and the question asked on release has the whole sentence.
 */
@Composable
private fun sleepLeft(page: TodayPage, ring: Long, now: Long, short: Boolean = false): String? {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochSecond(ring).atZone(zone).toLocalDate()
    val minutes = AlarmDrag.sleep(ring, page.usual?.bedtimeBefore(day)?.typicalMinute, now, zone) ?: return null
    val length = formatMinutes(minutes)
    val usual = page.usual?.usualBefore(day) ?: return stringResource(R.string.day_alarm_sleep, length)
    val apart = minutes - usual.typical.value.roundToInt()
    val gap = formatMinutes(abs(apart))
    if (short) return when {
        abs(apart) < SAME_MINUTES -> stringResource(R.string.day_alarm_short_usual)
        apart < 0 -> stringResource(R.string.day_alarm_short_less, gap)
        else -> stringResource(R.string.day_alarm_short_more, gap)
    }
    return onDays(
        when {
            abs(apart) < SAME_MINUTES -> stringResource(R.string.day_alarm_sleep_usual, length)
            apart < 0 -> stringResource(R.string.day_alarm_sleep_less, length, gap)
            else -> stringResource(R.string.day_alarm_sleep_more, length, gap)
        },
        usual.of,
    )
}

private const val SAME_MINUTES = 10

/** With a sync older than this, the numbers say until when they go. */
private const val STALE_SECONDS = 45 * 60L

private fun minuteOf(epoch: Long): Int = Instant.ofEpochSecond(epoch).atZone(ZoneId.systemDefault()).let { it.hour * 60 + it.minute }

private fun openItem(item: DayItem, day: LocalDate, navigator: Navigator, start: (Intent) -> Unit) {
    when (item) {
        is DayItem.Now -> Unit
        is DayItem.Past -> when (item.moment.kind) {
            MomentKind.SLEEP, MomentKind.NAP -> navigator.push(Route.Sleep(Instant.ofEpochSecond(item.moment.end).atZone(ZoneId.systemDefault()).toLocalDate()))
            MomentKind.WORKOUT -> navigator.push(Route.Workout(item.moment.start))
            MomentKind.WALK -> navigator.push(Route.MetricDetail(Metric.STEPS, day))
            MomentKind.PULSE_HIGH -> navigator.push(Route.MetricDetail(Metric.HEART_RATE, day))
            // The page that has every such time of the day, and why.
            MomentKind.NO_READING -> if (item.moment.missing != null) navigator.push(Route.MetricDetail(Metric.HEART_RATE, day))
        }
        is DayItem.Next -> when (item.item.kind) {
            DayAhead.Kind.ALARM ->
                // The band's list doesn't have the phone's own alarm. A phone without a clock app has nothing to open.
                if (item.item.onPhone) runCatching { start(Intent(AlarmClock.ACTION_SHOW_ALARMS)) } else navigator.push(Route.Alarms)
            DayAhead.Kind.WORKOUT -> navigator.push(Route.TrainingCalendar)
            DayAhead.Kind.BEDTIME -> navigator.push(Route.Sleep(day))
            DayAhead.Kind.MEETING -> {
                val at = ContentUris.appendId(CalendarContract.CONTENT_URI.buildUpon().appendPath("time"), item.item.start * 1000).build()
                // A phone without a calendar app has nothing to open.
                runCatching { start(Intent(Intent.ACTION_VIEW, at)) }
            }
        }
    }
}

/** A sideways swipe steps a day, never past today. */
@Composable
private fun Modifier.daySwipe(day: LocalDate, today: LocalDate, onDay: (LocalDate) -> Unit): Modifier {
    val shown by rememberUpdatedState(day)
    val last by rememberUpdatedState(today)
    return pointerInput(Unit) {
        var moved = 0f
        detectHorizontalDragGestures(
            onDragStart = { moved = 0f },
            onDragEnd = {
                val far = 64.dp.toPx()
                when {
                    moved > far -> onDay(shown.minusDays(1))
                    moved < -far && shown < last -> onDay(shown.plusDays(1))
                }
            },
        ) { _, by -> moved += by }
    }
}

@Composable
private fun DateRow(day: LocalDate, today: LocalDate, battery: Int?, connected: Boolean, onDay: (LocalDate) -> Unit, onPick: () -> Unit, onBand: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Arrow(R.drawable.ic_chevron_left, stringResource(R.string.day_previous), true) { onDay(day.minusDays(1)) }
        val pick = stringResource(R.string.day_pick)
        WholeText(
            dayName(day), Omb.text.screenTitle, Omb.colors.text,
            Modifier.weight(1f).clip(OmbShapes.small).clickable(onClickLabel = pick, role = Role.Button, onClick = onPick).padding(vertical = 8.dp),
            TextAlign.Center,
        )
        Arrow(R.drawable.ic_chevron_right, stringResource(R.string.day_next), day < today) { onDay(day.plusDays(1)) }
        BandButton(battery, connected, onBand)
    }
}

@Composable
private fun Arrow(icon: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), label, tint = Omb.colors.text.copy(alpha = if (enabled) 1f else 0.3f))
    }
}

/** The colours of the hour: morning sun, plain day, evening violet, quiet night. */
@Composable
private fun toneOf(phase: TodayStory.Phase?): Pair<Color, Color> {
    val c = Omb.colors
    return when (phase) {
        TodayStory.Phase.MORNING -> c.sunContainer to c.onSunContainer
        TodayStory.Phase.EVENING -> c.sleepContainer to c.onSleepContainer
        TodayStory.Phase.NIGHT -> c.surfaceContainer to c.text
        TodayStory.Phase.DAY, null -> c.primaryContainer to c.onPrimaryContainer
    }
}

/** The minute of the day the step count reaches: the last reading or, when later, when the band [counted]; the whole day with no [now]. */
private fun stepsMinute(page: TodayPage, now: Long?, counted: Long?): Int? =
    if (now == null) 1440 else listOfNotNull(page.ribbon.until(now).readUntil, counted).maxOrNull()?.let { minuteOf(it) }

/** The conclusion, the number behind it, and why. */
@Composable
internal fun StoryCard(page: TodayPage, extras: DayExtras?, steps: Int?, stepsCounted: Long?, now: Long?, followHour: Boolean) {
    val zone = ZoneId.systemDefault()
    // Steps are only as recent as the last reading, so they are held against the same time on other days.
    val minute = stepsMinute(page, now, stepsCounted)
    // The night to come can be before another kind of day than when the page was read.
    val bedtime = now?.let { page.usual?.bedtimeBefore(morningAfter(Instant.ofEpochSecond(it).atZone(zone))) }
    val facts = page.facts.copy(
        steps = steps?.takeIf { minute != null }, stepsNormal = minute?.let { page.pace.usual(it, page.date) }, bedtimeMinute = bedtime?.typicalMinute,
    )
    val headline = if (now != null) TodayStory.now(facts, now, zone) else TodayStory.past(facts)
    val phase = now?.takeIf { followHour }?.let { TodayStory.phase(Instant.ofEpochSecond(it).atZone(zone).hour) }
    val (container, ink) = toneOf(phase)
    val clock = rememberClock()
    val figure = when (headline.kind) {
        TodayStory.Kind.SLEPT_LESS, TodayStory.Kind.SLEPT_USUAL, TodayStory.Kind.SLEPT_MORE, TodayStory.Kind.SLEPT, TodayStory.Kind.IN_BED,
        TodayStory.Kind.SLEEP_LEFT, TodayStory.Kind.WORKOUT_NEXT,
        -> formatMinutes(headline.value)
        TodayStory.Kind.MOVED_LESS, TodayStory.Kind.MOVED_USUAL, TodayStory.Kind.MOVED_MORE, TodayStory.Kind.MOVED ->
            stringResource(R.string.day_steps, formatInt(headline.value))
        TodayStory.Kind.BEDTIME -> clock.ofDay(page.date, headline.value * 60)
        TodayStory.Kind.NO_NIGHT, TodayStory.Kind.NOTHING -> null
    }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(container).saidAsOne().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(headlineText(headline, now != null, bedtime?.of), style = Omb.text.sheetTitle, color = ink)
        if (figure != null) Text(figure, style = Omb.text.figureL, color = ink)
        normalText(headline, page, now)?.let { Text(it, style = Omb.text.body, color = ink) }
        whyText(headline, page, extras, steps)?.let { Text(it, style = Omb.text.body, color = ink) }
    }
}

/** [before] is the kind of day that the usual bedtime told is of, when only of one. */
@Composable
internal fun headlineText(h: TodayStory.Headline, today: Boolean, before: DayKind? = null): String = stringResource(
    when (h.kind) {
        TodayStory.Kind.SLEPT_LESS -> R.string.day_slept_less
        TodayStory.Kind.SLEPT_USUAL -> R.string.day_slept_usual
        TodayStory.Kind.SLEPT_MORE -> R.string.day_slept_more
        TodayStory.Kind.SLEPT -> R.string.day_slept
        TodayStory.Kind.IN_BED -> R.string.day_in_bed
        TodayStory.Kind.NO_NIGHT -> R.string.day_no_night
        TodayStory.Kind.MOVED_LESS -> if (today) R.string.day_moved_less else R.string.day_moved_less_past
        TodayStory.Kind.MOVED_USUAL -> if (today) R.string.day_moved_usual else R.string.day_moved_usual_past
        TodayStory.Kind.MOVED_MORE -> if (today) R.string.day_moved_more else R.string.day_moved_more_past
        TodayStory.Kind.MOVED -> if (today) R.string.day_moved else R.string.day_moved_past
        TodayStory.Kind.WORKOUT_NEXT -> R.string.day_workout_next
        TodayStory.Kind.SLEEP_LEFT -> R.string.day_sleep_left
        TodayStory.Kind.BEDTIME -> when (before) {
            null -> R.string.day_bedtime_usual
            DayKind.WORK -> R.string.day_bedtime_usual_work
            DayKind.OFF -> R.string.day_bedtime_usual_off
        }
        TodayStory.Kind.NOTHING -> if (today) R.string.day_nothing else R.string.day_nothing_past
    },
)

@Composable
private fun normalText(h: TodayStory.Headline, page: TodayPage, now: Long?): String? {
    val n = h.normal
    return when (h.kind) {
        TodayStory.Kind.SLEPT_LESS, TodayStory.Kind.SLEPT_USUAL, TodayStory.Kind.SLEPT_MORE ->
            n?.let { stringResource(R.string.day_normal, sleepRange(it)) }
        TodayStory.Kind.SLEEP_LEFT, TodayStory.Kind.BEDTIME -> {
            val morning = now?.let { morningAfter(Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault())) }
            morning?.let { page.usual?.usualBefore(it) }?.let { stringResource(R.string.day_normal_sleep, onDays(formatMinutes(it.typical.value.roundToInt()), it.of)) }
        }
        TodayStory.Kind.MOVED_LESS, TodayStory.Kind.MOVED_USUAL, TodayStory.Kind.MOVED_MORE ->
            n?.let { stringResource(halfSteps(it.of, today = now != null), formatInt(it.low.roundToInt()), formatInt(it.high.roundToInt())) }
        TodayStory.Kind.SLEPT -> (PersonalRange.MIN_NIGHTS - page.nights).takeIf { it > 0 }?.let { pluralStringResource(R.plurals.day_nights_missing, it, it) }
        else -> null
    }
}

/** "6h 40m – 7h 20m em dias de trabalho". */
@Composable
internal fun sleepRange(usual: TodayStory.Normal): String = onDays("${formatMinutes(usual.low.roundToInt())}\u00A0– ${formatMinutes(usual.high.roundToInt())}", usual.of)

/** On half of the days [of] work or off, or of all of them. */
private fun halfSteps(of: DayKind?, today: Boolean): Int = when (of) {
    null -> if (today) R.string.day_half_steps else R.string.day_half_steps_past
    DayKind.WORK -> if (today) R.string.day_half_steps_work else R.string.day_half_steps_work_past
    DayKind.OFF -> if (today) R.string.day_half_steps_off else R.string.day_half_steps_off_past
}

@Composable
private fun whyText(h: TodayStory.Headline, page: TodayPage, extras: DayExtras?, steps: Int?): String? {
    val night = h.kind in listOf(TodayStory.Kind.SLEPT_LESS, TodayStory.Kind.SLEPT_USUAL, TodayStory.Kind.SLEPT_MORE, TodayStory.Kind.SLEPT)
    return when {
        h.kind == TodayStory.Kind.WORKOUT_NEXT -> extras?.readiness?.score?.let { stringResource(R.string.day_why_readiness, it.value) + " " + readinessReason(it.reason) }
        h.kind == TodayStory.Kind.NO_NIGHT -> page.noNight?.nightText() ?: stringResource(R.string.day_no_night_why)
        h.kind == TodayStory.Kind.IN_BED -> stringResource(R.string.day_in_bed_why)
        h.kind == TodayStory.Kind.NOTHING -> page.ribbon.awayText()
        !night -> null
        else -> stoodOut(page.vitals, page.stages)?.first() ?: steps?.let { stringResource(R.string.day_steps, formatInt(it)) }
    }
}

internal val NightMetric.title: Int
    get() = when (this) {
        NightMetric.RESTING_HR -> R.string.day_metric_resting
        NightMetric.HRV -> R.string.day_metric_hrv
        NightMetric.SPO2 -> R.string.day_metric_oxygen
        NightMetric.BREATHING -> R.string.day_metric_breathing
        NightMetric.SLEEP_MINUTES -> R.string.day_metric_sleep
    }

@Composable
internal fun NightMetric.text(value: Double): String = when (this) {
    NightMetric.RESTING_HR -> stringResource(R.string.day_unit_bpm, value.roundToInt())
    NightMetric.HRV -> stringResource(R.string.day_unit_ms, value.roundToInt())
    NightMetric.SPO2 -> stringResource(R.string.day_unit_percent, value.roundToInt())
    NightMetric.BREATHING -> stringResource(R.string.day_unit_breaths, "%.1f".format(locale(), value))
    NightMetric.SLEEP_MINUTES -> formatMinutes(value.roundToInt())
}

/** [text] without its unit. */
@Composable
internal fun NightMetric.number(value: Double): String = when (this) {
    NightMetric.BREATHING -> "%.1f".format(locale(), value)
    NightMetric.SLEEP_MINUTES -> formatMinutes(value.roundToInt())
    else -> value.roundToInt().toString()
}

internal val NIGHT_ORDER = listOf(NightMetric.SLEEP_MINUTES, NightMetric.RESTING_HR, NightMetric.HRV, NightMetric.BREATHING, NightMetric.SPO2)

@Composable
internal fun VitalRow(v: Vital, onClick: (() -> Unit)? = null) {
    val range = v.range
    RangeRow(
        stringResource(v.metric.title), v.metric.text(v.value), v.value, range?.low, range?.high,
        range?.let { onDays("${v.metric.text(it.low)}\u00A0– ${v.metric.text(it.high)}", it.of) },
        inside = v.position == PersonalRange.Position.WITHIN, onClick = onClick,
    )
}

/** A number, its usual range in words, and where in that range it falls. */
@Composable
internal fun RangeRow(title: String, figure: String, value: Double, low: Double?, high: Double?, usual: String?, inside: Boolean = low != null && high != null && value in low..high, onClick: (() -> Unit)? = null) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().heightIn(min = 68.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, Modifier.weight(1f), style = Omb.text.rowTitle, color = c.text)
            Text(figure, style = Omb.text.figureS, color = c.text)
        }
        if (low != null && high != null && high > low) RangeBar(value, low, high, c.primary, inside)
        Text(
            if (usual != null) stringResource(R.string.day_normal, usual) else stringResource(R.string.low_learning, PersonalRange.MIN_NIGHTS),
            style = Omb.text.rowSub, color = c.textSecondary,
        )
    }
}

@Composable
internal fun RangeBar(value: Double, low: Double, high: Double, color: Color, inside: Boolean = value in low..high) {
    val c = Omb.colors
    // The usual range takes the middle half, so there is room to show how far outside a value fell.
    val place = (0.25 + 0.5 * (value - low) / (high - low)).coerceIn(0.02, 0.98).toFloat()
    Canvas(Modifier.fillMaxWidth().height(12.dp)) {
        val y = size.height / 2
        drawLine(c.textSecondary.copy(alpha = 0.25f), Offset(0f, y), Offset(size.width, y), 3.dp.toPx(), StrokeCap.Round)
        drawLine(color.copy(alpha = 0.4f), Offset(size.width * 0.25f, y), Offset(size.width * 0.75f, y), 6.dp.toPx(), StrokeCap.Round)
        drawCircle(if (inside) color else c.text, 5.5.dp.toPx(), Offset(size.width * place, y))
    }
}
