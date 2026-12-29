package club.touchtech.openmemeband.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore
import club.touchtech.openmemeband.health.DiscoveryStore
import club.touchtech.openmemeband.health.FeltEffortStore
import club.touchtech.openmemeband.health.MomentLog
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.bodyReadings
import club.touchtech.openmemeband.health.pressureReadings
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.workouts
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Message
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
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
        tap("Apagar os dados escolhidos")
        assertSees("Apagar 2 registros?")
        assertSees("Sono · Últimos 7 dias")
        tap("Cancelar")
        tap("Treinos")
        tap("Mais de 90 dias")
        tap("Apagar os dados escolhidos")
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
        tap("Apagar os dados escolhidos")
        assertSees("Nenhum registro para apagar nesta escolha.")
        assertGone("Apagar deste celular")
        tap("Tudo")
        assertGone("Nenhum registro para apagar nesta escolha.")
        tap("Apagar os dados escolhidos")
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
        tap("Apagar os dados escolhidos")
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
        tap("Apagar os dados escolhidos")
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
        tap("Peso, altura e pressão")
        tap("Apagar os dados escolhidos")
        assertSees("Apagar 2 registros?")
        assertSees("Peso, altura e pressão · Últimos 30 dias")
        tap("Apagar deste celular")
        assertSees("Registros apagados: 2.")
        assertEquals(listOf(40L, 40L), listOf(store.bodyReadings(0, at(23)), store.pressureReadings(0, at(23))).flatten().map { ago(it.at) })
        assertEquals(listOf(1L), nights())
    }

    /** Off from the start for the old years, as who only makes room on the phone may want them kept there. */
    @Test
    fun `with Health Connect on it asks whether they go from there too`() {
        TourHealthConnect.turnOn(app)
        listOf(1L, 100).forEach(::workout)
        night(daysAgo = 1)
        page()
        tap("Treinos")
        tap("Mais de 90 dias")
        tap("Apagar os dados escolhidos")
        assertSees("O que este app já enviou continua lá")
        tap("Apagar também da Conexão Saúde")
        assertSees("O que este app enviou destes registros sai de lá também. Os registros de outros apps ficam.")
        tap("Apagar dos dois lugares")
        assertSees("Registros apagados: 1.")
        assertEquals(listOf(1L), workouts())
        tap("Sono")
        tap("Tudo")
        tap("Apagar os dados escolhidos")
        assertSees("Apagar dos dois lugares")
        tap("Apagar também da Conexão Saúde")
        tap("Apagar deste celular")
        assertEquals(emptyList<Long>(), nights())
        val asked = app.getSharedPreferences("health_connect", Context.MODE_PRIVATE).getString("erased", "").orEmpty()
        assertTrue("only the workouts were to go from there: $asked", "SLEEP" !in asked)
    }

    @Test
    fun `the question with Health Connect on is whole at any text size`() {
        TourHealthConnect.turnOn(app)
        night(daysAgo = 1)
        wholeAtEverySize(Route.SettingsSub(SettingsPage.SYNCED_DATA), "Gerenciar e apagar dados") {
            tap("Apagar os dados escolhidos")
            assertSees("Apagar dos dois lugares")
        }
    }

    /** It is on this phone alone, so the question speaks of no other place where it would have to be deleted. */
    @Test
    fun `what was noted around the person goes by its time too`() {
        val log = MomentLog.get(app)
        listOf(1L, 5, 40).forEach { log.message("chat", Message(at(9, 0, today.minusDays(it)), "Ana", crowd = false)) }
        log.writableDatabase.execSQL("INSERT INTO places VALUES (1, -23.56, -46.65)")
        log.writableDatabase.execSQL("INSERT INTO visits VALUES (?, ?, 1)", arrayOf<Any>(at(14, 0, today.minusDays(1)), at(15, 0, today.minusDays(1))))
        log.namePlace(1, "Oficina")
        page()
        tap("Pessoas, apps e lugares")
        tap("Últimos 7 dias")
        tap("Apagar os dados escolhidos")
        assertSees("Apagar 3 registros?")
        assertSees("Pessoas, apps e lugares · Últimos 7 dias")
        assertSees("A agenda e as chamadas do telefone continuam no Android.")
        assertGone("precisa ser apagado lá")
        tap("Apagar deste celular")
        assertSees("Registros apagados: 3.")
        assertEquals(listOf(40L), log.messages().map { ago(it.at) })
        assertEquals("a place with a name stays known", listOf<String?>("Oficina"), log.places().map { it.name })
        tap("Tudo")
        tap("Apagar os dados escolhidos")
        assertSees("Apagar 1 registro?")
        tap("Apagar deste celular")
        assertSees("Registros apagados: 1.")
        assertTrue(!log.noted().any)
        assertEquals("with all of it go the names too", emptyList<String?>(), log.places().map { it.name })
    }

    /** Whoever has a full phone comes here to make some room, and to delete takes some too. The app closed at this. */
    @Test
    fun `where a full phone has no room to delete, all stays as it was and the page says why`() {
        workout(daysAgo = 1)
        val done = store.workouts().single().let { Span(it.start, it.end) }
        FeltEffortStore.rate(app, done, 7)
        val log = MomentLog.get(app).apply { message("chat", Message(at(9, 0, today.minusDays(1)), "Ana", crowd = false)) }
        page()
        val databases = listOf(store, log).map { it.writableDatabase }
        databases.forEach { it.execSQL("PRAGMA query_only = true") }
        try {
            for (kind in listOf("Treinos", "Pessoas, apps e lugares")) {
                tap(kind)
                tap("Apagar os dados escolhidos")
                tap("Apagar deste celular")
                assertSees("Não foi possível apagar. Se o celular estiver sem espaço, libere um pouco e tente de novo.")
                pass(Duration.ofSeconds(12))
                assertGone("Não foi possível apagar.")
            }
        } finally {
            databases.forEach { it.execSQL("PRAGMA query_only = false") }
        }
        assertEquals(listOf(1L), workouts())
        assertEquals(listOf(done), FeltEffortStore.given(app).map { it.workout })
        assertEquals(1, log.messages().size)
    }

    @Test
    fun `the question about what was noted is whole at any text size`() {
        MomentLog.get(app).message("chat", Message(at(9, 0, today.minusDays(1)), "Ana", crowd = false))
        wholeAtEverySize(Route.SettingsSub(SettingsPage.SYNCED_DATA), "Gerenciar e apagar dados") {
            tap("Pessoas, apps e lugares")
            tap("Apagar os dados escolhidos")
            assertSees("Apagar 1 registro?")
        }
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
        tap("Apagar os dados escolhidos")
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
            tap("Apagar os dados escolhidos")
            assertSees("Nenhum registro para apagar nesta escolha.")
            assertWhole("nothing to delete at $it")
            tap("Últimos 30 dias")
            tap("Apagar os dados escolhidos")
            assertSees("Apagar 1 registro?")
        }
    }
}
