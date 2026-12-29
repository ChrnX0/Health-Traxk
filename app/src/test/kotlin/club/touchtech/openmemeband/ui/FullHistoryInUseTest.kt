package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.FullHistory
import club.touchtech.openmemeband.health.newestExternal
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.workouts
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a person says on a page goes in the history too. On a full phone it can't be written there, and that may neither close the app nor be the end of it. */
class FullHistoryInUseTest : InTheMorning() {
    private val history by lazy { FullHistory(store) }

    @After
    fun room() = history.makeRoom()

    /** [press] finds no room for what it changes, the person is told, and with room again it is [done]. */
    private fun onAFullPhone(press: () -> Unit, done: () -> Boolean) {
        history.fill()
        press()
        assertSees("Sem espaço no celular. O que mudou agora ainda não foi guardado.")
        assertFalse("there was room", done())
        history.makeRoom()
        leave()
        comeBack()
        assertTrue("it was lost", await(done))
    }

    /** How many days go to Health Connect again. */
    private fun queued() = store.readableDatabase.rawQuery("SELECT COUNT(*) FROM health_export_pending", null).use { it.moveToFirst(); it.getInt(0) }

    private fun aNight() {
        night(0, "23:00" to "06:30")
        open()
        store.writableDatabase.delete("health_export_pending", null, null)
        go(Route.Sleep())
    }

    @Test
    fun `what a night really was`() {
        aNight()
        tap("Registro errado?")
        onAFullPhone({ tap("Cochilo") }) { queued() == 1 }
    }

    @Test
    fun `when a night really was`() {
        aNight()
        tap("Ajustar horários")
        onAFullPhone({ tap("Salvar ajuste") }) { queued() == 1 }
    }

    @Test
    fun `a workout confirmed and taken back`() {
        val from = at("06:30")
        store.putMinutes(0, List(150) { MinuteSample(from + it * 60L, steps = if (it < 40) 130 else 0, heartRate = if (it < 40) 140 else 65) })
        open()
        tap("Treinos")
        assertSees("Isto foi um treino?")
        onAFullPhone({ tap("Adicionar treino") }) { store.workouts().size == 1 }
        go(Route.Workout(store.workouts().single().start))
        onAFullPhone({ tap("Remover este treino") }) { store.workouts().isEmpty() }
    }

    /** Deleting isn't put off: whoever is told that nothing went may think better of it. */
    private fun refusedWhileFull(ask: () -> Unit, confirm: String, left: () -> Int) {
        val before = left()
        ask()
        history.fill()
        tap(confirm)
        assertSees("Sem espaço no celular: nada foi apagado.")
        assertEquals(before, left())
        history.makeRoom()
        settle(5_000)
        assertEquals("it went by itself", before, left())
        ask()
        tap(confirm)
        assertSees("Registros apagados: $before.")
        assertEquals(0, left())
    }

    @Test
    fun `workouts deleted from this phone`() {
        store.putStrength(at("06:30"), 1_800)
        open()
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        tap("Treinos")
        refusedWhileFull({ tap("Apagar os dados escolhidos") }, "Apagar deste celular") { store.workouts().size }
    }

    @Test
    fun `the copies of what other apps have`() {
        store.putExternal(listOf(ExternalRow("w", "weight", at("06:30"), at("06:30"), null, 70.0, app = "com.scale")), 1)
        open()
        go(Route.SettingsSub(SettingsPage.OTHER_APPS))
        refusedWhileFull({ tap("Apagar estas cópias") }, "Apagar") { store.newestExternal(at("08:00")).size }
    }
}
