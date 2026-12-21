package club.touchtech.openmemeband.protocol.activity

/**
 * When the optional lock of sensitive data (idea 085) asks for biometrics or the Android screen
 * lock. Times come from a monotonic clock (`SystemClock.elapsedRealtime()` on Android); a clock
 * that seems to run backwards always asks again, the safe choice.
 */
public object SensitiveLockPolicy {
    /** A short trip to another app (a share sheet, a permission screen) does not lock the app again. */
    public const val RELOCK_AFTER_BACKGROUND_MILLIS: Long = 30_000

    /** An export right after an unlock reuses it instead of asking twice in a row. */
    public const val EXPORT_REUSE_MILLIS: Long = 60_000

    /** Whether returning to the app after [backgroundedAtMillis] must show the lock screen. */
    public fun lockOnReturn(
        enabled: Boolean,
        backgroundedAtMillis: Long?,
        lastUnlockMillis: Long?,
        nowMillis: Long,
        graceMillis: Long = RELOCK_AFTER_BACKGROUND_MILLIS,
    ): Boolean {
        if (!enabled || backgroundedAtMillis == null) return false
        // The user unlocked after leaving (the PIN screen of the prompt itself stops the activity).
        if (lastUnlockMillis != null && lastUnlockMillis >= backgroundedAtMillis && lastUnlockMillis <= nowMillis) return false
        val away = nowMillis - backgroundedAtMillis
        return away < 0 || away >= graceMillis
    }

    /** Whether an export of measurements must ask for authentication now. */
    public fun exportNeedsAuth(
        enabled: Boolean,
        lastUnlockMillis: Long?,
        nowMillis: Long,
        reuseMillis: Long = EXPORT_REUSE_MILLIS,
    ): Boolean {
        if (!enabled) return false
        if (lastUnlockMillis == null) return true
        val since = nowMillis - lastUnlockMillis
        return since < 0 || since >= reuseMillis
    }
}
