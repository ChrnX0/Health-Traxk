package club.touchtech.openmemeband.health

import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import kotlinx.coroutines.flow.StateFlow

/** What whoever walks for six minutes is told, with their phone in a pocket: a phrase, and the rhythm in which phone and band shake with it. */
internal enum class WalkWord(
    @StringRes val text: Int?,
    /** Milliseconds, on and off in turn. As many shakes as there are minutes left. */
    val beats: List<Int>,
) {
    /** The walk begins in ten seconds: the phone goes into the pocket, or, on a measured course, everybody to its start. */
    SOON(R.string.home_walk_say_soon, listOf(100)),
    SOON_ON_COURSE(R.string.home_walk_say_soon_course, listOf(100)),

    /** One of the last three seconds before it. */
    COUNT(null, listOf(60)),
    GO(R.string.home_walk_say_go, listOf(600)),
    FIVE_LEFT(R.string.home_walk_say_five, shakes(5)),
    FOUR_LEFT(R.string.home_walk_say_four, shakes(4)),
    HALFWAY(R.string.home_walk_say_half, shakes(3)),
    TWO_LEFT(R.string.home_walk_say_two, shakes(2)),
    ONE_LEFT(R.string.home_walk_say_one, shakes(1)),

    /** To whoever stands. */
    GO_ON(R.string.home_walk_say_go_on, listOf(90, 90, 90)),
    STOP(R.string.home_walk_say_stop, listOf(700, 250, 700, 250, 700)),

    /** The same, and to stand still for the pulse of a minute after. */
    STOP_AND_STAND(R.string.home_walk_say_stop_stand, listOf(700, 250, 700, 250, 700)),

    /** With the metres. */
    DONE(R.string.home_walk_say_done, listOf(300)),

    /** The satellites, or the taps on a measured course, told nothing. */
    UNMEASURED(R.string.home_walk_say_unmeasured, listOf(300)),
    UNTAPPED(R.string.home_walk_say_untapped, listOf(300)),
}

private fun shakes(times: Int): List<Int> = List(2 * times - 1) { if (it % 2 == 0) 180 else 160 }

/** Tells whoever walks where they are in the walk without them looking. */
internal interface WalkGuide {
    /** Whether the phone has no voice for the language of the app. It then only beeps and shakes. */
    val voiceless: StateFlow<Boolean>

    /** Somebody may walk soon. A phone takes seconds to find its voice. */
    fun ready()

    fun say(word: WalkWord, metres: Int? = null)

    /** What was said last is said to its end, and then nothing more. */
    fun close()
}
