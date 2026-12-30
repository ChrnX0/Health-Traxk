package club.touchtech.openmemeband.features

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import club.touchtech.openmemeband.data.keptSettings
import club.touchtech.openmemeband.installed
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.activity.TodayCardOrder
import club.touchtech.openmemeband.protocol.activity.Weighing
import club.touchtech.openmemeband.protocol.activity.Weights
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.rules.GlobalRules
import club.touchtech.openmemeband.protocol.rules.NotificationRules
import club.touchtech.openmemeband.protocol.rules.QuietHours
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray

/** Where the weather comes from. */
data class WeatherPlace(val name: String, val latitude: Double, val longitude: Double)

/** Where the app gets to know what goes on around the person: see [MomentNotes]. */
enum class MomentSource {
    CALENDAR,
    CALLS,
    MESSAGES,
    MUSIC,
    APPS,
    PLACES,
    ;

    companion object {
        /** Where the phone is, day and night, is for the person to turn on. */
        val FIRST: Set<MomentSource> = entries.toSet() - PLACES
    }
}

data class FeatureState(
    val notificationsOn: Boolean = false,
    /** Packages whose notifications go to the band. Empty means none. */
    val allowedApps: Set<String> = emptySet(),
    val skipWhenScreenOn: Boolean = false,
    /** Clearing a notification on the band also clears it on the phone. */
    val dismissOnPhone: Boolean = true,
    /** An emoji that the band can't draw goes by its name. */
    val emojiNames: Boolean = true,
    /** The ones that change in place, as an order on its way, have a card on the band that is renewed without vibrating. */
    val liveNotices: Boolean = false,
    /** An "Answer call" entry in the band's call quick replies; picking it answers the call. */
    val answerFromBand: Boolean = true,
    val callsOn: Boolean = false,
    /** With [callsOn], the calls of WhatsApp and other apps go to the band too. */
    val appCallsOn: Boolean = true,
    val findPhoneOn: Boolean = true,
    /** An alarm of the phone's rings on the band too. */
    val phoneAlarm: Boolean = false,
    val silentSyncOn: Boolean = false,
    val musicOn: Boolean = true,
    val weatherOn: Boolean = false,
    /** Null until a place is chosen. In follow mode, the last place the phone was found in. */
    val weatherPlace: WeatherPlace? = null,
    /** The weather place follows the phone's rough location instead of staying put. */
    val weatherFollow: Boolean = false,
    /** The other cities whose weather is on the wrist, after [weatherPlace] and in the user's order. */
    val weatherCities: List<WeatherPlace> = emptyList(),
    val fahrenheit: Boolean = false,
    /** Google Maps directions go to the Navigate band app. */
    val navOn: Boolean = true,
    /** Navigate opens on the band by itself when directions start. */
    val navAutoOpen: Boolean = true,
    /** Null until the user saves a profile; we never send defaults over what another app set. */
    val profile: UserProfile? = null,
    /** Where the weight in [profile] comes from: it is always the one that counts here. */
    val weights: Weights = Weights(),
    /** The language code last sent to the band, so it's re-sent only when the phone's changes. */
    val bandLanguage: String? = null,
    /** Upcoming calendar events go to the band. */
    val calendarOn: Boolean = false,
    /** The phone's starred contacts become the band's favourites. */
    val favouritesOn: Boolean = false,
    /** No notifications reach the band in this window (priority apps excepted). */
    val quietHours: QuietHours = QuietHours(),
    /** Hold notifications while the phone is in Do Not Disturb. */
    val followPhoneDnd: Boolean = false,
    /** Per-app rules by package; an app without one has the defaults. */
    val appRules: Map<String, AppRule> = emptyMap(),
    /** App theme: follow the system, or always light / dark. */
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Stronger colours and no screen movement, each on its own (idea 078). */
    val highContrast: Boolean = false,
    val reduceMotion: Boolean = false,
    /** Up to three daily goals shown on Today (the goal card and the dots under each day). */
    val dailyGoals: List<DailyGoal> = DailyGoal.DEFAULTS,
    /** Steps, calories, standing and moving goals also go to the band (inside the saved profile). */
    val sendGoalsToBand: Boolean = true,
    /** Last night's sleep, as the app worked it out, goes to the band after a sync. */
    val sendSleepToBand: Boolean = false,
    /** The records of the workouts in the app go to the band, which announces a new one in the middle of a workout. */
    val sendRecordsToBand: Boolean = false,
    /** While its wearer may be falling asleep, the band is told whether the phone is in use. */
    val phoneUseAtBedtime: Boolean = true,
    /** Screenshots taken on the band are fetched and saved in the gallery. */
    val bandScreenshots: Boolean = false,
    val hiddenTodayCards: Set<String> = emptySet(),
    val todayCardOrder: List<String> = TodayCardOrder.defaults,
    /** Today as the cards it had before the ribbon. */
    val todayClassic: Boolean = false,
    /** The day as a plain list instead of the ribbon. */
    val todayList: Boolean = false,
    /** The colour behind Today's conclusion follows the hour. */
    val todayTone: Boolean = true,
    /** The Traxk app on the band counts the repetitions of a set out of the movement of the arm. */
    val countReps: Boolean = true,
    /** What the pulse is held against. */
    val moments: Set<MomentSource> = MomentSource.FIRST,
) {
    fun ruleFor(packageName: String): AppRule = appRules[packageName] ?: AppRule()

    val globalRules: GlobalRules get() = GlobalRules(quietHours, followPhoneDnd, skipWhenScreenOn)
}

