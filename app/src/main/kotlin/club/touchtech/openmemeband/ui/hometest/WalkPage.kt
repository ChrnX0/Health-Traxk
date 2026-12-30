package club.touchtech.openmemeband.ui.hometest

import club.touchtech.openmemeband.protocol.activity.FeltEffort
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.hometest.SixMinuteWalk
import club.touchtech.openmemeband.protocol.hometest.SixMinuteWalk.Expected
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import club.touchtech.openmemeband.protocol.hometest.WalkSession
import java.time.ZoneId
import kotlin.math.roundToInt

/** Everything that the page of the walk of six minutes is told by. */
internal data class WalkPage(
    val walks: List<WalkDone>,
    val profile: UserProfile?,
    /** The kilograms that a scale or the user told for the day of a walk, by when it was begun. Without them it is the weight of the [profile]. */
    val weighed: Map<Long, Double>,
    val zone: ZoneId,
) {
    /** Among nine in ten healthy people alike in sex, age and body, or outside them. */
    enum class Stands { BELOW, WITHIN, ABOVE }

    /** A [walk], held against what the person's own numbers of that day let expect. */
    data class Result(
        val walk: WalkDone,
        /** So many [walks] are of the same session. Of those the longest [counts]. */
        val walks: Int,
        val counts: Boolean,
        /** Null for whoever is unlike the people who were measured, or has no profile. */
        val expected: Expected?,
        /** Since the last session measured alike. Null for a walk that doesn't count. */
        val change: Change?,
    ) {
        /** Of 100 metres that are expected. */
        val percent: Int? = expected?.let { (100.0 * walk.metres / it.metres.roundToInt()).roundToInt() }

        val stands: Stands? = expected?.let {
            when {
                walk.metres < it.least.roundToInt() -> Stands.BELOW
                walk.metres > it.most.roundToInt() -> Stands.ABOVE
                else -> Stands.WITHIN
            }
        }
    }

    /** The newest first, like the [sessions]. */
    val all: List<WalkDone> = walks.sortedByDescending { it.at }
    val sessions: List<WalkSession> = WalkSession.of(walks)

    private val alike: List<WalkSession> = sessions.filter { it.best.course?.lengthM == sessions.first().best.course?.lengthM }

    /** Those measured as the latest was, for another course makes another walk of it. The oldest first. */
    val charted: List<WalkSession> get() = alike.take(CHARTED).asReversed()

    /** Whether others were measured otherwise. */
    val otherwise: Boolean get() = alike.size < sessions.size

    fun result(walk: WalkDone): Result {
        val session = sessions.first { walk in it.walks }
        val counts = walk == session.best
        val before = if (counts) WalkSession.before(session, sessions)?.best else null
        return Result(
            walk = walk,
            walks = session.walks.size,
            counts = counts,
            expected = profile?.let { SixMinuteWalk.expected(it.sex, it.ageOn(zone.dayOf(walk.at)), it.heightCm.toDouble(), weighed[walk.at] ?: it.weightKg.toDouble()) },
            change = before?.let {
                val (then, now) = it.metres.toDouble() to walk.metres.toDouble()
                Change(now - then, zone.dayOf(it.at), SixMinuteWalk.differ(then, now))
            },
        )
    }

    /** From when on a second walk would do: whoever walked for the first time gets further in it, and the better one counts. Null when there is no need for one. */
    fun again(now: Long): Long? {
        val only = walks.singleOrNull() ?: return null
        return (only.at + (SixMinuteWalk.DURATION_MS / 1000 + REST_S)).takeIf { now - only.at in 0..WalkSession.APART_S }
    }

    /** The newest walk, while nobody said how hard it was and it can still be remembered. */
    fun unrated(now: Long): WalkDone? = all.firstOrNull()?.takeIf { it.canBeAsked(now) }

    private companion object {
        /** Between two walks, by the standard. */
        const val REST_S = 30 * 60L
    }
}

/** Whether how hard it was can still be asked: nobody said it, and it isn't long ago. */
internal fun WalkDone.canBeAsked(now: Long): Boolean = effort == null && FeltEffort.canAsk(at + SixMinuteWalk.DURATION_MS / 1000, now)

/** Whole, as they are read. */
internal val WalkDone.metres: Int get() = walked.metres.roundToInt()

/** Steps a minute. */
internal val WalkDone.cadence: Int? get() = body.steps?.let { (it * 60_000.0 / SixMinuteWalk.DURATION_MS).roundToInt() }

/** How long each of the steps was, in metres. */
internal val WalkDone.stepM: Double? get() = body.steps?.takeIf { it > 0 }?.let { walked.metres / it }

/** On average, with the rests. */
internal val WalkDone.kmh: Double get() = walked.metres / SixMinuteWalk.DURATION_MS * 3_600
