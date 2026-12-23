package club.touchtech.openmemeband.protocol.features

/**
 * What a setting's bytes mean, for telling whether the band kept what the phone sent. The band
 * may order or leave out fields its own way, so the bytes themselves are never compared.
 */
public object SettingValues {
    /** Every value the app knows how to read in [raw]. Throws when the bytes can't be read. */
    public fun read(kind: SettingKind, raw: ByteArray): List<Any?> = when (kind) {
        SettingKind.HEART_RATE -> listOf(
            HeartRateSettings.read(raw),
            WorkoutHeartRateAlert.read(raw),
            SleepTrackingSettings.read(raw),
            IrregularRhythmSettings.read(raw),
        )
        SettingKind.SPO2 -> listOf(SpO2Settings.read(raw), SpO2Frequency.read(raw))
        SettingKind.STRESS -> listOf(StressSettings.read(raw))
        SettingKind.STANDING -> listOf(StandingSettings.read(raw), StandingPause.read(raw))
        SettingKind.RAISE_TO_WAKE -> listOf(RaiseToWakeSettings.read(raw))
        SettingKind.SLEEP_MODE -> listOf(SleepModeSettings.read(raw))
        SettingKind.GOAL_ALERT -> listOf(GoalAlertSettings.read(raw))
        SettingKind.OFF_WRIST_LOCK -> listOf(OffWristLock.read(raw))
        SettingKind.ALWAYS_ON_DISPLAY -> listOf(AodSettings.read(raw))
        SettingKind.APP_MENU -> BandMenu.read(raw).items
        SettingKind.WORKOUT_LIST -> WorkoutList.read(raw).items
        SettingKind.WIDGETS -> WidgetList.read(raw).widgets.map { it.id }
        SettingKind.NIGHT_MODE -> listOf(NightModeSettings.read(raw))
        SettingKind.VITALITY -> listOf(VitalitySettings.read(raw))
        SettingKind.GOALS_SHOWN -> listOf(GoalsShown.read(raw))
        SettingKind.SCREEN_ON_NOTIFICATIONS -> listOf(ScreenOnSettings.read(raw))
    }

    public fun readable(kind: SettingKind, raw: ByteArray): Boolean = runCatching { read(kind, raw) }.isSuccess

    /** Whether [a] and [b] say the same thing. Bytes that can't be read never match. */
    public fun same(kind: SettingKind, a: ByteArray, b: ByteArray): Boolean =
        runCatching { read(kind, a) == read(kind, b) }.getOrDefault(false)
}
