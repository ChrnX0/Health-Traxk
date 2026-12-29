package club.touchtech.openmemeband.ui.hometest

import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.hometest.OneLegSession
import club.touchtech.openmemeband.protocol.hometest.OneLegStand
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Average
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Place
import club.touchtech.openmemeband.protocol.hometest.OneLegTry
import java.time.ZoneId
import kotlin.math.roundToInt

/** Everything that the page of the balance on one leg is told by. */
internal data class BalancePage(val tries: List<OneLegTry>, val profile: UserProfile?, val zone: ZoneId) {
    /** The best try of a session, held against people of the age that the person had then. */
    data class Held(
        val tried: OneLegTry,
        /** Only with open eyes, and at the ages that were compared. */
        val place: Place?,
        /** Where there is no [place]. */
        val average: Average?,
        /** How many in 100 of them can't hold for ten seconds, with open eyes. */
        val unable: Int?,
        /** Since the last session with a try of this kind. */
        val change: Change?,
    )

    /** The newest first. */
    val sessions: List<OneLegSession> = OneLegSession.of(tries)

    /** The oldest first. */
    val charted: List<OneLegSession> get() = sessions.take(CHARTED).asReversed()

    /** The one stood on last. Before the first try it is the one that most people choose. */
    val leg: Leg get() = tries.maxByOrNull { it.at }?.leg ?: Leg.RIGHT

    fun held(session: OneLegSession, eyes: Eyes): Held? {
        val best = session.best(eyes) ?: return null
        val age = profile?.ageOn(zone.dayOf(best.at))
        val open = eyes == Eyes.OPEN
        val place = if (open && age != null) OneLegStand.place(best.seconds, profile.sex, age) else null
        return Held(
            tried = best,
            place = place,
            average = if (place == null && age != null) OneLegStand.average(eyes, age) else null,
            unable = if (open && age != null) OneLegStand.unableToHoldTen(age) else null,
            change = change(best, session),
        )
    }

    private fun change(best: OneLegTry, session: OneLegSession): Change? {
        val before = sessions.filter { it.at < session.at }.firstNotNullOfOrNull { it.best(best.eyes) } ?: return null
        // Of tenths, as they are kept and read.
        val by = ((best.seconds - before.seconds) * 10).roundToInt() / 10.0
        return Change(by, zone.dayOf(before.at), OneLegStand.differ(before.seconds, best.seconds))
    }
}
