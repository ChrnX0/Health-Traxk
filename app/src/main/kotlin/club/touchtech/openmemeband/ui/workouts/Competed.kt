package club.touchtech.openmemeband.ui.workouts

import club.touchtech.openmemeband.health.CompetedLiftStore.Answer
import club.touchtech.openmemeband.protocol.activity.CompetedLifts
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Lift
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Place
import club.touchtech.openmemeband.protocol.activity.ExerciseMuscles
import club.touchtech.openmemeband.protocol.activity.StrengthRecords
import club.touchtech.openmemeband.protocol.activity.StrengthRecords.Kind
import club.touchtech.openmemeband.protocol.activity.Weighing
import club.touchtech.openmemeband.protocol.activity.Weights
import club.touchtech.openmemeband.protocol.features.UserProfile
import java.time.Instant
import java.time.Period
import java.time.ZoneId
import kotlin.math.roundToInt

/** Where the person's load in an exercise stands among the people who compete in it, or what is missing to tell. */
internal data class Competed(
    /** Which of the three lifts the exercise is: the one that the person said, or else the one that its name tells. */
    val lift: Lift?,
    /** Whether the person said so, or that it is none of them. */
    val said: Boolean,
    /** Whether there is a reason to ask which one it is. */
    val asked: Boolean,
    /** Null where the exercise is none of the three. */
    val result: Result?,
) {
    sealed interface Result

    data class Stands(
        val place: Place,
        val man: Boolean,
        val ages: IntRange,
        /** What these people lift, from the heaviest down, and the person among them. */
        val rungs: List<Rung>,
        /** The estimated maximum, in whole kilograms as every page tells it. */
        val kg: Int,
        /** The session that it is from. */
        val record: Long,
        /** The body weight that was taken for that day. */
        val weight: Weighing,
    ) : Result

    /** With [weights], in kilograms: those that there are enough people of. */
    data class Lacks(val what: Missing, val weights: IntRange? = null) : Result

    /** What there is no comparison without, in the order it is asked for. */
    enum class Missing { ESTIMATE, PROFILE, AGE, WEIGHT }

    /** The load that [share] in 100 people don't reach, or the person's own where it is null. */
    data class Rung(val share: Int?, val kg: Int)

    companion object {
        /**
         * [measured] reads the body weights that scales told, where there is a comparison to make. The person's age and weight are those of the day of the
         * record in [zone].
         */
        fun of(e: StrengthRecords.Exercise, answer: Answer?, profile: UserProfile?, weights: Weights, measured: () -> List<Weighing>, zone: ZoneId): Competed {
            val loaded = e.records.any { it.kind == Kind.LOAD }
            val lift = if (!loaded) null else if (answer != null) answer.lift else CompetedLifts.named(e.name)
            return Competed(
                lift = lift,
                said = answer != null,
                // A name that the app knows for another exercise is that one.
                asked = loaded && (answer != null || CompetedLifts.mayBe(e.name) || ExerciseMuscles.of(e.name) == null),
                result = lift?.let { result(it, e, profile, weights, measured, zone) },
            )
        }

        private fun result(lift: Lift, e: StrengthRecords.Exercise, profile: UserProfile?, weights: Weights, measured: () -> List<Weighing>, zone: ZoneId): Result {
            val best = e.records.firstOrNull { it.kind == Kind.ONE_REP_MAX }?.standing
            val set = e.holder(Kind.ONE_REP_MAX)
            val lifted = e.records.first { it.kind == Kind.LOAD }.standing.value
            // Of a set with more repetitions than the estimate takes, only the load is known: heavier than the estimate, it proves that one too low.
            if (best == null || set == null || lifted > best.value) return Lacks(Missing.ESTIMATE)
            if (profile == null) return Lacks(Missing.PROFILE)
            val day = Instant.ofEpochSecond(best.start).atZone(zone).toLocalDate()
            val age = Period.between(profile.birthday, day).years
            val man = profile.sex != WOMAN
            val sex = if (man) 1 else WOMAN
            val offered = CompetedLifts.weights(sex, age) ?: return Lacks(Missing.AGE)
            val weight = weights.by(day.plusDays(1).atStartOfDay(zone).toEpochSecond(), measured()) ?: Weighing(profile.weightKg, best.start)
            val people = CompetedLifts.people(lift, sex, age, weight.kg.toDouble()) ?: return Lacks(Missing.WEIGHT, offered)
            // The number that is read, so that the person never stands on one side of a load in the list and on the other in the figure.
            val kg = (best.value / 100.0).roundToInt()
            val own = Rung(null, kg)
            return Stands(
                place = people.place(kg.toDouble(), set.reps, lifted / 100.0),
                man = man,
                ages = people.ages,
                rungs = (SHARES.map { Rung(it, people.mark(it).roundToInt()) } + own).sortedWith(compareByDescending<Rung> { it.kg }.thenBy { it.share != null }),
                kg = kg,
                record = best.start,
                weight = weight,
            )
        }

        private val SHARES = listOf(90, 75, 50, 25, 10)

        /** As the profile tells the sexes apart. */
        private const val WOMAN = 2
    }
}
