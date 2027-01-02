package club.touchtech.openmemeband.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.rememberLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.ui.sounds.SoundNightScreen
import club.touchtech.openmemeband.ui.sounds.SoundsScreen
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.ui.intake.IntakeScreen
import club.touchtech.openmemeband.ui.labs.LabDayScreen
import club.touchtech.openmemeband.ui.labs.LabSeriesScreen
import club.touchtech.openmemeband.ui.labs.LabsScreen
import club.touchtech.openmemeband.SharedToApp
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.ask.AskChatScreen
import club.touchtech.openmemeband.ui.ask.AskScreen
import club.touchtech.openmemeband.ui.alerts.AlertsScreen
import club.touchtech.openmemeband.ui.alerts.AppPickerScreen
import club.touchtech.openmemeband.ui.alerts.AppRulesListScreen
import club.touchtech.openmemeband.ui.alerts.AppRulesScreen
import club.touchtech.openmemeband.ui.alerts.FavouriteContactsScreen
import club.touchtech.openmemeband.ui.alerts.QuickRepliesScreen
import club.touchtech.openmemeband.ui.alerts.RhythmEditorScreen
import club.touchtech.openmemeband.ui.alerts.VibrationScreen
import club.touchtech.openmemeband.ui.band.AlarmsScreen
import club.touchtech.openmemeband.ui.band.DaysOffScreen
import club.touchtech.openmemeband.ui.band.PhoneAlarmScreen
import club.touchtech.openmemeband.ui.band.PhotoFaceScreen
import club.touchtech.openmemeband.ui.band.FacesAppsScreen
import club.touchtech.openmemeband.ui.band.QrCodesScreen
import club.touchtech.openmemeband.ui.band.TasksScreen
import club.touchtech.openmemeband.ui.band.TraxkBandScreen
import club.touchtech.openmemeband.ui.band.TvRemoteScreen
import club.touchtech.openmemeband.ui.band.WorldClocksScreen
import club.touchtech.openmemeband.ui.bandsettings.BandLayoutScreen
import club.touchtech.openmemeband.ui.bandsettings.BandWidgetsScreen
import club.touchtech.openmemeband.ui.bandsettings.DisplayLockScreen
import club.touchtech.openmemeband.ui.bandsettings.NavigationScreen
import club.touchtech.openmemeband.ui.bandsettings.WeatherMusicScreen
import club.touchtech.openmemeband.ui.components.ChartBackdrop
import club.touchtech.openmemeband.ui.components.ChartFocus
import club.touchtech.openmemeband.ui.components.LocalChartFocus
import club.touchtech.openmemeband.ui.components.LocalChartLayer
import club.touchtech.openmemeband.ui.components.LocalFootHeights
import club.touchtech.openmemeband.ui.components.LocalTabWindows
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.ReadWhileOpen
import club.touchtech.openmemeband.ui.components.TabWindows
import club.touchtech.openmemeband.ui.components.arrives
import club.touchtech.openmemeband.ui.components.Opening
import club.touchtech.openmemeband.ui.components.LocalToTop
import club.touchtech.openmemeband.ui.components.ToTop
import club.touchtech.openmemeband.ui.components.LocalOpenedFrom
import club.touchtech.openmemeband.ui.components.OpenedFrom
import club.touchtech.openmemeband.ui.components.drawnAt
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.control.ControlHistoryScreen
import club.touchtech.openmemeband.ui.control.ControlTab
import club.touchtech.openmemeband.ui.control.OnlyOnBandScreen
import club.touchtech.openmemeband.ui.cpap.CpapNightScreen
import club.touchtech.openmemeband.ui.cpap.CpapScreen
import club.touchtech.openmemeband.ui.discoveries.DiscoveriesScreen
import club.touchtech.openmemeband.ui.discoveries.ExplorerScreen
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.hometest.BalanceTestScreen
import club.touchtech.openmemeband.ui.hometest.BalanceTryScreen
import club.touchtech.openmemeband.ui.hometest.ChairTestScreen
import club.touchtech.openmemeband.ui.hometest.ChairTryScreen
import club.touchtech.openmemeband.ui.hometest.StandRunScreen
import club.touchtech.openmemeband.ui.hometest.StandTestScreen
import club.touchtech.openmemeband.ui.hometest.HomeTestsScreen
import club.touchtech.openmemeband.ui.hometest.WalkRunScreen
import club.touchtech.openmemeband.ui.hometest.WalkTestScreen
import club.touchtech.openmemeband.ui.lists.CycleScreen
import club.touchtech.openmemeband.ui.lists.SosContactsScreen
import club.touchtech.openmemeband.ui.movers.HeartMoverScreen
import club.touchtech.openmemeband.ui.movers.HeartMoversAllScreen
import club.touchtech.openmemeband.ui.movers.HeartMoversScreen
import club.touchtech.openmemeband.ui.overview.LinksScreen
import club.touchtech.openmemeband.ui.overview.HeartAnswersScreen
import club.touchtech.openmemeband.ui.overview.HeartScoreScreen
import club.touchtech.openmemeband.ui.overview.WeeksScreen
import club.touchtech.openmemeband.ui.nav.LocalNav
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.omron.OmronScreen
import club.touchtech.openmemeband.ui.overview.AreaScreen
import club.touchtech.openmemeband.ui.overview.AnalysesScreen
import club.touchtech.openmemeband.ui.overview.DayNotesScreen
import club.touchtech.openmemeband.ui.overview.NoteSettingsScreen
import club.touchtech.openmemeband.ui.overview.OverviewTab
import club.touchtech.openmemeband.ui.pressure.PRESSURE
import club.touchtech.openmemeband.ui.pressure.PressureScreen
import club.touchtech.openmemeband.ui.recordings.NightRecordingScreen
import club.touchtech.openmemeband.ui.recordings.NightRecordingsScreen
import club.touchtech.openmemeband.ui.ribbon.RibbonFieldScreen
import club.touchtech.openmemeband.ui.rules.AutomationsScreen
import club.touchtech.openmemeband.ui.settings.OtherAppMetricScreen
import club.touchtech.openmemeband.ui.settings.SettingsSubScreen
import club.touchtech.openmemeband.ui.settings.SetupFlowScreen
import club.touchtech.openmemeband.ui.theme.BarLook
import club.touchtech.openmemeband.ui.theme.LocalBarLook
import club.touchtech.openmemeband.ui.theme.LocalOmbColors
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.BreathingScreen
import club.touchtech.openmemeband.ui.today.GoalPausesScreen
import club.touchtech.openmemeband.ui.today.LifeModesScreen
import club.touchtech.openmemeband.ui.today.ActiveScreen
import club.touchtech.openmemeband.ui.today.LightScreen
import club.touchtech.openmemeband.ui.today.MetricDetailScreen
import club.touchtech.openmemeband.ui.today.SymptomsScreen
import club.touchtech.openmemeband.ui.today.TipsScreen
import club.touchtech.openmemeband.ui.today.TodayTab
import club.touchtech.openmemeband.ui.today.WristQuestionsScreen
import club.touchtech.openmemeband.ui.today.openStorage
import club.touchtech.openmemeband.ui.trends.SleepScreen
import club.touchtech.openmemeband.ui.trends.TrendsTab
import club.touchtech.openmemeband.ui.update.UpdateHost
import club.touchtech.openmemeband.ui.weight.BODY_FAT
import club.touchtech.openmemeband.ui.weight.ScaleScreen
import club.touchtech.openmemeband.ui.weight.WEIGHT
import club.touchtech.openmemeband.ui.workouts.SportZonesScreen
import club.touchtech.openmemeband.ui.workouts.ExerciseScreen
import club.touchtech.openmemeband.ui.workouts.ExercisesScreen
import club.touchtech.openmemeband.ui.workouts.MuscleSetsScreen
import club.touchtech.openmemeband.ui.workouts.RecordsScreen
import club.touchtech.openmemeband.ui.workouts.StrengthLogScreen
import club.touchtech.openmemeband.ui.workouts.StrengthSessionScreen
import club.touchtech.openmemeband.ui.workouts.TrainingMonthsScreen
import club.touchtech.openmemeband.ui.workouts.TrainingWeeksScreen
import club.touchtech.openmemeband.ui.workouts.Vo2Screen
import club.touchtech.openmemeband.ui.workouts.TrainingCalendarScreen
import club.touchtech.openmemeband.ui.workouts.WorkoutDetailScreen
import club.touchtech.openmemeband.ui.workouts.WorkoutsTab
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withContext

