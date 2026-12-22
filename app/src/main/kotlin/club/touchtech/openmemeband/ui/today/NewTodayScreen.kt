package club.touchtech.openmemeband.ui.today

import android.Manifest
import android.content.ContentUris
import android.content.Intent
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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.protocol.activity.AlarmDrag
import club.touchtech.openmemeband.protocol.activity.DayAhead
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
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.TabScreen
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
import kotlinx.coroutines.delay

/**
 * Today: what matters at this hour, said first; the number behind it with the user's own normal beside it;
 * then the day itself, as a ribbon or a list; then the night's numbers. The cards it had before are one tap away.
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
    val live by health.live.collectAsStateWithLifecycle()
    LaunchedEffect(day) { vm.setDay(day) }
    LiveWatch(health, connected && isToday)

    val pageFlow = remember(model, day) { model.page(day) }
    val page by pageFlow.collectAsStateWithLifecycle(remember(model, day) { model.cached(day) })
    val extras = dayExtrasOf(vm, day)
    val dayLive = live.takeIf { isToday }
    val steps = extras?.inputs?.let { if (isToday) it.withLive(dayLive) else it }?.steps
    val now = rememberNow()

    val ring = page?.takeIf { it.bandAlarm != null }?.ahead?.firstOrNull { it.kind == DayAhead.Kind.ALARM }?.start
    var alarmSteps by remember(ring) { mutableIntStateOf(0) }
    var askAlarm by remember(ring) { mutableStateOf(false) }

    var sheet by rememberSaveable { mutableStateOf<TodaySheet?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var legend by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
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
            item(key = "story") {
                StoryCard(p, extras, steps, dayLive?.steps != null, now.takeIf { isToday }, settings.todayTone)
            }
            item(key = "day") {
                val shown = if (isToday) p.ribbon.until(now) else p.ribbon
                val pulse = dayLive?.heartRate?.takeIf { it > 0 }
                val nowText = if (pulse != null) stringResource(R.string.day_now_pulse, pulse) else stringResource(R.string.day_now)
                val movedTo = ring?.let { AlarmDrag.move(it, alarmSteps, now, ZoneId.systemDefault()) }
                val move = if (ring == null || movedTo == null || !isToday || !connected || settings.todayList) {
                    null
                } else {
                    AlarmMove(
                        note = if (movedTo == ring) null else sleepLeft(p, movedTo, now, short = true),
                        onSteps = { alarmSteps = it },
                        onDrop = { if (AlarmDrag.move(ring, alarmSteps, now, ZoneId.systemDefault()) != ring) askAlarm = true else alarmSteps = 0 },
                        onCancel = { alarmSteps = 0 },
                    )
                }
                val ahead = p.ahead.filter { it.start > now }
                    .map { if (it.kind == DayAhead.Kind.ALARM && movedTo != null) it.copy(start = movedTo) else it }.sortedBy { it.start }
                val open = { item: DayItem -> openItem(item, day, navigator) { context.startActivity(it) } }
                Column(
                    Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer)
                        .daySwipe(day, today, health::showDay).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.day_section), Modifier.weight(1f), style = Omb.text.cardTitle, color = Omb.colors.text)
                        if (!settings.todayList) TextButton(onClick = { legend = true }) { Text(stringResource(R.string.ribbon_legend_title)) }
                    }
                    if (settings.todayList) {
                        LivingList(shown, p.sports, p.ahead.filter { it.start > now }, now.takeIf { isToday }, nowText, onOpen = open)
                    } else {
                        LivingRibbon(shown, p.sports, ahead, now.takeIf { isToday }, nowText, alarm = move, onOpen = open)
                    }
                    if (move != null) Text(stringResource(R.string.day_alarm_hint), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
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
            item(key = "numbers") { Numbers(p, steps, stepsMinute(p, now.takeIf { isToday }, dayLive?.steps != null), day, navigator) }
        }
        if (connected) item(key = "sync") { syncCard() }
        item(key = "more") {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { more = !more }) { Text(stringResource(if (more) R.string.day_less else R.string.day_more)) }
                TextButton(onClick = { sheet = TodaySheet.TOOLS }) { Text(stringResource(R.string.phase9_tools_title)) }
            }
        }
        if (more) {
            item(key = "cards") { TodayDayCards(health, vm, day, today) { sheet = it } }
            item(key = "customize") { TextButton(onClick = { sheet = TodaySheet.CARDS }) { Text(stringResource(R.string.traxk_today_customize)) } }
        }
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
 * "6 h 40 in bed, 50 min less than you usually sleep", going to bed at the usual time. [short] keeps only the
 * difference: beside the ribbon there is one line for it, and the question asked on release has the whole sentence.
 */
