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

    /** The longest walk of a session, held against what the person's own numbers of that day let expect. */
    data class Result(
        val best: WalkDone,
        /** Null for whoever is unlike the people who were measured, or has no profile. */
        val expected: Expected?,
        /** Since the last session measured alike. */
        val change: Change?,
    ) {
        /** Of 100 metres that are expected. */
        val percent: Int? = expected?.let { (100.0 * best.metres / it.metres.roundToInt()).roundToInt() }

        val stands: Stands? = expected?.let {
            when {
                best.metres < it.least.roundToInt() -> Stands.BELOW
                best.metres > it.most.roundToInt() -> Stands.ABOVE
                else -> Stands.WITHIN
            }
        }
    }

    /** The newest first. */
    val sessions: List<WalkSession> = WalkSession.of(walks)

    /** Those measured as the latest was, for another course makes another walk of it. The oldest first. */
    val charted: List<WalkSession> get() = sessions.filter { it.best.course?.lengthM == sessions.first().best.course?.lengthM }.take(CHARTED).asReversed()

    fun result(session: WalkSession): Result {
        val best = session.best
        val before = WalkSession.before(session, sessions)?.best
        return Result(
            best = best,
            expected = profile?.let { SixMinuteWalk.expected(it.sex, it.ageOn(zone.dayOf(best.at)), it.heightCm.toDouble(), weighed[best.at] ?: it.weightKg.toDouble()) },
            change = before?.let { Change((best.metres - it.metres).toDouble(), zone.dayOf(it.at), SixMinuteWalk.differ(it.walked.metres, best.walked.metres)) },
        )
    }

    /** From when on a second walk would do: whoever walked for the first time gets further in it, and the better one counts. Null when there is no need for one. */
    fun again(now: Long): Long? {
        val only = walks.singleOrNull() ?: return null
        return (only.at + (SixMinuteWalk.DURATION_MS / 1000 + REST_S)).takeIf { now - only.at in 0..WalkSession.APART_S }
    }

    /** The newest walk, while nobody said how hard it was and it can still be remembered. */
    fun unrated(now: Long): WalkDone? = walks.maxByOrNull { it.at }?.takeIf { it.effort == null && FeltEffort.canAsk(it.at + SixMinuteWalk.DURATION_MS / 1000, now) }

    private companion object {
        /** Between two walks, by the standard. */
        const val REST_S = 30 * 60L
    }
}

/** Whole, as they are read. */
internal val WalkDone.metres: Int get() = walked.metres.roundToInt()

/** Steps a minute. */
internal val WalkDone.cadence: Int? get() = body.steps?.let { (it * 60_000.0 / SixMinuteWalk.DURATION_MS).roundToInt() }

internal val WalkDone.stepCm: Int? get() = body.steps?.takeIf { it > 0 }?.let { (100 * walked.metres / it).roundToInt() }
