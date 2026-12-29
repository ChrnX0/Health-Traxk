package club.touchtech.openmemeband.health

import kotlinx.coroutines.flow.StateFlow

/** What whoever walks for six minutes is told, with their phone in a pocket. */
internal enum class WalkWord {
    /** The walk begins in ten seconds: the phone goes into the pocket, or, on a measured course, everybody to its start. */
    SOON,
    SOON_ON_COURSE,

    /** One of the last three seconds before it. */
    COUNT,
    GO,
    FIVE_LEFT,
    FOUR_LEFT,
    HALFWAY,
    TWO_LEFT,
    ONE_LEFT,

    /** To whoever stands. */
    GO_ON,
    STOP,

    /** The same, and to stand still for the pulse of a minute after. */
    STOP_AND_STAND,

    /** With the metres. */
    DONE,

    /** The satellites, or the taps on a measured course, told nothing. */
    UNMEASURED,
    UNTAPPED,
}

/** Tells whoever walks where they are in the walk without them looking: a voice, the phone's motor and the one on the wrist. */
internal interface WalkGuide {
    /** Whether the phone has no voice for the language of the app. It then only beeps and shakes. */
    val voiceless: StateFlow<Boolean>

    /** Somebody may walk soon. A phone takes seconds to find its voice. */
    fun ready()

    fun say(word: WalkWord, metres: Int? = null)

    /** What was said last is said to its end, and then nothing more. */
    fun close()
}
