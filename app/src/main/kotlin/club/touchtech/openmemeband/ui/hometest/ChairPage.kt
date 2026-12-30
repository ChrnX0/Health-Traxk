package club.touchtech.openmemeband.ui.hometest

import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.hometest.ChairStand
import club.touchtech.openmemeband.protocol.hometest.ChairTry
import java.time.ZoneId
import kotlin.math.roundToInt

/** Everything that the page of the five rises from a chair is told by. */
internal data class ChairPage(val tries: List<ChairTry>, val profile: UserProfile?, val zone: ZoneId) {
    /** The newest first. */
    val newest: List<ChairTry> = tries.sortedByDescending { it.at }

    /** The oldest first. */
    val charted: List<ChairTry> get() = newest.take(CHARTED).asReversed()

    /** Against people of the age that the person had then. */
    fun place(tried: ChairTry): ChairStand.Place? =
        profile?.let { ChairStand.place(tried.seconds, it.sex, it.ageOn(zone.dayOf(tried.at))) }

    /** Since the test before. Below zero is quicker. */
    fun change(tried: ChairTry): Change? {
        val before = newest.firstOrNull { it.at < tried.at } ?: return null
        // Of tenths, as they are kept and read.
        val by = ((tried.seconds - before.seconds) * 10).roundToInt() / 10.0
        return Change(by, zone.dayOf(before.at), ChairStand.differ(before.seconds, tried.seconds))
    }
}