internal val Context.featureStore: DataStore<Preferences> by keptSettings("features")

class FeatureSettings(private val context: Context) {

    /** Since when the weight in a profile counts, if it was saved by a version that kept neither its time nor where it came from. */
    private val installed by lazy { context.installed.firstInstallTime / 1000 }

    val state: Flow<FeatureState> = context.featureStore.data.map(::read)

    suspend fun current(): FeatureState = state.first()

    suspend fun update(change: (FeatureState) -> FeatureState) {
        context.featureStore.edit { p ->
            val old = read(p)
            val new = change(old)
            p[NOTIFICATIONS] = new.notificationsOn
            p[ALLOWED] = new.allowedApps
            p[SKIP_SCREEN_ON] = new.skipWhenScreenOn
            p[DISMISS_ON_PHONE] = new.dismissOnPhone
            p[EMOJI_NAMES] = new.emojiNames
            p[LIVE_NOTICES] = new.liveNotices
            p[ANSWER_FROM_BAND] = new.answerFromBand
            p[CALLS] = new.callsOn
            p[APP_CALLS] = new.appCallsOn
            p[FIND_PHONE] = new.findPhoneOn
            p[PHONE_ALARM] = new.phoneAlarm
            p[SILENT] = new.silentSyncOn
            p[MUSIC] = new.musicOn
            p[WEATHER] = new.weatherOn
            if (new.weatherPlace != null) p[PLACE] = encodePlace(new.weatherPlace) else p.remove(PLACE)
            p[WEATHER_FOLLOW] = new.weatherFollow
            p[WEATHER_CITIES] = JSONArray(new.weatherCities.map(::encodePlace)).toString()
            p[FAHRENHEIT] = new.fahrenheit
            p[NAV_ON] = new.navOn
            p[NAV_AUTO_OPEN] = new.navAutoOpen
            if (new.profile != null) p[PROFILE] = encodeProfile(new.profile) else p.remove(PROFILE)
            new.weights.typed.let { if (it != null) p[WEIGHT_TYPED] = encodeWeighing(it) else p.remove(WEIGHT_TYPED) }
            new.weights.measured.let { if (it != null) p[WEIGHT_MEASURED] = encodeWeighing(it) else p.remove(WEIGHT_MEASURED) }
            if (new.bandLanguage != null) p[BAND_LANGUAGE] = new.bandLanguage else p.remove(BAND_LANGUAGE)
            p[CALENDAR] = new.calendarOn
            p[FAVOURITES] = new.favouritesOn
            p[QUIET_ON] = new.quietHours.enabled
            p[QUIET_START] = new.quietHours.startMinute
            p[QUIET_END] = new.quietHours.endMinute
            p[FOLLOW_DND] = new.followPhoneDnd
            p[APP_RULES] = NotificationRules.encode(new.appRules)
            p[THEME_MODE] = new.themeMode.name
            p[HIGH_CONTRAST] = new.highContrast
            p[REDUCE_MOTION] = new.reduceMotion
            p[DAILY_GOALS] = DailyGoal.encode(new.dailyGoals)
            p[SEND_GOALS] = new.sendGoalsToBand
            p[SEND_SLEEP] = new.sendSleepToBand
            p[SEND_RECORDS] = new.sendRecordsToBand
            p[PHONE_USE] = new.phoneUseAtBedtime
            p[BAND_SCREENSHOTS] = new.bandScreenshots
            p[HIDDEN_TODAY_CARDS] = new.hiddenTodayCards
            p[TODAY_CARD_ORDER] = TodayCardOrder.normalize(new.todayCardOrder).joinToString(",")
            p[TODAY_CLASSIC] = new.todayClassic
            p[TODAY_LIST] = new.todayList
            p[TODAY_TONE] = new.todayTone
            p[COUNT_REPS] = new.countReps
            // As what is other than at first, so that one that comes with a later version isn't off already.
            p[MOMENTS_TURNED] = MomentSource.entries.filter { (it in new.moments) != (it in MomentSource.FIRST) }.mapTo(HashSet()) { it.name }
        }
    }