/** The sheets that are open, the one in front last: it is the one to show the messages. Behind it their time would run out unseen. */
internal val LocalOpenSheets = staticCompositionLocalOf<SnapshotStateList<Any>> { error("No list of sheets") }

/** A pushed screen and how deep in the stack it is (1 = right on top of a tab). */
private data class PushedEntry(val depth: Int, val route: Route) {
    /** The name [Places] keeps it by. */
    val place get() = "route:$depth:$route"

    /** Whether it can begin again with nothing of the person's lost: no exercise under way, nothing half written. */
    val beginsAgain get() = route is Route.Sleep || route is Route.MetricDetail || route == Route.Discoveries || route == Route.HeartMovers
}

private val Tab.place get() = "tab:$name"

/** Whether this is the page of a strength session that [route] asks for. Each of them may know that session by another start, so only the log can tell. */
private suspend fun Route?.shows(context: Context, route: Route): Boolean {
    if (this !is Route.StrengthSession || route !is Route.StrengthSession) return false
    val sessions = withContext(Dispatchers.IO) { StrengthLogStore.sessions(context) }
    return StrengthLog.ofPage(sessions, start, System.currentTimeMillis() / 1000, alone)?.isOf(route.start) == true
}

/** What each tab and page goes on from: its scroll position, its day, its open cards. [starts] is how often each of them began again. */
private class Places(private val saved: SaveableStateHolder, starts: MutableState<Map<String, Int>>) {
    private var starts by starts