@Composable
private fun sleepLeft(page: TodayPage, ring: Long, now: Long, short: Boolean = false): String? {
    val minutes = AlarmDrag.sleep(ring, page.facts.bedtimeMinute, now, ZoneId.systemDefault()) ?: return null
    val length = formatMinutes(minutes)
    val apart = page.facts.sleepNormal?.let { minutes - it.typical.roundToInt() } ?: return stringResource(R.string.day_alarm_sleep, length)
    val gap = formatMinutes(abs(apart))
    return when {
        abs(apart) < SAME_MINUTES -> if (short) stringResource(R.string.day_alarm_short_usual) else stringResource(R.string.day_alarm_sleep_usual, length)
        apart < 0 -> if (short) stringResource(R.string.day_alarm_short_less, gap) else stringResource(R.string.day_alarm_sleep_less, length, gap)
        else -> if (short) stringResource(R.string.day_alarm_short_more, gap) else stringResource(R.string.day_alarm_sleep_more, length, gap)
    }
}

private const val SAME_MINUTES = 10

/** With a sync older than this, the numbers say until when they go. */
private const val STALE_SECONDS = 45 * 60L

private fun minuteOf(epoch: Long): Int = Instant.ofEpochSecond(epoch).atZone(ZoneId.systemDefault()).let { it.hour * 60 + it.minute }

/** The clock, a minute at a time. */
@Composable
private fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L - System.currentTimeMillis() % 60_000L)
            now = System.currentTimeMillis() / 1000
        }
    }
    return now
}

