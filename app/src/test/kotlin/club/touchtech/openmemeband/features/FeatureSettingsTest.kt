package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.rules.QuietHours
import java.lang.reflect.Modifier
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the user sets in the app, kept in its file. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class FeatureSettingsTest {
    private val settings = FeatureSettings(RuntimeEnvironment.getApplication())

    @After
    fun startOver() = runBlocking { settings.update { FeatureState() } }

    /** Each one other than a new phone has it: one with a name of its own in the file, or none, would come back as it was. */
    private val set = FeatureState(
        notificationsOn = true, allowedApps = setOf("com.chat", "com.mail"), skipWhenScreenOn = true, dismissOnPhone = false, answerFromBand = false, callsOn = true,
        findPhoneOn = false, phoneAlarm = true, silentSyncOn = true, musicOn = false, weatherOn = true, weatherPlace = WeatherPlace("Poços; de Caldas", -21.78, -46.56), weatherFollow = true,
        fahrenheit = true, navOn = false, navAutoOpen = false,
        profile = UserProfile(181, 80.5f, LocalDate.of(1985, 3, 9), 1, goalSteps = 9_000, goalCalories = 500, goalStandingHours = 10, goalMovingMinutes = 45, maxHeartRateOverride = 182),
        bandLanguage = "pt_BR", calendarOn = true, favouritesOn = true, quietHours = QuietHours(enabled = true, startMinute = 23 * 60 + 5, endMinute = 6 * 60 + 40),
        followPhoneDnd = true, appRules = mapOf("com.chat" to AppRule(onlyIf = listOf("urgente"), priority = true)), themeMode = ThemeMode.DARK, highContrast = true,
        reduceMotion = true, dailyGoals = listOf(DailyGoal(GoalKind.STEPS, 9_000)), sendGoalsToBand = false, sendSleepToBand = true, bandScreenshots = true,
        hiddenTodayCards = setOf("oxygen"), todayCardOrder = listOf("heart", "sleep", "energy", "oxygen", "stress", "activity", "active"), todayClassic = true, todayList = true, todayTone = false,
    )

    @Test
    fun `all that is set is there when it is read again`() = runBlocking {
        val kept = FeatureState::class.java.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }.onEach { it.isAccessible = true }
        assertEquals("left out of this test", emptyList<String>(), kept.filter { it.get(set) == it.get(FeatureState()) }.map { it.name })
        settings.update { set }
        assertEquals(set, settings.current())
    }
}