    @Composable
    fun Keep(place: String, content: @Composable () -> Unit) = key(starts[place]) { saved.SaveableStateProvider(place, content) }

    /** Of a page that is gone. */
    fun forget(place: String) {
        saved.removeState(place)
        starts -= place
    }

    /** Forgets it even while it is on screen, where it is made anew. */
    fun startOver(place: String) {
        saved.removeState(place)
        starts += place to (starts[place] ?: 0) + 1
    }
}

/** How often the open app looks whether the date changed; a check is one comparison. */
private const val DATE_CHECK_MS = 15_000L
private const val BAND_CHECK_MS = 60_000L

/** How long a page has to cover the tab before the tab rests. */
private const val REST_MS = 5_000L

private const val PUSH_MS = 400
private const val POP_MS = 350

/** How far the screen underneath shifts aside, as a share of the width. */
private const val UNDER_SHIFT = 0.3f

/** Material's emphasized easing: a quick start and a long, soft landing. */
private val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/**
 * Which pushed screens are drawn and how far the move between them has got. One number places
 * everything, so a move cut short by the next one (Back, then straight into another screen) can't
 * leave a screen half way.
 */
@Stable
private class ScreenSlide(start: PushedEntry?) {
    /** The screen on show, or the one being moved to. Null is the tabs. */
    var to by mutableStateOf(start)
        private set

    /** The screen being left, while [moving]. */
    var from by mutableStateOf<PushedEntry?>(null)
        private set

    var moving by mutableStateOf(false)
        private set

    /** 0 with [from] in place, 1 with [to] in place. */
    private val progress = Animatable(1f)

    /** Going deeper (or swapping one screen for another), as against going back. */
    private val forward get() = to.let { it != null && it.depth >= (from?.depth ?: 0) }

    /** Where [entry] sits, in screen widths: 0 in place, 1 fully off at the end side. */
    fun offsetOf(entry: PushedEntry): Float {
        if (!moving) return 0f
        val p = progress.value
        return if (forward) {
            if (entry == to) 1f - p else -UNDER_SHIFT * p
        } else {
            if (entry == from) p else -UNDER_SHIFT * (1f - p)
        }
    }

    /** How covered the tabs are, 0..1. */
    val covered: Float
        get() = when {
            !moving -> if (to != null) 1f else 0f
            from == null -> progress.value
            to == null -> 1f - progress.value
            else -> 1f
        }

    /** Where the screen stood when a back swipe took hold of it: not 0 if it was still coming in. */
    private var swipeFrom = 0f

    /** A back swipe has begun on [top], uncovering [below]. */
    suspend fun startSwipe(top: PushedEntry?, below: PushedEntry?) {
        // Caught while still sliding in over [below]: the swipe carries on from where it is.
        swipeFrom = if (moving && to == top && from == below) 1f - progress.value else 0f
        from = top
        to = below
        moving = true
        progress.snapTo(swipeFrom)
    }

    suspend fun swipeTo(fraction: Float) = progress.snapTo(swipeFrom + (1f - swipeFrom) * fraction.coerceIn(0f, 1f))

