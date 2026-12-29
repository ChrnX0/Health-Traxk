package club.touchtech.openmemeband.ui.hometest

import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.hometest.OneLegSession
import club.touchtech.openmemeband.protocol.hometest.OneLegStand
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Average
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Place
import club.touchtech.openmemeband.protocol.hometest.OneLegTry
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** Everything that the page of the balance on one leg is told by. */
internal data class BalancePage(
    val tries: List<OneLegTry>,
    val profile: UserProfile?,
    val zone: ZoneId,
    /** Whether somebody else taps the time of the tries, as it was chosen last. */
    val tapped: Boolean? = null,
) {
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

    /** How much the body swayed in the best try of a session, in m/s², and in the one of the day [since], which is the last before it that tells. */
    data class Swayed(val now: Double, val before: Double?, val since: LocalDate?)

    /** What there is to do. */
    sealed interface Next {
        data object Begin : Next

        /** A session was begun and isn't complete. */
        data object GoOn : Next

        /** It is complete, and a try before the Unix second [until], a full minute, would still be one of it. */
        data class Rest(val until: Long) : Next
    }

    /** The [number]th of [OneLegSession.TRIES] with these eyes. */
    data class Turn(val number: Int, val eyes: Eyes)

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

    fun swayed(session: OneLegSession, eyes: Eyes): Swayed? {
        val now = session.best(eyes)?.sway ?: return null
        val before = sessions.filter { it.at < session.at }.firstNotNullOfOrNull { earlier -> earlier.best(eyes)?.takeIf { it.sway != null } }
        return Swayed(now, before?.sway, before?.let { zone.dayOf(it.at) })
    }

    fun next(now: Long): Next {
        val last = tries.maxOfOrNull { it.at } ?: return Next.Begin
        return when {
            now - last > OneLegSession.APART_S -> Next.Begin
            OneLegSession.next(tries, now) != null -> Next.GoOn
            else -> Next.Rest((last + OneLegSession.APART_S) / 60 * 60 + 60)
        }
    }

    /** The try that comes next, or null when the test is complete. */
    fun turn(now: Long): Turn? {
        val eyes = OneLegSession.next(tries, now) ?: return null
        val going = if (next(now) == Next.GoOn) sessions.first().tries else emptyList()
        return Turn(going.count { it.eyes == eyes } + 1, eyes)
    }

    /** Which one it is of those with the same eyes in its session. */
    fun number(tried: OneLegTry): Int = sessions.first { tried in it.tries }.tries.filter { it.eyes == tried.eyes }.indexOf(tried) + 1

    /** With one that was just made, whether the file has it already or not. */
    fun with(made: OneLegTry): BalancePage = copy(tries = tries.filter { it.at != made.at } + made)

    private fun change(best: OneLegTry, session: OneLegSession): Change? {
        val before = sessions.filter { it.at < session.at }.firstNotNullOfOrNull { it.best(best.eyes) } ?: return null
        // Of tenths, as they are kept and read.
        val by = ((best.seconds - before.seconds) * 10).roundToInt() / 10.0
        return Change(by, zone.dayOf(before.at), OneLegStand.differ(before.seconds, best.seconds))
    }
}
