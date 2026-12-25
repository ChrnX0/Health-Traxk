package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.protocol.activity.Weighing
import club.touchtech.openmemeband.protocol.features.UserProfile

/*
 * The app's daily goals and the ones inside the band's profile (8/0) are one set while
 * "send goals to the band" is on. These keep the two from drifting apart, whichever side is edited.
 */

/** The profile's own goal for [kind], or null for the kinds the band doesn't have. */
fun UserProfile.goal(kind: GoalKind): Int? = when (kind) {
    GoalKind.STEPS -> goalSteps
    GoalKind.CALORIES -> goalCalories
    GoalKind.STANDING -> goalStandingHours
    GoalKind.SLEEP, GoalKind.WORKOUT, GoalKind.DISTANCE -> null
}

/** This profile with the band-side goals taken from [goals]. */
fun UserProfile.withGoals(goals: List<DailyGoal>): UserProfile {
    fun target(kind: GoalKind) = goals.firstOrNull { it.kind == kind }?.target
    return copy(
        goalSteps = target(GoalKind.STEPS) ?: goalSteps,
        goalCalories = target(GoalKind.CALORIES) ?: goalCalories,
        goalStandingHours = target(GoalKind.STANDING) ?: goalStandingHours,
    )
}

/** These goals with the targets the band also has taken from [profile], kept inside the app's limits. */
fun List<DailyGoal>.withBandGoals(profile: UserProfile): List<DailyGoal> =
    map { g -> profile.goal(g.kind)?.let { g.copy(target = it.coerceIn(g.kind.min, g.kind.max)) } ?: g }

/** New daily goals; the profile follows when the goals also go to the band. */
fun FeatureState.withDailyGoals(goals: List<DailyGoal>): FeatureState =
    if (goals.isEmpty()) this else copy(dailyGoals = goals, profile = if (sendGoalsToBand) profile?.withGoals(goals) else profile)

/**
 * A new profile; the daily goals it changed follow when they are shared with the band. A goal left as it was
 * stays where the app has it: when the two already differed, the person still picks which one stays.
 */
fun FeatureState.withProfile(new: UserProfile, now: Long = System.currentTimeMillis() / 1000): FeatureState {
    val saved = copy(profile = new, weights = weights.typing(new.weightKg, now))
    if (!sendGoalsToBand) return saved
    val old = profile
    val synced = dailyGoals.withBandGoals(new)
    return saved.copy(dailyGoals = dailyGoals.mapIndexed { i, g -> if (old != null && old.goal(g.kind) == new.goal(g.kind)) g else synced[i] })
}

/** The [last] weight that a scale measured, or null when none is left. The profile's follows, unless one was typed since. */
fun FeatureState.withMeasuredWeight(last: Weighing?): FeatureState {
    val new = weights.copy(measured = last)
    return copy(weights = new, profile = profile?.let { it.copy(weightKg = new.now?.kg ?: it.weightKg) })
}

/** The goals in the profile win over the app's. */
fun FeatureState.withProfileGoals(): FeatureState = profile?.let { copy(dailyGoals = dailyGoals.withBandGoals(it)) } ?: this

/** Goals that should be the same and aren't: kind, the app's target, the saved profile's. Left from versions that kept them apart. */
fun FeatureState.goalConflicts(): List<Triple<GoalKind, Int, Int>> {
    val p = profile?.takeIf { sendGoalsToBand } ?: return emptyList()
    return dailyGoals.zip(dailyGoals.withBandGoals(p)).filter { (app, band) -> app != band }.map { (app, band) -> Triple(app.kind, app.target, band.target) }
}