    /** Moves to [entry], the screen the navigator now has on top, from wherever things are. */
    suspend fun settle(entry: PushedEntry?, still: Boolean) {
        when {
            // Already there, or on the way (a back swipe that went through).
            entry == to -> if (!moving) return
            // Turned around mid-move: a back swipe let go, or Back during a push.
            moving && entry == from -> {
                from = to
                to = entry
                progress.snapTo(1f - progress.value)
            }
            else -> {
                from = to
                to = entry
                moving = true
                progress.snapTo(0f)
            }
        }
        val left = 1f - progress.value
        val spec = when {
            // Picked up part way: finish in the time that part would take, slowing to a stop.
            left < 1f -> tween((POP_MS * left).toInt(), easing = LinearOutSlowInEasing)
            forward -> tween(PUSH_MS, easing = Emphasized)
            else -> tween<Float>(POP_MS, easing = FastOutSlowInEasing)
        }
        if (still) progress.snapTo(1f) else progress.animateTo(1f, spec)
        moving = false
        from = null
    }
}

private val tabs = listOf(
    Triple(Tab.TODAY, R.string.tab_today, R.drawable.ic_nav_today),
    Triple(Tab.TRENDS, R.string.tab_trends, R.drawable.ic_nav_trends),
    Triple(Tab.HEALTH, R.string.tab_health, R.drawable.ic_nav_health),
    Triple(Tab.WORKOUTS, R.string.tab_workouts, R.drawable.ic_nav_workouts),
    Triple(Tab.BAND, R.string.tab_control, R.drawable.ic_tune),
)

/**
 * Five tabs (Today, Trends, Health, Workouts, Band); everything else is pushed over them without the
 * bottom bar. Until a band and key are saved, Setup is shown instead of the tabs.
 */
