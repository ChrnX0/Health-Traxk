package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.protocol.rules.QuietHours

/**
 * A setting the phone keeps, as text, so the change history can show and undo it. Lists of apps,
 * places and the profile are left out: they are edited on their own screens, and a line saying
 * they changed would not say how.
 */
class PhoneSetting(val key: String, val get: (FeatureState) -> String, val set: (FeatureState, String) -> FeatureState)

object PhoneSettings {
    const val NOTIFICATIONS = "phone_notifications"
    const val SKIP_SCREEN_ON = "phone_skip_screen_on"
    const val DISMISS = "phone_dismiss"
    const val EMOJI_NAMES = "phone_emoji_names"
    const val LIVE_NOTICES = "phone_live_notices"
    const val QUIET = "phone_quiet"
    const val FOLLOW_DND = "phone_follow_dnd"
    const val CALLS = "phone_calls"
    const val APP_CALLS = "phone_app_calls"
    const val ANSWER = "phone_answer"
    const val FIND_PHONE = "phone_find"
    const val PHONE_ALARM = "phone_alarm"
    const val SILENT = "phone_silent"
    const val CALENDAR = "phone_calendar"
    const val FAVOURITES = "phone_favourites"
    const val WEATHER = "phone_weather"
    const val FAHRENHEIT = "phone_fahrenheit"
    const val MUSIC = "phone_music"
    const val NAVIGATION = "phone_navigation"
    const val NAVIGATION_OPEN = "phone_navigation_open"
    const val GOALS = "phone_goals"
    const val SEND_GOALS = "phone_send_goals"
    const val SEND_SLEEP = "phone_send_sleep"
    const val SEND_RECORDS = "phone_send_records"
    const val PHONE_USE = "phone_use_at_bedtime"
    const val SCREENSHOTS = "phone_screenshots"
    const val THEME = "phone_theme"
    const val CONTRAST = "phone_contrast"
    const val MOTION = "phone_motion"
    const val TODAY_CLASSIC = "phone_today_classic"
    const val TODAY_LIST = "phone_today_list"
    const val TODAY_TONE = "phone_today_tone"
    const val COUNT_REPS = "phone_count_reps"

    fun moment(source: MomentSource): String = "phone_moments_${source.name.lowercase()}"

    val all: List<PhoneSetting> = listOf(
        switch(NOTIFICATIONS, { it.notificationsOn }) { s, on -> s.copy(notificationsOn = on) },
        switch(SKIP_SCREEN_ON, { it.skipWhenScreenOn }) { s, on -> s.copy(skipWhenScreenOn = on) },
        switch(DISMISS, { it.dismissOnPhone }) { s, on -> s.copy(dismissOnPhone = on) },
        switch(EMOJI_NAMES, { it.emojiNames }) { s, on -> s.copy(emojiNames = on) },
        switch(LIVE_NOTICES, { it.liveNotices }) { s, on -> s.copy(liveNotices = on) },
        PhoneSetting(QUIET, { s -> s.quietHours.run { "$enabled;$startMinute;$endMinute" } }) { s, text -> quiet(text)?.let { s.copy(quietHours = it) } ?: s },
        switch(FOLLOW_DND, { it.followPhoneDnd }) { s, on -> s.copy(followPhoneDnd = on) },
        switch(CALLS, { it.callsOn }) { s, on -> s.copy(callsOn = on) },
        switch(APP_CALLS, { it.appCallsOn }) { s, on -> s.copy(appCallsOn = on) },
        switch(ANSWER, { it.answerFromBand }) { s, on -> s.copy(answerFromBand = on) },
        switch(FIND_PHONE, { it.findPhoneOn }) { s, on -> s.copy(findPhoneOn = on) },
        switch(PHONE_ALARM, { it.phoneAlarm }) { s, on -> s.copy(phoneAlarm = on) },
        switch(SILENT, { it.silentSyncOn }) { s, on -> s.copy(silentSyncOn = on) },
        switch(CALENDAR, { it.calendarOn }) { s, on -> s.copy(calendarOn = on) },
        switch(FAVOURITES, { it.favouritesOn }) { s, on -> s.copy(favouritesOn = on) },
        switch(WEATHER, { it.weatherOn }) { s, on -> s.copy(weatherOn = on) },
        switch(FAHRENHEIT, { it.fahrenheit }) { s, on -> s.copy(fahrenheit = on) },
        switch(MUSIC, { it.musicOn }) { s, on -> s.copy(musicOn = on) },
        switch(NAVIGATION, { it.navOn }) { s, on -> s.copy(navOn = on) },
        switch(NAVIGATION_OPEN, { it.navAutoOpen }) { s, on -> s.copy(navAutoOpen = on) },
        PhoneSetting(GOALS, { DailyGoal.encode(it.dailyGoals) }) { s, text -> s.withDailyGoals(DailyGoal.decode(text)) },
        switch(SEND_GOALS, { it.sendGoalsToBand }) { s, on -> s.copy(sendGoalsToBand = on) },
        switch(SEND_SLEEP, { it.sendSleepToBand }) { s, on -> s.copy(sendSleepToBand = on) },
        switch(SEND_RECORDS, { it.sendRecordsToBand }) { s, on -> s.copy(sendRecordsToBand = on) },
        switch(PHONE_USE, { it.phoneUseAtBedtime }) { s, on -> s.copy(phoneUseAtBedtime = on) },
        switch(SCREENSHOTS, { it.bandScreenshots }) { s, on -> s.copy(bandScreenshots = on) },
        PhoneSetting(THEME, { it.themeMode.name }) { s, text -> s.copy(themeMode = ThemeMode.entries.firstOrNull { it.name == text } ?: s.themeMode) },
        switch(CONTRAST, { it.highContrast }) { s, on -> s.copy(highContrast = on) },
        switch(MOTION, { it.reduceMotion }) { s, on -> s.copy(reduceMotion = on) },
        switch(TODAY_CLASSIC, { it.todayClassic }) { s, on -> s.copy(todayClassic = on) },
        switch(TODAY_LIST, { it.todayList }) { s, on -> s.copy(todayList = on) },
        switch(TODAY_TONE, { it.todayTone }) { s, on -> s.copy(todayTone = on) },
        switch(COUNT_REPS, { it.countReps }) { s, on -> s.copy(countReps = on) },
    ) + MomentSource.entries.map { source -> switch(moment(source), { source in it.moments }) { s, on -> s.copy(moments = if (on) s.moments + source else s.moments - source) } }

    val byKey: Map<String, PhoneSetting> = all.associateBy { it.key }

    /** Quiet hours from the text kept in the history; null when it can't be read. */
    fun quiet(text: String): QuietHours? {
        val parts = text.split(';').takeIf { it.size == 3 } ?: return null
        return QuietHours(parts[0].toBoolean(), parts[1].toIntOrNull() ?: return null, parts[2].toIntOrNull() ?: return null)
    }

    private fun switch(key: String, get: (FeatureState) -> Boolean, set: (FeatureState, Boolean) -> FeatureState) =
        PhoneSetting(key, { get(it).toString() }) { s, text -> set(s, text.toBoolean()) }
}
