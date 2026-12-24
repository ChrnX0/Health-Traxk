package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.recording
import club.touchtech.openmemeband.protocol.activity.StudyFile
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The nights the band recorded, as the person sees them, takes them out of the app and deletes them. */
class NightRecordingsScreenTest : RealApp() {
    private val now = System.currentTimeMillis() / 1000

    /** A night that ended [ago] days ago is on the phone. */
    private fun kept(ago: Int, finished: Boolean = true): StudyFile =
        recording(now - ago * 86_400L - 8 * 3_600, finished).also { RecordingStore.keep(app, it, now) }

    private fun nights(): List<String> = RecordingStore.list(app).map { it.key }

    @Test
    fun `whoever deletes their sleep deletes the recordings of those nights too`() {
        kept(ago = 1)
        val old = kept(ago = 60)
        open()
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        tap("Apagar dados selecionados")
        tap("Apagar localmente")
        assertSees("Registros locais removidos: 1.")
        assertEquals("only the nights of the last 30 days", listOf(old.key), nights())
        tap("Tudo")
        tap("Apagar dados selecionados")
        tap("Apagar localmente")
        assertTrue(await { nights().isEmpty() })
    }
}