@Composable
fun AppShell(startOnSetup: Boolean) {
    val navigator: Navigator = viewModel()
    navigator.start(startOnSetup)
    val messages: AppMessages = viewModel()
    val sheets = remember { mutableStateListOf<Any>() }
    val feet = remember { mutableStateMapOf<Any, Int>() }
    val saved = rememberSaveableStateHolder()
    // Kept too: what a place saved is found again only under the same count.
    val starts = rememberSaveable { mutableStateOf(emptyMap<String, Int>()) }
    val places = remember(saved, starts) { Places(saved, starts) }
    val windows = remember(navigator) { TabWindows(covered = { navigator.top != null }) }
    val health: HealthViewModel = viewModel()
    SnackbarBridge(messages)
    UpdateHost()
    // Shared from another app: open QR codes, which takes the picture or text.
    val shared by SharedToApp.pending.collectAsState()
    LaunchedEffect(shared, navigator.setupRoot) {
        if (shared != null && !navigator.setupRoot && navigator.top != Route.QrCodes) {
            windows.giveWay()
            navigator.select(Tab.BAND)
            navigator.push(Route.QrCodes)
        }
    }
    // Asked for by a notification or a widget: it opens as new, however the app was left.
    val context = LocalContext.current
    val requested by RouteRequest.pending.collectAsState()
    LaunchedEffect(requested, navigator.setupRoot) {
        if (!navigator.setupRoot) requested?.let {
            val isThere = navigator.top.shows(context, it)
            RouteRequest.consume()
            windows.giveWay()
            if (isThere) return@let
            PushedEntry(navigator.stack.size, it).let { top -> if (navigator.top == it && top.beginsAgain) places.startOver(top.place) }
            navigator.open(it)
        }
    }
    val requestedTab by RouteRequest.tab.collectAsState()
    LaunchedEffect(requestedTab, navigator.setupRoot) {
        if (!navigator.setupRoot) requestedTab?.let {
            RouteRequest.consume()
            windows.giveWay()
            places.startOver(it.place)
            if (it == Tab.TODAY) health.showDay(LocalDate.now())
            navigator.select(it)
        }
    }
    val entry = navigator.top?.let { PushedEntry(navigator.stack.size, it) }
    val slide = remember { ScreenSlide(entry) }
    // The tab stays composed under a pushed screen, so its search box would keep the keyboard open over it.
    val focus = LocalFocusManager.current
    LaunchedEffect(entry) { focus.clearFocus() }
    val chartFocus = remember { ChartFocus() }
    val barLook = remember { BarLook() }
    // How far a back swipe has got, 0..1; below zero while there is none.
    var backSwipe by remember { mutableFloatStateOf(-1f) }
    FollowDate(health)
    FollowBand()
    BackHandler(enabled = navigator.backGoesToToday) { navigator.select(Tab.TODAY) }
    PredictiveBackHandler(enabled = navigator.stack.isNotEmpty()) { swipe ->
        try {
            swipe.collect { backSwipe = it.progress }
            backSwipe = -1f
            navigator.back()
        } catch (e: CancellationException) {
            backSwipe = -1f
            throw e
        }
    }
    // Read through this, so the shell isn't recomposed for every step of the swipe.
    val swiping by remember { derivedStateOf { backSwipe >= 0f } }
    val still = LocalReduceMotion.current
    // What each page was opened from, when it was opened from something on the screen: it grows out of it and Back takes it into it again.
    val openedFrom = remember { OpenedFrom() }
    val origins = remember { mutableStateMapOf<String, Rect>() }
    val toTop = remember { ToTop() }
    LaunchedEffect(entry, swiping) {
        openedFrom.next?.let { from -> if (entry != null) origins[entry.place] = from }
        openedFrom.next = null
        if (swiping) {
            // The screen follows the swipe, showing what Back would return to.
            val below = navigator.stack.getOrNull(navigator.stack.lastIndex - 1)?.let { PushedEntry(navigator.stack.size - 1, it) }
            slide.startSwipe(entry, below)
            snapshotFlow { backSwipe }.collect { if (it >= 0f) slide.swipeTo(it) }
        } else {
            slide.settle(entry, still)
        }
    }

    CompositionLocalProvider(
        LocalNav provides navigator,
        LocalOpenedFrom provides openedFrom,
        LocalToTop provides toTop,
        LocalOpenSheets provides sheets,
        LocalFootHeights provides feet,
        LocalChartFocus provides chartFocus,
        LocalBarLook provides barLook,
    ) {
        Box(Modifier.fillMaxSize().background(Omb.colors.surface)) {
            val top = navigator.top
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            val dir = if (rtl) -1f else 1f
            // The tab stays composed under a pushed screen, so its scroll position survives Back. It
            // shifts aside a little as a screen comes in over it.
            // While a screen covers it, TalkBack must not read or press what is hidden underneath.
            val hidden = slide.to != null && !slide.moving
            // Covered for a while, it rests as it does with the app closed: it reads nothing again and doesn't keep the band counting
            // its live pulse for nobody. A glance at a page isn't worth stopping for, and under a page opened first the tab still loads.
            var rests by remember { mutableStateOf(false) }
            LaunchedEffect(hidden) {
                rests = false
                if (hidden) {
                    delay(REST_MS)
                    rests = true
                }
            }
            val tabLife = rememberLifecycleOwner(maxLifecycle = if (hidden && rests) Lifecycle.State.CREATED else Lifecycle.State.RESUMED)
            // The bottom bar stays where it is, under the keyboard: a tab gives up only what the keyboard takes above it.
            var bar by remember { mutableIntStateOf(0) }
            val bottomBar = WindowInsets(bottom = if (navigator.setupRoot) 0 else bar)
            Column(
                Modifier
                    .fillMaxSize()
                    .then(if (hidden) Modifier.clearAndSetSemantics {} else Modifier)
                    .graphicsLayer {
                        // Under a page that grows out of it, the tab stays where it is.
                        val grows = (slide.to ?: entry)?.place in origins
                        translationX = if (grows) 0f else -dir * size.width * UNDER_SHIFT * slide.covered
                    },
            ) {
                Box(Modifier.weight(1f).windowInsetsPadding(WindowInsets.sides).consumeWindowInsets(bottomBar).imePadding()) {
                    if (navigator.setupRoot) {
                        SetupFlowScreen(asRoot = true)
                    } else {
                        // Each tab keeps its saveable state (scroll position, expanded rows) when you switch away.
                        val tab = navigator.tab
                        Box(Modifier.arrives(tab)) {
                        places.Keep(tab.place) {
                            CompositionLocalProvider(LocalTabWindows provides windows, LocalLifecycleOwner provides tabLife) {
                                when (tab) {
                                    Tab.TODAY -> TodayTab()
                                    Tab.TRENDS -> TrendsTab()
                                    Tab.HEALTH -> OverviewTab()
                                    Tab.WORKOUTS -> WorkoutsTab()
                                    Tab.BAND -> ControlTab()
                                }
                            }
                        }
                        }
                    }
                }
                if (!navigator.setupRoot) BottomBar(navigator.tab, Modifier.onSizeChanged { bar = it.height }) {
                    if (it == navigator.tab && navigator.top == null) toTop.taps++ else navigator.select(it)
                }
            }
            // Pushed screens slide in from the end over what they cover, which shifts aside a little;
            // Back slides them out the way they came. The deeper screen is always the one on top.
            val layers = listOfNotNull(slide.from.takeIf { slide.moving }, slide.to).distinct().sortedBy { it.depth }
            val surface = Omb.colors.surface
            layers.forEach { shown ->
                // By its name, not by itself: a route with an enum in it has another hash code in each process, and what the page keeps goes by that.
                key(shown.place) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val from = origins[shown.place]
                                val away = slide.offsetOf(shown)
                                when {
                                    from == null -> translationX = dir * size.width * away
                                    // [away] is 0 in place and 1 gone; negative is being covered by a deeper page, which slides as usual.
                                    away > 0f -> {
                                        shape = Opening(from, 1f - away)
                                        clip = true
                                        alpha = ((1f - away) * 3f).coerceAtMost(1f)
                                    }
                                    else -> translationX = dir * size.width * away
                                }
                            }
                            .background(surface)
                            // Touches on a screen's empty parts stop here, not on what it covers.
                            .pointerInput(Unit) {}
                            .windowInsetsPadding(WindowInsets.sides)
                            .imePadding(),
                    ) {
                        // Keyed by stack position, so a screen you come back to keeps its scroll position.
                        places.Keep(shown.place) {
                            CompositionLocalProvider(LocalChartLayer provides shown) { RouteScreen(shown.route) }
                        }
                        // A screen on its way out (or being covered) takes no taps: a second Back on one
                        // sliding away would pop the screen under it too. Laid over it, so it gets them first.
                        if (slide.moving && shown != slide.to) {
                            Box(
                                Modifier.matchParentSize().pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) awaitPointerEvent().changes.forEach { it.consume() }
                                    }
                                },
                            )
                        }
                    }
                }
            }
            // Forget the saved state of screens that were popped, so reopening one starts fresh. Waits
            // until the slide has caught up with the stack and stopped, so the popped screen is gone
            // (it saves its state once more as it goes) and one pushed again meanwhile is left alone.
            val live = navigator.stack.mapIndexed { i, route -> PushedEntry(i + 1, route).place }.toSet()
            val seen = remember { mutableSetOf<String>() }
            val settled = !slide.moving && slide.to == entry
            LaunchedEffect(live, settled) {
                seen.addAll(live)
                if (!settled) return@LaunchedEffect
                (seen - live).forEach { places.forget(it); origins.remove(it) }
                seen.retainAll(live)
            }
            ChartBackdrop(chartFocus)
            if (sheets.isEmpty()) {
                val foot = if (top != null || navigator.setupRoot) feet.values.maxOrNull() ?: 0 else 0
                MessagesHost(
                    messages,
                    Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.sides)
                        // Above the keyboard, above the bottom bar on a tab, above the button at the foot of a page that has one.
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime).let { if (top == null) it.union(bottomBar) else it })
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp + with(LocalDensity.current) { foot.toDp() }),
                )
            }
        }
    }
}

