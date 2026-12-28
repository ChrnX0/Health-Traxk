package club.touchtech.openmemeband.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore
import club.touchtech.openmemeband.health.DiscoveryStore
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.bodyReadings
import club.touchtech.openmemeband.health.pressureReadings
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.workouts
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Records of a kind and of a time are deleted for good. So what goes is what was picked, and the question before it names it and counts it. */
class DeletedRecordsTest : WholeTexts() {
    private val store get() = app.features.health.store

    private fun night(daysAgo: Long) = put(
        "sleep", "start" to at(0, 10, today.minusDays(daysAgo)), "end_ts" to at(6, 30, today.minusDays(daysAgo)), "light_min" to 380, "is_nap" to 0,
    )

    private fun workout(daysAgo: Long) = put(
        "workouts", "start" to at(9, 0, today.minusDays(daysAgo)), "end_ts" to at(9, 40, today.minusDays(daysAgo)), "sport" to WALK, "file_subtype" to 8,
        "duration_s" to 2_400,
    )

    private fun ago(start: Long) = ChronoUnit.DAYS.between(Instant.ofEpochSecond(start).atZone(zone).toLocalDate(), today)

    private fun nights() = store.sleeps(0, at(23)).map { ago(it.start) }.sorted()

    private fun workouts() = store.workouts().map { ago(it.start) }.sorted()

    private fun page() {
        open(height = 4000, width = 384)
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        assertSees("Gerenciar e apagar dados")
    }

    private fun picked() = nodes().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map(::words)

    @Test
    fun `the question names what goes and counts it`() {
        listOf(1L, 5, 40).forEach(::night)
        listOf(1L, 100).forEach(::workout)
        page()
        tap("Últimos 7 dias")
        tap("Apagar dados selecionados")
        assertSees("Apagar 2 registros?")
        assertSees("Sono · Últimos 7 dias")
        tap("Cancelar")
        tap("Treinos")
        tap("Mais de 90 dias")
        tap("Apagar dados selecionados")
        assertSees("Apagar 1 registro?")
        assertSees("Treinos · Mais de 90 dias")
        tap("Apagar deste celular")
        assertSees("Registros apagados: 1.")
        assertEquals(listOf(1L), workouts())
        assertEquals(listOf(1L, 5, 40), nights())
    }

    @Test
    fun `where there is nothing to delete nothing is asked`() {
        night(daysAgo = 40)
        page()
        tap("Apagar dados selecionados")
        assertSees("Nenhum registro para apagar nesta escolha.")
        assertGone("Apagar deste celular")
        tap("Tudo")
        assertGone("Nenhum registro para apagar nesta escolha.")
        tap("Apagar dados selecionados")
        assertSees("Apagar 1 registro?")
    }

    @Test
    fun `the diary and the connections are counted and deleted as the rest is`() {
        SleepDiaryStore.save(app, today.toEpochDay(), SleepDiaryStore.Entry(quality = 4))
        SleepDiaryStore.save(app, today.minusDays(40).toEpochDay(), SleepDiaryStore.Entry(quality = 2))
        DiscoveryStore.setReason(app, today.minusDays(2).toEpochDay(), true)
        // How one woke up and one's own words, where earlier versions kept them.
        val notes = app.getSharedPreferences("sleep_notes", Context.MODE_PRIVATE)
        notes.edit().putString("rating_${today.minusDays(3).toEpochDay()}", "TIRED").putStringSet("tags_${today.minusDays(4).toEpochDay()}", setOf("chá")).commit()
        page()
        tap("Diário matinal")
        tap("Apagar dados selecionados")
        assertSees("Apagar 4 registros?")
        assertSees("Diário matinal · Últimos 30 dias")
        tap("Apagar deste celular")
        assertSees("Registros apagados: 4.")
        assertEquals(setOf(today.minusDays(40).toEpochDay()), SleepDiaryStore.all(app).keys)
        assertEquals("what was said of those mornings is gone", emptySet<String>(), notes.all.keys)
        assertTrue(DiscoveryStore.read(app).reasons.isEmpty())

        ConnectionHistoryStore.record(app, connected = true)
        val lines = ConnectionHistoryStore.list(app).size
        tap("Histórico de conexão")
        tap("Apagar dados selecionados")
        assertSees(if (lines == 1) "Apagar 1 registro?" else "Apagar $lines registros?")
        assertGone("Histórico de conexão · ")
        tap("Apagar deste celular")
        assertSees("Registros apagados: $lines.")
        assertTrue(ConnectionHistoryStore.list(app).isEmpty())
    }

    @Test
    fun `what the scale and the blood pressure monitor measured goes together, and nothing else does`() {
        night(daysAgo = 1)
        for (daysAgo in listOf(1L, 40)) {
            val morning = today.minusDays(daysAgo).atTime(7, 5)
            val weighing = BodyReading(morning, 80.1, fat = 28.1, muscle = 31.9, visceral = 11, bmr = 1717, bmi = 27.0, number = 7)
            val pressure = PressureReading(morning, 121, 78, 61, moved = false, irregular = false, cuffWell = true, wristWell = true)
            store.putOmron(listOf(weighing, pressure).map { OmronRecord(0, byteArrayOf(1), it) }, OmronOwner("5f1c09aa", 0), zone)
        }
        page()
        tap("Balança e pressão")
        tap("Apagar dados selecionados")
        assertSees("Apagar 2 registros?")
        assertSees("Balança e pressão · Últimos 30 dias")
        tap("Apagar deste celular")
        assertSees("Registros apagados: 2.")
        assertEquals(listOf(40L, 40L), listOf(store.bodyReadings(0, at(23)), store.pressureReadings(0, at(23))).flatten().map { ago(it.at) })
        assertEquals(listOf(1L), nights())
    }

    /** Back at the first choice, the same button would take other records than those picked. */
    @Test
    fun `what was picked and the question about it are there after the phone is turned`() {
        night(daysAgo = 1)
        listOf(1L, 100).forEach(::workout)
        page()
        tap("Treinos")
        tap("Mais de 90 dias")
        rotate()
        assertSees("Gerenciar e apagar dados")
        assertEquals(listOf("Treinos", "Mais de 90 dias"), picked())
        tap("Apagar dados selecionados")
        assertSees("Apagar 1 registro?")
        rotate()
        assertSees("Apagar 1 registro?")
        tap("Apagar deste celular")
        assertSees("Registros apagados: 1.")
        assertEquals(listOf(1L), workouts())
        assertEquals(listOf(1L), nights())
    }

    @Test
    fun `the question is whole at any text size`() {
        SleepDiaryStore.save(app, today.toEpochDay(), SleepDiaryStore.Entry(quality = 4))
        wholeAtEverySize(Route.SettingsSub(SettingsPage.SYNCED_DATA), "Gerenciar e apagar dados") {
            tap("Diário matinal")
            tap("Mais de 90 dias")
            tap("Apagar dados selecionados")
            assertSees("Nenhum registro para apagar nesta escolha.")
            assertWhole("nothing to delete at $it")
            tap("Últimos 30 dias")
            tap("Apagar dados selecionados")
            assertSees("Apagar 1 registro?")
        }
    }
}