    private fun read(p: Preferences) = FeatureState(
        notificationsOn = p[NOTIFICATIONS] == true,
        allowedApps = p[ALLOWED].orEmpty(),
        skipWhenScreenOn = p[SKIP_SCREEN_ON] == true,
        dismissOnPhone = p[DISMISS_ON_PHONE] != false,
        emojiNames = p[EMOJI_NAMES] != false,
        liveNotices = p[LIVE_NOTICES] == true,
        answerFromBand = p[ANSWER_FROM_BAND] != false,
        callsOn = p[CALLS] == true,
        appCallsOn = p[APP_CALLS] != false,
        findPhoneOn = p[FIND_PHONE] != false,
        phoneAlarm = p[PHONE_ALARM] == true,
        silentSyncOn = p[SILENT] == true,
        musicOn = p[MUSIC] != false,
        weatherOn = p[WEATHER] == true,
        weatherPlace = p[PLACE]?.let(::decodePlace),
        weatherFollow = p[WEATHER_FOLLOW] == true,
        weatherCities = p[WEATHER_CITIES]?.let(::decodePlaces).orEmpty(),
        fahrenheit = p[FAHRENHEIT] == true,
        navOn = p[NAV_ON] != false,
        navAutoOpen = p[NAV_AUTO_OPEN] != false,
        profile = p[PROFILE]?.let(::decodeProfile),
        weights = Weights(p[WEIGHT_TYPED]?.let(::decodeWeighing), p[WEIGHT_MEASURED]?.let(::decodeWeighing)).takeIf { it.now != null }
            ?: Weights(p[PROFILE]?.let(::decodeProfile)?.let { Weighing(it.weightKg, installed) }),
        bandLanguage = p[BAND_LANGUAGE],
        calendarOn = p[CALENDAR] == true,
        favouritesOn = p[FAVOURITES] == true,
        quietHours = QuietHours(p[QUIET_ON] == true, p[QUIET_START] ?: 22 * 60, p[QUIET_END] ?: 7 * 60),
        followPhoneDnd = p[FOLLOW_DND] == true,
        appRules = NotificationRules.decode(p[APP_RULES]),
        themeMode = p[THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
        highContrast = p[HIGH_CONTRAST] == true,
        reduceMotion = p[REDUCE_MOTION] == true,
        dailyGoals = p[DAILY_GOALS]?.let(DailyGoal::decode) ?: DailyGoal.DEFAULTS,
        sendGoalsToBand = p[SEND_GOALS] != false,
        sendSleepToBand = p[SEND_SLEEP] == true,
        sendRecordsToBand = p[SEND_RECORDS] == true,
        phoneUseAtBedtime = p[PHONE_USE] != false,
        bandScreenshots = p[BAND_SCREENSHOTS] == true,
        hiddenTodayCards = p[HIDDEN_TODAY_CARDS].orEmpty(),
        todayCardOrder = TodayCardOrder.normalize(p[TODAY_CARD_ORDER]?.split(',').orEmpty()),
        todayClassic = p[TODAY_CLASSIC] == true,
        todayList = p[TODAY_LIST] == true,
        todayTone = p[TODAY_TONE] != false,
        countReps = p[COUNT_REPS] != false,
        moments = MomentSource.entries.filterTo(LinkedHashSet()) { (it in MomentSource.FIRST) != (it.name in p[MOMENTS_TURNED].orEmpty()) },
    )

    private fun encodeProfile(u: UserProfile) = listOf(
        u.heightCm, u.weightKg, u.birthday.toEpochDay(), u.sex, u.goalSteps, u.goalCalories, u.goalStandingHours, u.goalMovingMinutes,
        u.maxHeartRateOverride ?: 0,
    ).joinToString(";")

    private fun decodeProfile(raw: String): UserProfile? = runCatching {
        val f = raw.split(';')
        UserProfile(
            heightCm = f[0].toInt(),
            weightKg = f[1].toFloat(),
            birthday = LocalDate.ofEpochDay(f[2].toLong()),
            sex = f[3].toInt(),
            goalSteps = f[4].toInt(),
            goalCalories = f[5].toInt(),
            goalStandingHours = f[6].toInt(),
            goalMovingMinutes = f[7].toInt(),
            maxHeartRateOverride = f[8].toInt().takeIf { it > 0 },
        )
    }.getOrNull()

    private fun encodeWeighing(w: Weighing) = "${w.at};${w.kg};${w.app.orEmpty()}"

    private fun decodeWeighing(raw: String): Weighing? {
        val (at, kg, app) = raw.split(';', limit = 3).takeIf { it.size == 3 } ?: return null
        return Weighing(kg.toFloatOrNull() ?: return null, at.toLongOrNull() ?: return null, app.ifEmpty { null })
    }

    private fun encodePlace(place: WeatherPlace) = "${place.latitude};${place.longitude};${place.name}"

    private fun decodePlace(raw: String): WeatherPlace? {
        val parts = raw.split(';', limit = 3)
        if (parts.size != 3) return null
        return WeatherPlace(parts[2], parts[0].toDoubleOrNull() ?: return null, parts[1].toDoubleOrNull() ?: return null)
    }

    private fun decodePlaces(raw: String): List<WeatherPlace> = runCatching {
        JSONArray(raw).run { (0 until length()).mapNotNull { decodePlace(getString(it)) } }
    }.getOrDefault(emptyList())

    private companion object {
        val NOTIFICATIONS = booleanPreferencesKey("notifications")
        val CALENDAR = booleanPreferencesKey("calendar")
        val FAVOURITES = booleanPreferencesKey("favourite_contacts")
        val ALLOWED = stringSetPreferencesKey("allowed_apps")
        val SKIP_SCREEN_ON = booleanPreferencesKey("skip_screen_on")
        val DISMISS_ON_PHONE = booleanPreferencesKey("dismiss_on_phone")
        val EMOJI_NAMES = booleanPreferencesKey("emoji_names")
        val LIVE_NOTICES = booleanPreferencesKey("live_notices")
        val ANSWER_FROM_BAND = booleanPreferencesKey("answer_from_band")
        val CALLS = booleanPreferencesKey("calls")
        val APP_CALLS = booleanPreferencesKey("app_calls")
        val FIND_PHONE = booleanPreferencesKey("find_phone")
        val PHONE_ALARM = booleanPreferencesKey("phone_alarm")
        val SILENT = booleanPreferencesKey("silent_sync")
        val MUSIC = booleanPreferencesKey("music")
        val WEATHER = booleanPreferencesKey("weather")
        val PLACE = stringPreferencesKey("weather_place")
        val WEATHER_FOLLOW = booleanPreferencesKey("weather_follow")
        val WEATHER_CITIES = stringPreferencesKey("weather_cities")
        val FAHRENHEIT = booleanPreferencesKey("fahrenheit")
        val NAV_ON = booleanPreferencesKey("nav_on")
        val NAV_AUTO_OPEN = booleanPreferencesKey("nav_auto_open")
        val PROFILE = stringPreferencesKey("profile")
        val WEIGHT_TYPED = stringPreferencesKey("weight_typed")
        val WEIGHT_MEASURED = stringPreferencesKey("weight_measured")
        val BAND_LANGUAGE = stringPreferencesKey("band_language")
        val QUIET_ON = booleanPreferencesKey("quiet_on")
        val QUIET_START = intPreferencesKey("quiet_start")
        val QUIET_END = intPreferencesKey("quiet_end")
        val FOLLOW_DND = booleanPreferencesKey("follow_dnd")
        val APP_RULES = stringPreferencesKey("app_rules")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val HIGH_CONTRAST = booleanPreferencesKey("high_contrast")
        val REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
        val DAILY_GOALS = stringPreferencesKey("daily_goals")
        val SEND_GOALS = booleanPreferencesKey("send_goals_to_band")
        val SEND_SLEEP = booleanPreferencesKey("send_sleep_to_band")
        val SEND_RECORDS = booleanPreferencesKey("send_records_to_band")
        val PHONE_USE = booleanPreferencesKey("phone_use_at_bedtime")
        val BAND_SCREENSHOTS = booleanPreferencesKey("band_screenshots")
        val HIDDEN_TODAY_CARDS = stringSetPreferencesKey("hidden_today_cards")
        val TODAY_CARD_ORDER = stringPreferencesKey("today_card_order")
        val TODAY_CLASSIC = booleanPreferencesKey("today_classic")
        val TODAY_LIST = booleanPreferencesKey("today_list")
        val TODAY_TONE = booleanPreferencesKey("today_tone")
        val COUNT_REPS = booleanPreferencesKey("count_reps")
        val MOMENTS_TURNED = stringSetPreferencesKey("moments_turned")
    }
}
