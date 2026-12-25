package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Test

/** Health Connect keeps what an app wrote there after the app is uninstalled, signed with its package: the phone doesn't know the name any more. */
class OtherAppNamesTest : WholeTexts() {
    private fun weighedBy(vararg packages: String) {
        val at = at(7, 10, today.minusDays(1))
        app.features.health.store.putExternal(packages.mapIndexed { i, from -> ExternalRow("w$i", "weight", at - i, at - i, null, 81.2, app = from) }, 1)
        open(width = 384)
    }

    @Test
    fun `an app that was uninstalled keeps its name`() {
        weighedBy("com.xiaomi.wearable")
        go(Route.SettingsSub(SettingsPage.OTHER_APPS))
        assertSees("Mi Fitness · ")
        assertGone("com.xiaomi.wearable")
    }

    @Test
    fun `an app that is on the phone has the name that the phone gives it`() {
        app.putApp("com.strava", "Strava de testes")
        weighedBy("com.strava")
        go(Route.SettingsSub(SettingsPage.OTHER_APPS))
        assertSees("Strava de testes · ")
    }

    @Test
    fun `each app to choose from has its name, and one that nobody knows its package`() {
        weighedBy("com.sec.android.app.shealth", "com.example.scale")
        go(Route.OtherAppMetric("weight"))
        assertSees("Samsung Health")
        assertSees("com.example.scale")
        assertGone("com.sec.android.app.shealth")
    }
}
