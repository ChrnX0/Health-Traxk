package club.touchtech.openmemeband.ui.nav

import java.io.Serializable
import java.io.ObjectOutputStream
import java.io.ObjectInputStream
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import androidx.lifecycle.SavedStateHandle
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.discovery.LifeThing
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.overview.HealthArea as Area
import club.touchtech.openmemeband.ui.control.WristMenu
import club.touchtech.openmemeband.ui.today.Period
import java.time.LocalDate

/** The five bottom-bar destinations. */
enum class Tab { TODAY, TRENDS, HEALTH, WORKOUTS, BAND }

/** What a metric detail screen shows. */
enum class Metric { STEPS, HEART_RATE, STRESS, SPO2, CALORIES, ENERGY }

/** The band-side health settings and other Settings sub-pages. */
enum class SettingsPage {
    CONNECTION,
    DATA_BACKUPS,
    DRIVE_BACKUP,
    SYNC_INTEGRATIONS,
    UPDATES,
    DEVELOPER,
    HEART_RATE,
    SLEEP_TRACKING,
    BLOOD_OXYGEN,
    STRESS,
    PROFILE,
    HEALTH_CONNECT,
    SYNCED_DATA,
    IMPORT_MI_FITNESS,
    INSPECTOR,
    PERMISSION_HISTORY,
    RETENTION,
    DIAGNOSTICS,
    GUIDANCE,
    SENSOR_PROFILES,
    BAND_CONDITION,
    BAND_USE,
    FIRMWARE_MAP,
    IMPORT_TRACKS,
    COMPARE_SOURCES,
    OTHER_APPS,
    MOVE_PHONE,
    SHARED_ACCESS,
    LIGHT_MOVEMENT,
    DIARY_REMINDER,
    WRIST_RECORDS,
    CAMERA_BUTTON,
}

/** Screens pushed over the tabs (no bottom bar). */
sealed interface Route : Serializable {
    // Health
    /** One part of the user's health, with all that is known of it. */
    data class HealthArea(val area: Area) : Route

    /** Opens on the night that ended on [day], or on the newest one. */
    data class Sleep(val day: LocalDate? = null, val period: Period = Period.DAY) : Route

    /** The nights the band recorded for the study of apnea, and the switch that has it do so. */
    data object NightRecordings : Route

    /** One of them, by its key in `RecordingStore`. */
    data class NightRecording(val key: String) : Route

    /** The snores, the coughs and the noises that the phone hears at night, and the button that has it listen. */
    data object NightSounds : Route

    /** One night that the phone listened to, by when it began (Unix seconds). */
    data class SoundNight(val start: Long) : Route

    /** The account of the CPAP's maker, and the nights that came from it. */
    data object Cpap : Route

    /** One of them, by the evening it began. */
    data class CpapNight(val evening: LocalDate) : Route

    /** One of the person's own devices, the scale or the blood pressure monitor, and what it measured. */
    data class Omron(val model: OmronModel) : Route

    /** With no [day] it follows the day Today shows; with one it keeps its own, leaving Today where it was. */
    data class MetricDetail(val metric: Metric, val day: LocalDate? = null, val period: Period = Period.DAY) : Route

    /** The week's active minutes: the week holding [day], or this one. */
    data class ActiveMinutes(val day: LocalDate? = null) : Route

    /** The light and the movement of [day], or of today, with the two weeks up to it. */
    data class LightMovement(val day: LocalDate? = null) : Route
    data class Workout(val start: Long) : Route

    /** One kind of record from other apps, by its key in `ExternalKinds`. */
    data class OtherAppMetric(val kind: String, /** Of the pressure: opens on the choice of a week of measurements, where none is under way. */ val week: Boolean = false) : Route
    data object SportZones : Route
    data object TrainingCalendar : Route
    data object StrengthLog : Route

    /**
     * The strength session that goes by [start], or else the one going on by now, which the wrist may have begun. [alone] never turns into another: it is one of
     * the list, or a new one that was asked for while another goes on.
     */
    data class StrengthSession(val start: Long, val alone: Boolean = false) : Route
    data object StrengthExercises : Route

    /** One of them, by its [name] in the log. */
    data class StrengthExercise(val name: String) : Route

