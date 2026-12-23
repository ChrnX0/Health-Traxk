package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.UserProfile
import java.time.LocalDate
import java.time.Period

/**
 * What the body burns just by being alive, by the Mifflin-St Jeor equation (Am J Clin Nutr 1990;51:241-7).
 *
 * The band doesn't tell: what it calls the day's total is zero for the minutes asleep and follows no resting rate in a workout.
 */
public object RestingBurn {
    private const val MALE = 1

    /** kcal in 24 hours, for who [body] was on [day]. */
    public fun perDay(body: UserProfile, day: LocalDate): Double =
        10.0 * body.weightKg + 6.25 * body.heightCm - 5.0 * Period.between(body.birthday, day).years + if (body.sex == MALE) 5 else -161
}
