package club.touchtech.openmemeband.protocol.tv

/** The keys of a TV's remote control, by the number Android gives each one. */
public enum class TvKey(internal val code: Int) {
    HOME(3), BACK(4),
    UP(19), DOWN(20), LEFT(21), RIGHT(22), OK(23),
    VOLUME_UP(24), VOLUME_DOWN(25), MUTE(164),
    POWER(26), PLAY_PAUSE(85),
}

/** A quick press, or the two ends of a long one. */
public enum class TvPress(internal val direction: Int) { HOLD(1), LET_GO(2), TAP(3) }