    /** How many sets each muscle had in a week. */
    data object MuscleSets : Route
    data object Records : Route

    /** The VO₂ max of the workouts, how it stands for the person's age, and the estimate at rest. */
    data object Vo2Max : Route

    /** The tests of the body that need nothing but the phone and the band, and how the last ones went. */
    data object HomeTests : Route

    /** Standing on one leg: how it went so far. */
    data object BalanceTest : Route
    data object BalanceTry : Route

    /** Five rises from a chair: how it went so far, and the test itself. */
    data object ChairTest : Route
    data object ChairTry : Route

    /** Lying and then standing: how it went so far, and the test itself. */
    data object StandTest : Route
    data object StandRun : Route

    /** The walk of six minutes: how it went so far, and the one that is about to begin or under way. */
    data object WalkTest : Route
    data object WalkRun : Route

    /** The training of each week: of the one [sport], by its name in `Sports`, or of all. */
    data class TrainingWeeks(val sport: String? = null) : Route

    /** The same of each month. It opens on the one that holds [day], or on this one. */
    data class TrainingMonths(val sport: String? = null, val day: LocalDate? = null) : Route
    data object Symptoms : Route
    data object Discoveries : Route

    /** Coffee, drink, meal and medicine, as they are had. */
    data object Intake : Route

    /** The blood and urine tests that the person copied from their reports. */
    data object Labs : Route

    /** The results of the collection of one [day], in days since 1970. */
    data class LabDay(val day: Long) : Route

    /** One test in one unit over time, by `LabResult.series`. */
    data class LabSeries(val series: String) : Route

    /** What the pulse goes along with: people, events, apps, places, music. */
    data object HeartMovers : Route

    data object Ask : Route

    /** A conversation with Claude, which looks things up in the history through the app. */
    data object AskChat : Route

    /** What is worth saying today. */
    data object DayNotes : Route

    /** What the notes do on their own: telling at the right hour, asking an AI, the daily summary. */
    data object NoteSettings : Route

    /** The pages that look at the whole history, each with what it answers. */
    data object Analyses : Route

    /** What goes along with what between the parts of the health. */
    data object HealthLinks : Route

    /** Every number week by week. */
    data object HealthWeeks : Route

    /** The score of heart health, and what the person answers for it. */
    data object HealthHeart : Route
    data object HealthHeartAnswers : Route

    data object HeartMoversAll : Route

    /** One of them. */
    data class HeartMover(val kind: LifeThing.Kind, val key: String) : Route
    data object RibbonField : Route
    data object Explorer : Route
    data object Breathing : Route
    data class Tips(val suggested: String = "") : Route
    data object GoalPauses : Route
    data object WristQuestions : Route
    data object LifeModes : Route

    /** Marks days that went by, those of an alert or of a night in the diary, as [mode] when it is known. */
    data class MarkDays(val from: LocalDate, val to: LocalDate, val mode: LifeMode? = null) : Route

    // Band
    data object Alarms : Route
    data object DaysOff : Route
    data object PhoneAlarm : Route
    data object Tasks : Route
    data object WorldClocks : Route
    data object FacesApps : Route
    data object PhotoFace : Route
    data object Navigation : Route
    data object QrCodes : Route
    data object TraxkBand : Route
    data object TvRemote : Route
    data object DisplayLock : Route
    data object BandLayout : Route
    data object BandWidgets : Route
    data object WeatherMusic : Route
    data object Cycle : Route

    // Alerts
    data object Alerts : Route
    data object AppPicker : Route
    data object AppRulesList : Route
    data class AppRules(val packageName: String) : Route
    data object Automations : Route
    data object QuickReplies : Route
    data object Vibrations : Route

    /** Makes a rhythm, for the kind of alert [event] when there is one. */
    data class VibrationEditor(val event: Int? = null) : Route
    data object FavouriteContacts : Route
    data object SosContacts : Route

    // Settings and setup
    data class SettingsSub(val page: SettingsPage) : Route
    data object Setup : Route
    data object ControlHistory : Route

    /** What only the band changes, and where it is in its own Settings: from the line [at] of that menu on, or from the first. */
    data class OnlyOnBand(val at: WristMenu? = null) : Route
}

