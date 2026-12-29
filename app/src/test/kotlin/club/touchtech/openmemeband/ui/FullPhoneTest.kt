package club.touchtech.openmemeband.ui

import android.os.storage.StorageManager
import club.touchtech.openmemeband.data.ShadowFullDisk
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.data.settingsFile
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.FeltEffortStore
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import java.io.File
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The phone has no room left while the app is in use. JUnit 4, for Robolectric. */
@Config(shadows = [ShadowFullDisk::class])
class FullPhoneTest : RealUse() {
    @After
    fun room() {
        ShadowFullDisk.full = false
        runBlocking { Unsaved.tryAgain() }
    }

    private fun stored() = File(app.filesDir, "felt_effort.json").run { if (isFile) readText() else "" }

    @Test
    fun `an answer that a full phone has no room for stays, the app says so, and it is written once there is room`() {
        val end = System.currentTimeMillis() / 1000 - 600
        val mine = Span(end - 1800, end)
        app.features.health.store.putDone(mine.start, sport = 1, seconds = 1800)
        use()
        go(Tab.WORKOUTS)
        tap("Dar uma nota")
        ShadowFullDisk.full = true
        tap("Entre muito difícil e máximo")
        assertEquals(listOf(mine), FeltEffortStore.given(app).map { it.workout })
        assertEquals("", stored())
        assertTrue("${texts()}", await { texts().any { it.startsWith("Nota guardada") } })
        pass(Duration.ofSeconds(8))
        assertSees("Sem espaço no celular. O que mudou agora ainda não foi guardado.")
        pass(Duration.ofSeconds(20))
        go(Tab.TODAY)
        assertSees("O celular está sem espaço")
        tap("Liberar espaço")
        assertEquals(StorageManager.ACTION_MANAGE_STORAGE, shadowOf(app).nextStartedActivity.action)
        ShadowFullDisk.full = false
        leave()
        comeBack()
        assertGone("O celular está sem espaço")
        assertTrue(stored(), "${mine.start}" in stored())
    }

    private fun isOn() = app.features.state.value.musicOn

    @Test
    fun `a switch that the phone doesn't let be written stays as it was put, and is written once it does`() {
        use()
        go(Route.WeatherMusic)
        val was = isOn()
        // A folder is where the next copy of the settings goes.
        val inTheWay = File(settingsFile("features").path + ".tmp")
        File(inTheWay, "x").mkdirs()
        try {
            flip(2)
            assertEquals(!was, isOn())
            assertSees("O celular não deixou guardar o que mudou agora.")
            go(Tab.TODAY)
            assertSees("O celular não deixou o app guardar")
            assertGone("Liberar espaço")
        } finally {
            inTheWay.deleteRecursively()
        }
        // It goes back to normal without a word: the app looks again each minute.
        pass(Duration.ofSeconds(61))
        assertGone("O celular não deixou o app guardar")
        assertEquals(!was, isOn())
    }
}
