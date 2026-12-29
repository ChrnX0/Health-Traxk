package club.touchtech.openmemeband.features

import androidx.datastore.preferences.core.edit
import club.touchtech.openmemeband.protocol.activity.Weighing
import club.touchtech.openmemeband.protocol.activity.Weights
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
import org.robolectric.Shadows.shadowOf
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
        notificationsOn = true, allowedApps = setOf("com.chat", "com.mail"), skipWhenScreenOn = true, dismissOnPhone = false, emojiNames = false, liveNotices = true, answerFromBand = false, callsOn = true, appCallsOn = false,
        findPhoneOn = false, phoneAlarm = true, silentSyncOn = true, musicOn = false, weatherOn = true, weatherPlace = WeatherPlace("Poços; de Caldas", -21.78, -46.56), weatherFollow = true,
        weatherCities = listOf(WeatherPlace("Santos; São Paulo", -23.96, -46.33), WeatherPlace("Curitiba\nParaná", -25.43, -49.27)),
        fahrenheit = true, navOn = false, navAutoOpen = false,
        profile = UserProfile(181, 80.5f, LocalDate.of(1985, 3, 9), 1, goalSteps = 9_000, goalCalories = 500, goalStandingHours = 10, goalMovingMinutes = 45, maxHeartRateOverride = 182),
        weights = Weights(Weighing(80.5f, 1_766_000_000), Weighing(81.25f, 1_765_000_000, "com.scale")),
        bandLanguage = "pt_BR", calendarOn = true, favouritesOn = true, quietHours = QuietHours(enabled = true, startMinute = 23 * 60 + 5, endMinute = 6 * 60 + 40),
        followPhoneDnd = true, appRules = mapOf("com.chat" to AppRule(onlyIf = listOf("urgente"), priority = true)), themeMode = ThemeMode.DARK, highContrast = true,
        reduceMotion = true, dailyGoals = listOf(DailyGoal(GoalKind.STEPS, 9_000)), sendGoalsToBand = false, sendSleepToBand = true, sendRecordsToBand = true, phoneUseAtBedtime = false, bandScreenshots = true,
        hiddenTodayCards = setOf("oxygen"), todayCardOrder = listOf("heart", "sleep", "light", "energy", "oxygen", "stress", "activity", "active"), todayClassic = true, todayList = true, todayTone = false,
        countReps = false,
        moments = setOf(MomentSource.CALENDAR, MomentSource.PLACES),
    )

    /** So a scale's weight from before the app was there doesn't take its place, and one from after does. */
    @Test
    fun `the weight of an older version's profile counts since the app was installed`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).firstInstallTime = 1_700_000_000_000
        settings.update { FeatureState(profile = set.profile) }
        assertEquals(Weights(Weighing(80.5f, 1_700_000_000)), settings.current().weights)
    }

    /** Taken for typed at the time the app was installed, it could hide which of the two is the newer one. */
    @Test
    fun `a weight that only the scale gave isn't taken for a typed one`() = runBlocking {
        val measured = Weights(typed = null, measured = Weighing(80.5f, 1_600_000_000, "com.scale"))
        settings.update { FeatureState(profile = set.profile, weights = measured) }
        assertEquals(measured, settings.current().weights)
    }

    @Test
    fun `all that is set is there when it is read again`() = runBlocking {
        val kept = FeatureState::class.java.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }.onEach { it.isAccessible = true }
        assertEquals("left out of this test", emptyList<String>(), kept.filter { it.get(set) == it.get(FeatureState()) }.map { it.name })
        settings.update { set }
        assertEquals(set, settings.current())
    }

    /** So a setting that came with an update is as it is for who installs the app today, and nothing is on that nobody turned on. */
    @Test
    fun `what was never set is as on a new phone`() = runBlocking {
        RuntimeEnvironment.getApplication().featureStore.edit { it.clear() }
        assertEquals(FeatureState(), settings.current())
    }

    @Test
    fun `no city is left once the last of them goes`() = runBlocking {
        settings.update { set }
        settings.update { it.copy(weatherCities = emptyList()) }
        assertEquals(emptyList<WeatherPlace>(), settings.current().weatherCities)
    }
}
