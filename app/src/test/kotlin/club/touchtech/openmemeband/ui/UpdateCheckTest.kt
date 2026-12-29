package club.touchtech.openmemeband.ui

import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.update.PretendReleases
import club.touchtech.openmemeband.updater
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The app asks by itself, once a day, whether there is a newer version. JUnit 4, for Robolectric. */
class UpdateCheckTest : RealUse() {
    @get:Rule
    val github = PretendReleases()

    private fun planned() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(CHECK).get().filterNot { it.state.isFinished }

    /** The app starts anew, in this version, and has planned what it plans. */
    private fun starts(version: Long? = OURS) {
        closedByAndroid { version?.let(github::install) }
        assertTrue("it is still at it", await { Thread.getAllStackTraces().keys.none { it.name == "retention" } })
    }

    private fun assertTomorrow(work: WorkInfo) {
        val hours = (work.nextScheduleTimeMillis - System.currentTimeMillis()) / Duration.ofHours(1).toMillis().toDouble()
        assertTrue("in $hours hours", hours in 23.0..24.1)
        assertEquals(0, work.runAttemptCount)
    }

    @Test
    fun `it looks once a day, over any internet, and tells of what it found as the app is opened next`() {
        open()
        starts()
        assertEquals(NetworkType.CONNECTED, planned().single().constraints.requiredNetworkType)
        github.publish(NEWEST, "A noite chega antes")
        AtWork(CHECK).ends()
        assertEquals("nothing is downloaded before a tap", listOf("update.json"), github.asked)
        assertEquals(NEWEST, app.updater.offer.value?.info?.versionCode)
        assertTomorrow(planned().single())
        assertEquals("nobody is called for it", emptyList<String>(), shade())
        open()
        assertSees("Nova versão do app")
        assertSees("A noite chega antes")
        // The one that is planned stays, however many times the app starts until then.
        val id = planned().single().id
        starts()
        assertEquals(id, planned().single().id)
        assertTomorrow(planned().single())
    }

    @Test
    fun `without an answer it tries twice more, and then the next day`() {
        open()
        starts()
        github.away = true
        AtWork(CHECK).ends()
        assertEquals(1, planned().single().runAttemptCount)
        AtWork(CHECK, later = Duration.ofMinutes(1)).ends()
        assertEquals(2, planned().single().runAttemptCount)
        AtWork(CHECK, later = Duration.ofMinutes(3)).ends()
        assertTomorrow(planned().single())
        open()
        go(Route.SettingsSub(SettingsPage.UPDATES))
        assertSees("O GitHub não respondeu")
    }

    @Test
    fun `who doesn't want it turns it off, and it stays off`() {
        open()
        starts()
        open()
        go(Route.SettingsSub(SettingsPage.UPDATES))
        tap("Procurar uma vez por dia")
        assertTrue("${planned()}", await { planned().isEmpty() })
        starts()
        assertEquals(emptyList<WorkInfo>(), planned())
        open()
        go(Route.SettingsSub(SettingsPage.UPDATES))
        tap("Procurar uma vez por dia")
        assertTrue("it isn't planned again", await { planned().size == 1 })
    }

    @Test
    fun `a version that was never published asks nobody`() {
        open()
        starts(version = null)
        assertEquals(emptyList<WorkInfo>(), planned())
        assertEquals(emptyList<String>(), github.asked)
    }

    private companion object {
        const val CHECK = "update_check"
        const val OURS = 100_283L
        const val NEWEST = 100_290L
    }
}
