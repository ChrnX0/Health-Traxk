package club.touchtech.openmemeband.features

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

/** A new profile; the daily goals follow when they are shared with the band. */
fun FeatureState.withProfile(new: UserProfile): FeatureState =
    copy(profile = new, dailyGoals = if (sendGoalsToBand) dailyGoals.withBandGoals(new) else dailyGoals)

/** Goals that should be the same and aren't: kind, the app's target, the band's. Left from versions that kept them apart. */
fun FeatureState.goalConflicts(): List<Triple<GoalKind, Int, Int>> {
    val p = profile?.takeIf { sendGoalsToBand } ?: return emptyList()
    return dailyGoals.zip(dailyGoals.withBandGoals(p)).filter { (app, band) -> app != band }.map { (app, band) -> Triple(app.kind, app.target, band.target) }
}