private fun openItem(item: DayItem, day: LocalDate, navigator: Navigator, start: (Intent) -> Unit) {
    when (item) {
        is DayItem.Now -> Unit
        is DayItem.Past -> when (item.moment.kind) {
            MomentKind.SLEEP, MomentKind.NAP -> navigator.push(Route.Sleep(Instant.ofEpochSecond(item.moment.end).atZone(ZoneId.systemDefault()).toLocalDate()))
            MomentKind.WORKOUT -> navigator.push(Route.Workout(item.moment.start))
            MomentKind.WALK -> navigator.push(Route.MetricDetail(Metric.STEPS, day))
            MomentKind.PULSE_HIGH -> navigator.push(Route.MetricDetail(Metric.HEART_RATE, day))
            MomentKind.NO_READING -> Unit
        }
        is DayItem.Next -> when (item.item.kind) {
            DayAhead.Kind.ALARM -> navigator.push(Route.Alarms)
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
        Text(
            dayName(day),
            Modifier.weight(1f).clip(OmbShapes.small).clickable(onClickLabel = pick, role = Role.Button, onClick = onPick).padding(vertical = 8.dp),
            style = Omb.text.screenTitle, color = Omb.colors.text, textAlign = TextAlign.Center,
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

/** The colours of the hour: morning sun, plain day, evening rose, quiet night. */
@Composable
private fun toneOf(phase: TodayStory.Phase?): Pair<Color, Color> {
    val c = Omb.colors
    return when (phase) {
        TodayStory.Phase.MORNING -> c.sunContainer to c.onSunContainer
        TodayStory.Phase.EVENING -> c.roseContainer to c.onRoseContainer
        TodayStory.Phase.NIGHT -> c.surfaceContainer to c.text
        TodayStory.Phase.DAY, null -> c.primaryContainer to c.onPrimaryContainer
    }
}

/** The minute of the day the step count reaches: the last reading unless it is [live], the whole day with no [now]. */
private fun stepsMinute(page: TodayPage, now: Long?, live: Boolean): Int? =
    if (now == null) 1440 else (if (live) now else page.ribbon.until(now).readUntil)?.let { minuteOf(it) }

/** The conclusion, the number behind it, and why. */
@Composable
internal fun StoryCard(page: TodayPage, extras: DayExtras?, steps: Int?, stepsLive: Boolean, now: Long?, followHour: Boolean) {
    val zone = ZoneId.systemDefault()
    // Steps are only as recent as the last reading, so they are held against the same time on other days.
    val minute = stepsMinute(page, now, stepsLive)
    val facts = page.facts.copy(steps = steps?.takeIf { minute != null }, stepsNormal = minute?.let { page.pace.usual(it) })
    val headline = if (now != null) TodayStory.now(facts, now, zone) else TodayStory.past(facts)
    val phase = now?.takeIf { followHour }?.let { TodayStory.phase(Instant.ofEpochSecond(it).atZone(zone).hour) }
    val (container, ink) = toneOf(phase)
    val clock = rememberClock()
    val figure = when (headline.kind) {
        TodayStory.Kind.SLEPT_LESS, TodayStory.Kind.SLEPT_USUAL, TodayStory.Kind.SLEPT_MORE, TodayStory.Kind.SLEPT,
        TodayStory.Kind.SLEEP_LEFT, TodayStory.Kind.WORKOUT_NEXT,
        -> formatMinutes(headline.value)
        TodayStory.Kind.MOVED_LESS, TodayStory.Kind.MOVED_USUAL, TodayStory.Kind.MOVED_MORE, TodayStory.Kind.MOVED ->
            stringResource(R.string.day_steps, formatInt(headline.value))
        TodayStory.Kind.BEDTIME -> clock.ofDay(page.date, headline.value * 60)
        TodayStory.Kind.NO_NIGHT, TodayStory.Kind.NOTHING -> null
    }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(container).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(headlineText(headline, now != null), style = Omb.text.sheetTitle, color = ink)
        if (figure != null) Text(figure, style = Omb.text.figureL, color = ink)
        normalText(headline, page)?.let { Text(it, style = Omb.text.body, color = ink) }
        whyText(headline, page, extras, steps)?.let { Text(it, style = Omb.text.body, color = ink) }
    }
}

@Composable
internal fun headlineText(h: TodayStory.Headline, today: Boolean): String = stringResource(
    when (h.kind) {
        TodayStory.Kind.SLEPT_LESS -> R.string.day_slept_less
        TodayStory.Kind.SLEPT_USUAL -> R.string.day_slept_usual
        TodayStory.Kind.SLEPT_MORE -> R.string.day_slept_more
        TodayStory.Kind.SLEPT -> R.string.day_slept
        TodayStory.Kind.NO_NIGHT -> R.string.day_no_night
        TodayStory.Kind.MOVED_LESS -> if (today) R.string.day_moved_less else R.string.day_moved_less_past
        TodayStory.Kind.MOVED_USUAL -> if (today) R.string.day_moved_usual else R.string.day_moved_usual_past
        TodayStory.Kind.MOVED_MORE -> if (today) R.string.day_moved_more else R.string.day_moved_more_past
        TodayStory.Kind.MOVED -> if (today) R.string.day_moved else R.string.day_moved_past
        TodayStory.Kind.WORKOUT_NEXT -> R.string.day_workout_next
        TodayStory.Kind.SLEEP_LEFT -> R.string.day_sleep_left
        TodayStory.Kind.BEDTIME -> R.string.day_bedtime_usual
        TodayStory.Kind.NOTHING -> if (today) R.string.day_nothing else R.string.day_nothing_past
    },
)

@Composable
private fun normalText(h: TodayStory.Headline, page: TodayPage): String? {
    val n = h.normal
    return when (h.kind) {
        TodayStory.Kind.SLEPT_LESS, TodayStory.Kind.SLEPT_USUAL, TodayStory.Kind.SLEPT_MORE ->
            n?.let { stringResource(R.string.day_normal, "${formatMinutes(it.low.roundToInt())} – ${formatMinutes(it.high.roundToInt())}") }
        TodayStory.Kind.SLEEP_LEFT, TodayStory.Kind.BEDTIME -> n?.let { stringResource(R.string.day_normal_sleep, formatMinutes(it.typical.roundToInt())) }
        TodayStory.Kind.MOVED_LESS, TodayStory.Kind.MOVED_USUAL, TodayStory.Kind.MOVED_MORE ->
            n?.let { stringResource(R.string.day_normal_steps, "${formatInt(it.low.roundToInt())} – ${formatInt(it.high.roundToInt())}") }
        TodayStory.Kind.SLEPT -> (PersonalRange.MIN_NIGHTS - page.nights).takeIf { it > 0 }?.let { pluralStringResource(R.plurals.day_nights_missing, it, it) }
        else -> null
    }
}

@Composable
private fun whyText(h: TodayStory.Headline, page: TodayPage, extras: DayExtras?, steps: Int?): String? {
    val night = h.kind in listOf(TodayStory.Kind.SLEPT_LESS, TodayStory.Kind.SLEPT_USUAL, TodayStory.Kind.SLEPT_MORE, TodayStory.Kind.SLEPT)
    return when {
        h.kind == TodayStory.Kind.WORKOUT_NEXT -> extras?.readiness?.score?.let { stringResource(R.string.day_why_readiness, it.value) + " " + readinessReason(it.reason) }
        h.kind == TodayStory.Kind.NO_NIGHT -> stringResource(R.string.day_no_night_why)
        !night -> null
        page.odd != null -> page.odd?.let { odd ->
            val above = odd.position == PersonalRange.Position.ABOVE
            stringResource(if (above) R.string.day_why_above else R.string.day_why_below, stringResource(odd.metric.title), odd.metric.text(odd.value))
        }
        page.vitals.any { it.metric != NightMetric.SLEEP_MINUTES && it.range != null } -> stringResource(R.string.day_why_calm)
        else -> steps?.let { stringResource(R.string.day_steps, formatInt(it)) }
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

/** Each of the night's numbers and the day's steps, with what is usual beside it. */
@Composable
internal fun Numbers(page: TodayPage, steps: Int?, minute: Int?, day: LocalDate, navigator: Navigator) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.day_numbers))
        val pace = minute?.let { page.pace.usual(it) }
        if (page.vitals.isEmpty() && steps == null) Text(stringResource(R.string.h_no_data_body), style = Omb.text.body, color = Omb.colors.textSecondary)
        RowGroup {
            page.vitals.sortedBy { NIGHT_ORDER.indexOf(it.metric) }.forEach { v ->
                row { VitalRow(v) { navigator.push(if (v.metric == NightMetric.RESTING_HR) Route.MetricDetail(Metric.HEART_RATE, day) else Route.Sleep(day)) } }
            }
            if (steps != null) {
                row {
                    RangeRow(
                        stringResource(R.string.h_steps), formatInt(steps), steps.toDouble(), pace?.low, pace?.high,
                        pace?.let { "${formatInt(it.low.roundToInt())} – ${formatInt(it.high.roundToInt())}" },
                    ) { navigator.push(Route.MetricDetail(Metric.STEPS, day)) }
                }
            }
        }
    }
}

internal val NIGHT_ORDER = listOf(NightMetric.SLEEP_MINUTES, NightMetric.RESTING_HR, NightMetric.HRV, NightMetric.BREATHING, NightMetric.SPO2)

@Composable
internal fun VitalRow(v: Vital, onClick: (() -> Unit)? = null) {
    val range = v.range
    // Oxygen can't go past 100, whatever the spread says.
    val high = range?.high?.let { if (v.metric == NightMetric.SPO2) minOf(it, 100.0) else it }
    RangeRow(
        stringResource(v.metric.title), v.metric.text(v.value), v.value, range?.low, high,
        if (range != null && high != null) "${v.metric.text(range.low)} – ${v.metric.text(high)}" else null,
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
        if (low != null && high != null && high > low) RangeBar(value, low, high, inside)
        Text(
            if (usual != null) stringResource(R.string.day_normal, usual) else stringResource(R.string.day_normal_unknown),
            style = Omb.text.rowSub, color = c.textSecondary,
        )
    }
}

@Composable
private fun RangeBar(value: Double, low: Double, high: Double, inside: Boolean) {
    val c = Omb.colors
    // The usual range takes the middle half, so there is room to show how far outside a value fell.
    val place = (0.25 + 0.5 * (value - low) / (high - low)).coerceIn(0.02, 0.98).toFloat()
    Canvas(Modifier.fillMaxWidth().height(12.dp)) {
        val y = size.height / 2
        drawLine(c.textSecondary.copy(alpha = 0.25f), Offset(0f, y), Offset(size.width, y), 3.dp.toPx(), StrokeCap.Round)
        drawLine(c.primary.copy(alpha = 0.45f), Offset(size.width * 0.25f, y), Offset(size.width * 0.75f, y), 6.dp.toPx(), StrokeCap.Round)
        drawCircle(if (inside) c.primary else c.text, 5.5.dp.toPx(), Offset(size.width * place, y))
    }
}