/**
 * The app's navigation state: the selected tab and a stack of pushed screens. Kept in an
 * activity-scoped ViewModel, so it survives rotation, and written to [saved] so that the app comes
 * back to the same screen after Android ended it in the background.
 */
class Navigator(saved: SavedStateHandle? = null) : ViewModel() {
    var tab by mutableStateOf(Tab.TODAY)
        private set
    val stack = mutableStateListOf<Route>()

    /** Setup is the root (no tabs) until a band and key are saved. */
    var setupRoot by mutableStateOf(false)
        private set
    private var started = false

    /** Whether the saved state was already past Setup (finished or skipped). */
    private var pastSetup = false

    init {
        saved?.get<Bundle>(K_STATE)?.getByteArray(K_STATE)?.let(::restore)
        saved?.setSavedStateProvider(K_STATE) { Bundle().apply { putByteArray(K_STATE, snapshot()) } }
    }

    /**
     * Picks the first screen, once in this navigator's life. Rotation keeps the navigator, so Setup
     * stays skipped or finished; in a new process an unfinished Setup shows again, but not one the
     * restored state had already left.
     */
    fun start(onSetup: Boolean) {
        if (started) return
        started = true
        setupRoot = onSetup && !pastSetup
    }

    /** The tab, the screens over it and whether Setup is behind, to be read by [restore]. */
    fun snapshot(): ByteArray = ByteArrayOutputStream().also { bytes ->
        ObjectOutputStream(bytes).use {
            it.writeObject(tab)
            it.writeBoolean(started && !setupRoot)
            it.writeObject(ArrayList(stack))
        }
    }.toByteArray()

    /** Takes back a [snapshot]. One from another version of the app may not fit; then it opens on Today. */
    fun restore(bytes: ByteArray) {
        runCatching {
            ObjectInputStream(ByteArrayInputStream(bytes)).use {
                Triple(it.readObject() as Tab, it.readBoolean(), (it.readObject() as List<*>).map { route -> route as Route })
            }
        }.onSuccess { (savedTab, past, routes) ->
            tab = savedTab
            pastSetup = past
            stack.clear()
            stack.addAll(routes)
        }
    }

    val top: Route? get() = stack.lastOrNull()

    fun select(tab: Tab) {
        stack.clear()
        this.tab = tab
    }

    fun push(route: Route) {
        if (stack.lastOrNull() != route) stack.add(route)
    }

    /** Opens what was asked for from outside the app. The same page about another day gives way to it, or each morning would leave a night under the next. */
    fun open(route: Route) {
        val top = stack.lastOrNull()
        val same = (route is Route.Sleep && top is Route.Sleep) || (route is Route.MetricDetail && top is Route.MetricDetail && top.metric == route.metric)
        if (same) stack[stack.lastIndex] = route else push(route)
    }

    /** The page [done], while it is on top, is left for [route], and Back doesn't bring it up again. */
    fun giveWay(done: Route, route: Route) {
        if (top != done) return
        back()
        push(route)
    }

    /** Returns false when there was nothing to pop (the system should handle Back). */
    fun back(): Boolean {
        if (stack.isEmpty()) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    /** Opens [route], a page that leads to this one too. When it [isIt] just below, that one comes back: going to and fro would pile them up. */
    fun turnTo(route: Route, isIt: (Route) -> Boolean = { it == route }) {
        when {
            // Touched again while the page slides away.
            stack.lastOrNull()?.let(isIt) == true -> Unit
            stack.getOrNull(stack.lastIndex - 1)?.let(isIt) == true -> back()
            else -> push(route)
        }
    }

    /** Whether Back should bring up Today first, instead of leaving the app from another tab. */
    val backGoesToToday: Boolean get() = !setupRoot && stack.isEmpty() && tab != Tab.TODAY

    /** Leaves Setup for the tabs, e.g. once the key is saved. */
    fun finishSetup() {
        setupRoot = false
        stack.removeAll { it == Route.Setup }
        tab = Tab.TODAY
    }

    private companion object {
        const val K_STATE = "navigator"
    }
}

val LocalNav = staticCompositionLocalOf<Navigator> { error("No Navigator") }

/** The app's navigator, for pushing screens from anywhere in the UI. */
val nav: Navigator
    @Composable get() = LocalNav.current
