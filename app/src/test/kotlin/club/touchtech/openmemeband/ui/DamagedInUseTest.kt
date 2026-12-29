package club.touchtech.openmemeband.ui

import android.content.Intent
import android.content.SharedPreferences
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.endProcess
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.DamagedHistory
import club.touchtech.openmemeband.health.DamagedHistory.State
import club.touchtech.openmemeband.health.LaidOut
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** A page of the history is damaged on a phone in use. JUnit 4, for Robolectric. */
class DamagedInUseTest : RealUse() {
    private val store get() = app.features.health.store

    /** How many minutes there are, and their steps. */
    private fun minutes() = store.readableDatabase.rawQuery("SELECT count(*), sum(steps) FROM minutes", null).use { it.moveToFirst(); it.getInt(0) to it.getInt(1) }

    @Test
    fun `what was on a damaged page comes back from the band's files, and Hoje says so until it is closed`() {
        val now = System.currentTimeMillis() / 60_000 * 60
        for (at in now - 2 * 86_400..now step 60) band.memory.minutes[at] = BandMinute(steps = 12, heartRate = 71)
        useAtRest()
        assertTrue(await { minutes().first > 2_000 })
        settle(5_000)
        val whole = minutes()
        // The daily check is the first to come by.
        synchronized(store) {
            LaidOut(store).run { damage(rows("minutes").filterValues { it > 10 }.keys.last()) }
            assertFalse(store.check())
        }
        assertSees("O seu histórico foi recuperado")
        assertTrue("${minutes()} of $whole", await { minutes() == whole })
        tap("Fechar o aviso sobre o histórico")
        assertGone("O seu histórico foi recuperado")
        closedByAndroid()
        open()
        connected()
        assertGone("O seu histórico foi recuperado")
        assertEquals(whole, minutes())
    }

    /** What the store keeps of a damaged history. All tests share the store, and these stay among the files of the first of them. */
    private inline fun <reified T> kept(name: String) =
        DamagedHistory::class.java.getDeclaredField(name).apply { isAccessible = true }.get(store.damaged) as T

    private fun told(state: State) {
        kept<MutableStateFlow<State?>>("_state").value = state
        settle(600)
    }

    @Test
    fun `the older Hoje says it too`() {
        runBlocking { app.features.update { it.copy(todayClassic = true) } }
        open()
        told(State.SOME_LOST)
        assertSees("O seu histórico foi recuperado")
        tap("Fechar o aviso sobre o histórico")
        assertGone("O seu histórico foi recuperado")
        told(State.ALL_LOST)
        tap("Ver backups")
        assertSees("Backup")
    }

    @Test
    fun `while the history isn't back, Hoje says what it takes`() {
        use()
        told(State.MENDING)
        assertSees("Recuperando o seu histórico")
        assertGone("Fechar o aviso sobre o histórico")
        val prefs = kept<SharedPreferences>("prefs")
        prefs.edit().putLong("room", 123_000_000).putInt("tries", 3).commit()
        told(State.NO_ROOM)
        assertSees("O arquivo estava danificado e foi guardado. Libere 123 MB no celular e tente de novo.")
        told(State.NOT_YET)
        assertSees("O seu histórico ainda não voltou")
        assertGone("Fechar o aviso sobre o histórico")
        var ended = false
        val end = endProcess
        endProcess = { ended = true }
        try {
            tap("Tentar de novo")
        } finally {
            endProcess = end
        }
        assertTrue("the app doesn't begin again", ended)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK, shadowOf(app).nextStartedActivity.flags)
        assertEquals("the tries of before count no more", 0, prefs.getInt("tries", 0))
        told(State.ALL_LOST)
        tap("Ver backups")
        assertGone("O seu histórico se perdeu")
        assertSees("Backup")
    }
}