/** What the phone puts over the sides of the app when it lies down: its camera and its three buttons. */
private val WindowInsets.Companion.sides @Composable get() = safeDrawing.only(WindowInsetsSides.Horizontal)

/** Keeps "today" right while the app is open: past midnight, after a clock change and on coming back to it. */
@Composable
private fun FollowDate(health: HealthViewModel) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                health.followDate()
                delay(DATE_CHECK_MS)
            }
        }
    }
}

/** What was changed in the band's own menus shows as soon as the app is opened, and within a minute while it stays open. */
@Composable
private fun FollowBand() {
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    ReadWhileOpen(link is LinkState.Connected, everyMillis = BAND_CHECK_MS) { context.features.readAgain() }
}

@Composable
private fun RouteScreen(route: Route) {
    when (route) {
        is Route.HealthArea -> AreaScreen(route.area)
        is Route.Sleep -> SleepScreen(route.day, route.period)
        Route.NightRecordings -> NightRecordingsScreen()
        is Route.NightRecording -> NightRecordingScreen(route.key)
        Route.NightSounds -> SoundsScreen()
        is Route.SoundNight -> SoundNightScreen(route.start)
        Route.Cpap -> CpapScreen()
        is Route.CpapNight -> CpapNightScreen(route.evening)
        is Route.Omron -> OmronScreen(route.model)
        is Route.MetricDetail -> MetricDetailScreen(route.metric, route.day, route.period)
        is Route.ActiveMinutes -> ActiveScreen(route.day)
        is Route.LightMovement -> LightScreen(route.day)
        is Route.Workout -> WorkoutDetailScreen(route.start)
        is Route.OtherAppMetric -> when (route.kind) {
            PRESSURE -> PressureScreen(offerWeek = route.week)
            WEIGHT, BODY_FAT -> ScaleScreen(route.kind)
            else -> OtherAppMetricScreen(route.kind)
        }
        Route.SportZones -> SportZonesScreen()
        Route.TrainingCalendar -> TrainingCalendarScreen()
        Route.StrengthLog -> StrengthLogScreen()
        is Route.StrengthSession -> StrengthSessionScreen(route.start, route.alone)
        Route.StrengthExercises -> ExercisesScreen()
        is Route.StrengthExercise -> ExerciseScreen(route.name)
        Route.MuscleSets -> MuscleSetsScreen()
        Route.Records -> RecordsScreen()
        Route.Vo2Max -> Vo2Screen()
        Route.HomeTests -> HomeTestsScreen()
        Route.BalanceTest -> BalanceTestScreen()
        Route.BalanceTry -> BalanceTryScreen()
        Route.ChairTest -> ChairTestScreen()
        Route.ChairTry -> ChairTryScreen()
        Route.StandTest -> StandTestScreen()
        Route.StandRun -> StandRunScreen()
        Route.WalkTest -> WalkTestScreen()
        Route.WalkRun -> WalkRunScreen()
        is Route.TrainingWeeks -> TrainingWeeksScreen(route.sport)
        is Route.TrainingMonths -> TrainingMonthsScreen(route.sport, route.day)
        Route.Symptoms -> SymptomsScreen()
        Route.Discoveries -> DiscoveriesScreen()
        Route.Intake -> IntakeScreen()
        Route.Labs -> LabsScreen()
        is Route.LabDay -> LabDayScreen(route.day)
        is Route.LabSeries -> LabSeriesScreen(route.series)
        Route.HeartMovers -> HeartMoversScreen()
        Route.HealthLinks -> LinksScreen()
        Route.HealthWeeks -> WeeksScreen()
        Route.HealthHeart -> HeartScoreScreen()
        Route.HealthHeartAnswers -> HeartAnswersScreen()
        Route.Ask -> AskScreen()
        Route.AskChat -> AskChatScreen()
        Route.DayNotes -> DayNotesScreen()
        Route.NoteSettings -> NoteSettingsScreen()
        Route.Analyses -> AnalysesScreen()
        Route.HeartMoversAll -> HeartMoversAllScreen()
        is Route.HeartMover -> HeartMoverScreen(route)
        Route.RibbonField -> RibbonFieldScreen()
        Route.Explorer -> ExplorerScreen()
        Route.Breathing -> BreathingScreen()
        is Route.Tips -> TipsScreen(route.suggested)
        Route.GoalPauses -> GoalPausesScreen()
        Route.WristQuestions -> WristQuestionsScreen()
        Route.LifeModes -> LifeModesScreen()
        is Route.MarkDays -> LifeModesScreen(route)
        Route.Alarms -> AlarmsScreen()
        Route.DaysOff -> DaysOffScreen()
        Route.PhoneAlarm -> PhoneAlarmScreen()
        Route.Tasks -> TasksScreen()
        Route.WorldClocks -> WorldClocksScreen()
        Route.FacesApps -> FacesAppsScreen()
        Route.PhotoFace -> PhotoFaceScreen()
        Route.Navigation -> NavigationScreen()
        Route.QrCodes -> QrCodesScreen()
        Route.TraxkBand -> TraxkBandScreen()
        Route.TvRemote -> TvRemoteScreen()
        Route.DisplayLock -> DisplayLockScreen()
        Route.BandLayout -> BandLayoutScreen()
        Route.BandWidgets -> BandWidgetsScreen()
        Route.WeatherMusic -> WeatherMusicScreen()
        Route.Cycle -> CycleScreen()
        Route.Alerts -> AlertsScreen()
        Route.AppPicker -> AppPickerScreen()
        Route.AppRulesList -> AppRulesListScreen()
        is Route.AppRules -> AppRulesScreen(route.packageName)
        Route.Automations -> AutomationsScreen()
        Route.QuickReplies -> QuickRepliesScreen()
        Route.Vibrations -> VibrationScreen()
        is Route.VibrationEditor -> RhythmEditorScreen(route.event)
        Route.FavouriteContacts -> FavouriteContactsScreen()
        Route.SosContacts -> SosContactsScreen()
        Route.ControlHistory -> ControlHistoryScreen()
        is Route.OnlyOnBand -> OnlyOnBandScreen(route.at)
        is Route.SettingsSub -> SettingsSubScreen(route.page)
        Route.Setup -> SetupFlowScreen(asRoot = false)
    }
}

