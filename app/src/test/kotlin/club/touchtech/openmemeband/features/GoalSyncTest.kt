package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.protocol.activity.Weighing
import club.touchtech.openmemeband.protocol.activity.Weights
import club.touchtech.openmemeband.protocol.features.UserProfile
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GoalSyncTest {
    private val profile = UserProfile(heightCm = 170, weightKg = 70f, birthday = LocalDate.of(1990, 1, 1), sex = 2, goalCalories = 350)
    private val state = FeatureState(profile = profile)

    @Test
    fun `an old split between the app and the band is reported`() {
        assertEquals(listOf(Triple(GoalKind.CALORIES, 600, 350)), state.goalConflicts())
        assertTrue(state.copy(sendGoalsToBand = false).goalConflicts().isEmpty())
        assertTrue(state.copy(profile = null).goalConflicts().isEmpty())
    }

    @Test
    fun `either side brings the other along`() {
        val fromBand = state.withProfile(profile.copy(goalCalories = 450))
        assertEquals(450, fromBand.dailyGoals.first { it.kind == GoalKind.CALORIES }.target)
        val fromApp = state.withDailyGoals(state.dailyGoals)
        assertEquals(600, fromApp.profile?.goalCalories)
        assertTrue(fromBand.goalConflicts().isEmpty() && fromApp.goalConflicts().isEmpty())
    }

    @Test
    fun `editing something else doesn't settle a goal the two disagree on`() {
        val taller = state.withProfile(profile.copy(heightCm = 171))
        assertEquals(listOf(Triple(GoalKind.CALORIES, 600, 350)), taller.goalConflicts())
        assertEquals(350, taller.withProfileGoals().dailyGoals.first { it.kind == GoalKind.CALORIES }.target)
        assertTrue(taller.withProfileGoals().goalConflicts().isEmpty())
    }

    @Test
    fun `goals kept apart on purpose stay apart`() {
        val apart = state.copy(sendGoalsToBand = false)
        assertEquals(600, apart.withProfile(profile).dailyGoals.first { it.kind == GoalKind.CALORIES }.target)
        assertEquals(350, apart.withDailyGoals(listOf(DailyGoal(GoalKind.CALORIES, 700))).profile?.goalCalories)
    }

    @Test
    fun `a band goal outside the app's range is not a conflict`() {
        val s = state.copy(dailyGoals = listOf(DailyGoal(GoalKind.STANDING, 16)), profile = profile.copy(goalStandingHours = 24))
        assertTrue(s.goalConflicts().isEmpty())
    }

    /** The goals above disagree: a weighing is no reason to pick one. */
    @Test
    fun `a weight measured by another app changes the profile's and nothing else`() {
        val weighed = Weighing(71.3f, 1_000, "com.scale")
        val measured = state.withMeasuredWeight(weighed)
        assertEquals(state.copy(profile = profile.copy(weightKg = 71.3f), weights = Weights(measured = weighed)), measured)
        assertNull(FeatureState().withMeasuredWeight(weighed).profile, "a profile nobody filled in")
        assertEquals(71.3f, measured.withMeasuredWeight(null).profile?.weightKg, "with none left and none typed")
        val typed = measured.withProfile(profile.copy(weightKg = 70.5f), now = 2_000)
        assertEquals(70.5f, typed.withMeasuredWeight(Weighing(72f, 1_500, "com.scale")).profile?.weightKg, "an older one that comes late")
        assertEquals(72f, typed.withMeasuredWeight(Weighing(72f, 2_500, "com.scale")).profile?.weightKg)
    }

    @Test
    fun `every phone setting goes to text and back`() {
        val changed = FeatureState(
            quietHours = FeatureState().quietHours.copy(enabled = true, startMinute = 5),
            themeMode = ThemeMode.DARK,
            dailyGoals = listOf(DailyGoal(GoalKind.STEPS, 9_000)),
        )
        PhoneSettings.all.forEach { p ->
            val text = p.get(changed)
            assertEquals(text, p.get(p.set(FeatureState(), text)), p.key)
        }
        PhoneSettings.all.filter { p -> p.get(FeatureState()) in setOf("true", "false") }.forEach { p ->
            val flipped = (!p.get(FeatureState()).toBoolean()).toString()
            assertEquals(flipped, p.get(p.set(FeatureState(), flipped)), p.key)
        }
        assertEquals(PhoneSettings.all.size, PhoneSettings.byKey.size)
    }
}
