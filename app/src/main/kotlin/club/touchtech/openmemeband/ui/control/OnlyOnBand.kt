package club.touchtech.openmemeband.ui.control

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R

/** The lines of the band's own Settings menu that hold something of [OnlyOnBand], in the menu's order. */
enum class WristMenu(@StringRes val title: Int) {
    HOME(R.string.wrist_menu_home),
    DISPLAY(R.string.wrist_menu_display),
    VIBRATION(R.string.wrist_menu_vibration),
    QUIET(R.string.wrist_menu_quiet),
    DETECTION(R.string.wrist_menu_detection),
    SHARE_HEART(R.string.wrist_menu_share_heart),
    PREFERENCES(R.string.wrist_menu_preferences),
    BATTERY(R.string.wrist_menu_battery),
    SYSTEM(R.string.wrist_menu_system),
}

/**
 * What a Band 10 (3.2.7) changes only in its own Settings, for no message from the phone sets it: found one by one in the band's program, which keeps
 * each of them where only its own pages write (docs/protocol/spec-band-menu.md). [row] is the name that the band gives it, [what] is what it does by the
 * band's own words, [words] are for the search, and [inside] is the page between the line of the [menu] and the row, where there is one.
 */
internal enum class OnlyOnBand(
    val menu: WristMenu,
    @StringRes val row: Int,
    @StringRes val what: Int,
    @StringRes val words: Int,
    val group: ControlGroup,
    @DrawableRes val icon: Int,
    @StringRes val inside: Int? = null,
) {
    HOLD(
        WristMenu.HOME, R.string.wrist_menu_hold, R.string.only_band_hold, R.string.control_words_only_hold, ControlGroup.SCREEN, R.drawable.ic_edit,
        inside = R.string.wrist_menu_home_band,
    ),
    HUB(
        WristMenu.HOME, R.string.wrist_menu_hub, R.string.only_band_hub, R.string.control_words_only_hub, ControlGroup.CONNECTION, R.drawable.ic_link,
        inside = R.string.wrist_menu_home_control,
    ),
    BRIGHTNESS(WristMenu.DISPLAY, R.string.wrist_menu_brightness, R.string.only_band_brightness, R.string.control_words_only_brightness, ControlGroup.SCREEN, R.drawable.ic_light_mode),
    AUTO_LOCK(WristMenu.DISPLAY, R.string.wrist_menu_auto_lock, R.string.only_band_auto_lock, R.string.control_words_only_auto_lock, ControlGroup.SCREEN, R.drawable.ic_timer),
    RAISE(WristMenu.DISPLAY, R.string.wrist_menu_raise, R.string.only_band_raise, R.string.control_words_raise, ControlGroup.SCREEN, R.drawable.ic_brightness_auto),
    KEEP_ON(WristMenu.DISPLAY, R.string.wrist_menu_keep_on, R.string.only_band_keep_on, R.string.control_words_only_keep_on, ControlGroup.SCREEN, R.drawable.ic_schedule),
    ALWAYS_ON(WristMenu.DISPLAY, R.string.wrist_menu_always_on, R.string.only_band_always_on, R.string.control_words_aod, ControlGroup.SCREEN, R.drawable.ic_visibility),
    COVER(WristMenu.DISPLAY, R.string.wrist_menu_cover, R.string.only_band_cover, R.string.control_words_only_cover, ControlGroup.SCREEN, R.drawable.ic_visibility_off),
    STRENGTH(WristMenu.VIBRATION, R.string.wrist_menu_strength, R.string.only_band_strength, R.string.control_words_only_strength, ControlGroup.ALERTS, R.drawable.ic_vibration),
    SYSTEM_VIBRATION(
        WristMenu.VIBRATION, R.string.wrist_menu_system_vibration, R.string.only_band_system_vibration, R.string.control_words_only_system_vibration, ControlGroup.ALERTS,
        R.drawable.ic_waves,
    ),
    DND(WristMenu.QUIET, R.string.wrist_menu_dnd, R.string.only_band_dnd, R.string.control_words_only_dnd, ControlGroup.ALERTS, R.drawable.ic_dark_mode),
    SLEEP_MODE(WristMenu.QUIET, R.string.wrist_menu_sleep_mode, R.string.only_band_sleep_mode, R.string.control_words_sleep_mode, ControlGroup.ALERTS, R.drawable.ic_bedtime),
    DETECTION(
        WristMenu.DETECTION, R.string.wrist_menu_detection, R.string.only_band_detection, R.string.control_words_only_detection, ControlGroup.MEASURES,
        R.drawable.ic_directions_run,
    ),
    END_REMINDER(
        WristMenu.DETECTION, R.string.wrist_menu_end_reminder, R.string.only_band_end_reminder, R.string.control_words_only_end_reminder, ControlGroup.MEASURES,
        R.drawable.ic_flag,
    ),
    SHARE_HEART(
        WristMenu.SHARE_HEART, R.string.wrist_menu_share_heart, R.string.only_band_share_heart, R.string.control_words_only_share_heart, ControlGroup.MEASURES,
        R.drawable.ic_favorite,
    ),
    WAKE_METHOD(
        WristMenu.PREFERENCES, R.string.wrist_menu_wake_method, R.string.only_band_wake_method, R.string.control_words_only_wake_method, ControlGroup.SCREEN,
        R.drawable.ic_bolt,
    ),
    LOCK_SCREEN(
        WristMenu.PREFERENCES, R.string.wrist_menu_lock_screen, R.string.only_band_lock_screen, R.string.control_words_only_lock_screen, ControlGroup.SCREEN,
        R.drawable.ic_lock,
    ),
    SAVER(WristMenu.BATTERY, R.string.wrist_menu_saver, R.string.only_band_saver, R.string.control_words_only_saver, ControlGroup.CONNECTION, R.drawable.ic_battery_charging),
    OPTIMIZATION(
        WristMenu.BATTERY, R.string.wrist_menu_optimization, R.string.only_band_optimization, R.string.control_words_only_optimization, ControlGroup.CONNECTION,
        R.drawable.ic_tune,
    ),
    REBOOT(WristMenu.SYSTEM, R.string.wrist_menu_reboot, R.string.only_band_reboot, R.string.control_words_only_reboot, ControlGroup.CONNECTION, R.drawable.ic_refresh),
    POWER_OFF(WristMenu.SYSTEM, R.string.wrist_menu_power_off, R.string.only_band_power_off, R.string.control_words_only_power_off, ControlGroup.CONNECTION, R.drawable.ic_close),
    NEW_PHONE(
        WristMenu.SYSTEM, R.string.wrist_menu_new_phone, R.string.only_band_new_phone, R.string.control_words_only_new_phone, ControlGroup.CONNECTION,
        R.drawable.ic_phone_android,
    ),
}

/** The way to [thing] on the wrist: "Settings → Display → Brightness". A row named as its line of the menu is said once. */
@Composable
internal fun wristPath(thing: OnlyOnBand): String =
    listOfNotNull(R.string.wrist_menu_settings, thing.menu.title, thing.inside, thing.row).map { stringResource(it) }.distinct().joinToString("\u00A0→ ")