/** The most a tab's name grows with Android's font size, where a fifth of the bar has room for it. */
private val TAB_LABEL_MAX = 16.dp

/** The style of the names of all tabs: the size at which the longest of them, in the bold of the chosen tab, is whole in [room]. */
@Composable
private fun tabLabel(room: Dp): TextStyle {
    val density = LocalDensity.current
    val largest = with(density) { Omb.text.navLabel.copy(fontSize = minOf(Omb.text.navLabel.fontSize.toPx(), TAB_LABEL_MAX.toPx()).toSp()) }
    val longest = labelWidth(tabs.map { stringResource(it.second) }, largest.copy(fontWeight = FontWeight.Bold))
    return if (longest <= room) largest else largest.drawnAt(room / longest, density)
}

/** Equal-width tab targets that can grow for large text and longer labels. */
@Composable
private fun BottomBar(selected: Tab, modifier: Modifier = Modifier, onSelect: (Tab) -> Unit) {
    val look = LocalBarLook.current
    val plain = Omb.colors.surfaceContainer
    CompositionLocalProvider(LocalOmbColors provides (look.colors ?: Omb.colors)) {
        TabBar(selected, modifier.drawBehind { drawRect(look.ground?.invoke() ?: plain) }, onSelect)
    }
}

@Composable
private fun TabBar(selected: Tab, modifier: Modifier, onSelect: (Tab) -> Unit) = BoxWithConstraints(
    modifier
        .fillMaxWidth()
        .windowInsetsPadding(WindowInsets.navigationBars)
        .windowInsetsPadding(WindowInsets.sides)
        .padding(horizontal = 4.dp, vertical = 4.dp),
) {
    val label = tabLabel(maxWidth / tabs.size - 6.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 58.dp).selectableGroup(),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { (tab, @StringRes name, @DrawableRes icon) ->
            val on = tab == selected
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = 54.dp)
                    // The ends of a circle would cut those of the name, which is at the foot.
                    .clip(OmbShapes.small)
                    .selectable(selected = on, role = Role.Tab, onClick = { onSelect(tab) })
                    .padding(horizontal = 2.dp, vertical = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    Modifier.width(48.dp).height(28.dp).clip(CircleShape).background(if (on) Omb.colors.primaryContainer else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(icon), null, Modifier.size(22.dp), tint = if (on) Omb.colors.onPrimaryContainer else Omb.colors.textSecondary)
                }
                Text(
                    stringResource(name),
                    style = label.copy(fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold),
                    color = if (on) Omb.colors.text else Omb.colors.textSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

private const val AFTER_THE_PAGE_MS = 500L

/** Brings to the app's messages what the view models have to say, also those of pages already left. */
@Composable
private fun SnackbarBridge(messages: AppMessages) {
    val features: FeaturesViewModel = viewModel()
    val health: HealthViewModel = viewModel()
    val resources by rememberUpdatedState(LocalResources.current)
    val context = LocalContext.current
    LaunchedEffect(features) { features.toast.collect { messages.show(it) } }
    LaunchedEffect(health) { health.toast.collect { messages.show(it) } }
    LaunchedEffect(health) { health.messages.collect { messages.show(it, resources) } }
    LaunchedEffect(Unit) {
        AppBackup.undone.filterNotNull().collect { why ->
            messages.show(context.failed(why, R.string.restore_undone, R.string.no_room_to_restore), resources)
            AppBackup.undone.value = null
        }
    }
    // Only from now on: of what was waiting before, the card on Today tells.
    LaunchedEffect(Unit) {
        Unsaved.state.drop(1).collectLatest { state ->
            val (noRoom) = state ?: return@collectLatest
            // The page has just said that it is saved, or is about to. This corrects it, so it goes last.
            delay(AFTER_THE_PAGE_MS)
            if (noRoom) messages.show(resources.getString(R.string.unsaved_full_message), resources.getString(R.string.unsaved_free), SnackbarDuration.Long, context::openStorage)
            else messages.show(resources.getString(R.string.unsaved_refused_message))
        }
    }
    for (page in messages.pages) key(page) { LaunchedEffect(page) { page.collect { messages.show(it, resources) } } }
}
