package club.touchtech.openmemeband.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.testing.stubs.Stub
import androidx.work.WorkManager
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.FakeHealthConnect
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.importBatch
import club.touchtech.openmemeband.health.markParsed
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.workout
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** What the app says is in Health Connect is there, and what isn't there is sent, or said to be missing. */
class SentToHealthConnectTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val hub get() = app.features.health
    private val export get() = hub.healthConnect

    @Before
    fun allowHealthConnect() = TourHealthConnect.turnOn(app).let {}

    @After
    fun forgetHealthConnect() {
        connect = null
    }

    private fun at(daysAgo: Long, hour: Int) = today.minusDays(daysAgo).atTime(hour, 0).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    /** Half an hour of running, as the file of Mi Fitness brings it. */
    private fun imported(start: Long) = hub.store.importBatch {
        it.workout(HealthStore.Workout(start, start + 1_800, offset(start), 1, 0, 1_800, 5_000, 300, 140, 170, 90, 5_000, null, null, null, null, null, null))
    }

    /** The workouts of this app that Health Connect has. */
    private fun there() = runBlocking { connect!!.there<ExerciseSessionRecord>().map { it.startTime.epochSecond }.sorted() }

    /** Whether the page of the workout that began at [start] says that Health Connect has it. */
    private fun said(start: Long): Boolean {
        go(Route.Workout(start))
        if (!sees("Compartilhar")) tap("Exportar")
        settle(600)
        return sees(SAVED)
    }

    @Test
    fun `a workout that is there is said to be there`() {
        val start = at(2, 9)
        imported(start)
        open()
        assertTrue("before it is sent", !said(start))
        runBlocking { export.export() }
        assertEquals(listOf(start), there())
        assertTrue("the page left open, once it is sent", await { sees(SAVED) })
        leave()
        runBlocking { connect!!.fake.deleteRecords(ExerciseSessionRecord::class, emptyList(), listOf("health-traxk-workout-$start")) }
        comeBack()
        assertGone(SAVED)
    }

    @Test
    fun `one from before the first export isn't said to be there`() {
        val start = at(40, 9)
        imported(start)
        runBlocking { export.export() }
        assertEquals(emptyList<Long>(), there())
        open()
        assertTrue(!said(start))
    }

    @Test
    fun `nor is one that the person took out of Health Connect`() {
        val start = at(2, 9)
        imported(start)
        runBlocking {
            export.export()
            connect!!.fake.deleteRecords(ExerciseSessionRecord::class, emptyList(), listOf("health-traxk-workout-$start"))
        }
        assertEquals(emptyList<Long>(), there())
        open()
        assertTrue(!said(start))
    }

    @Test
    fun `nor one that Health Connect didn't take`() {
        val start = at(2, 9)
        imported(start)
        connect!!.fake.overrides.insertRecords = Stub { handed ->
            if (handed.any { it is ExerciseSessionRecord }) throw IllegalArgumentException("refused")
            InsertRecordsResponse(handed.map { "hc" })
        }
        assertTrue(runBlocking { export.export() }.startsWith("Exported"))
        assertEquals(emptyList<Long>(), there())
        open()
        assertTrue(!said(start))
    }

    @Test
    fun `nor one that Health Connect won't tell of, until it does`() {
        val start = at(2, 9)
        imported(start)
        runBlocking { export.export() }
        connect!!.fake.overrides.readRecords = Stub { throw SecurityException("not allowed") }
        open()
        assertTrue(!said(start))
        connect!!.fake.overrides.readRecords = null
        leave()
        comeBack()
        assertSees(SAVED)
    }

    @Test
    fun `one sent with the others of its kind is said to be there`() {
        val start = at(40, 9)
        imported(start)
        runBlocking { export.exportCategory(HealthPermission.getWritePermission(ExerciseSessionRecord::class)) }
        assertEquals(listOf(start), there())
        open()
        assertTrue(said(start))
    }

    @Test
    fun `a walk of days ago that is made a workout goes too`() {
        val start = at(6, 9)
        hub.store.putMinutes(offset(start), List(20) { MinuteSample(start + it * 60, steps = 115, heartRate = 105) })
        runBlocking { hub.exportPending() }
        open()
        tap("Treinos")
        tap("Adicionar treino")
        assertGone("Isto foi um treino?")
        assertTrue(runBlocking { hub.exportPending() })
        assertEquals(1, there().size)
        assertTrue(said(there().single()))
    }

    private fun zip(table: String, csv: String): Uri {
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("x_$table.csv"))
                z.write(csv.toByteArray())
                z.closeEntry()
            }
        }.toByteArray()
        return Uri.parse("content://files/$table").also { shadowOf(app.contentResolver).registerInputStreamSupplier(it) { ByteArrayInputStream(bytes) } }
    }

    /** Brings runs begun at [starts] in as a person does, from the page that imports what Mi Fitness exports. */
    private fun bring(vararg starts: Long) {
        go(Route.SettingsSub(SettingsPage.IMPORT_MI_FITNESS))
        val runs = starts.joinToString("") { start ->
            val run = listOf(
                "time" to start, "timezone" to offset(start) / 900, "version" to 4, "sport_type" to 1, "proto_type" to 1, "start_time" to start,
                "end_time" to start + 1_800, "duration" to 1_800, "distance" to 5_000, "calories" to 300, "avg_hrm" to 140,
            ).joinToString(",", "\"{", "}\"") { (k, v) -> "\"\"$k\"\":$v" }
            "1,2,outdoor_running,$start,running,$run,$start\n"
        }
        val file = zip("hlth_center_sport_record", "Uid,Sid,Key,Time,Category,Value,UpdateTime\n$runs")
        tap("Selecionar os arquivos")
        shadowOf(activity).receiveResult(shadowOf(activity).nextStartedActivityForResult.intent, Activity.RESULT_OK, Intent().setData(file))
        tap("Ver o que será importado")
        tap("Confirmar importação")
    }

    @Test
    fun `what is imported from Mi Fitness goes too, the last month by itself and the rest at a tap`() {
        val (old, recent) = at(60, 9) to at(9, 9)
        runBlocking { hub.exportPending() }
        open()
        bring(old, recent)
        assertSees("Importação concluída")
        assertTrue("the last month wasn't sent", await { there() == listOf(recent) })
        assertTrue(said(recent))
        assertTrue(!said(old))
        go(Route.SettingsSub(SettingsPage.IMPORT_MI_FITNESS))
        assertSees(ONLY_A_MONTH)
        tap("Enviar todo o histórico")
        assertTrue("the rest wasn't sent", await { there() == listOf(old, recent) })
        assertTrue(said(old))
    }

    @Test
    fun `with Health Connect off an import doesn't tell of it`() {
        hub.setAutomaticHealthConnect(false)
        open()
        bring(at(9, 9))
        assertSees("Importação concluída")
        assertGone(ONLY_A_MONTH)
        assertGone("Enviar todo o histórico")
        assertEquals(emptyList<Long>(), there())
    }

    @Test
    fun `the page and the row of Controle say when the last sending failed`() {
        // Of a while ago: the usual sending goes back a day.
        imported(System.currentTimeMillis() / 1000 - 7_200)
        runBlocking {
            export.export()
            hub.readOthers(background = false, minGapSeconds = 0L)
        }
        open()
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        assertSees("Em dia com os outros apps")
        connect!!.fake.overrides.insertRecords = Stub { throw IOException("busy") }
        tap("Sincronizar agora")
        assertSees("Falha ao enviar para a Conexão Saúde")
        assertGone("Em dia com os outros apps")
        go(Tab.BAND)
        tap("Conexão e dados")
        assertSees("Ativado · O último envio falhou")

        connect!!.fake.overrides.insertRecords = null
        runBlocking { export.export() }
        assertSees("Ativado · Último envio: ")
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        assertSees("Em dia com os outros apps")
    }

    @Test
    fun `a sending that failed is told of after the app is opened again`() {
        imported(System.currentTimeMillis() / 1000 - 7_200)
        runBlocking { hub.readOthers(background = false, minGapSeconds = 0L) }
        connect!!.fake.overrides.insertRecords = Stub { throw IOException("busy") }
        assertTrue(runBlocking { export.export() }.startsWith("Failed"))
        open()
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        assertSees("A última troca não terminou")
        assertGone("Esperando a primeira troca")
    }

    @Test
    fun `with Health Connect off nothing is said to wait for it`() {
        // Marked as read, so waiting to be sent, though no file is behind it.
        hub.store.markParsed(ActivityFileId(at(1, 0), -12, 1, 0, 0, 0), ok = true, note = null)
        val band = SimulatedBand(app).also { it.connect() }
        open()
        tap("Pulseira conectada")
        assertSees("Fila de sincronização")
        assertSees("Nada chegando da pulseira · 0 arquivos por ler")
        assertSees("Arquivos à espera de ir para a Conexão Saúde: 1")
        tap("Alça do painel")
        hub.setAutomaticHealthConnect(false)
        dropScreen()
        open()
        tap("Pulseira conectada")
        assertSees("Fila de sincronização")
        assertSees("Sincronização desativada")
        assertGone("Arquivos à espera de ir para a Conexão Saúde")
        band.disconnect()
    }

    @Test
    fun `a suggestion taken back leaves Health Connect too`() {
        val start = at(1, 9)
        hub.store.putMinutes(offset(start), List(20) { MinuteSample(start + it * 60, steps = 115, heartRate = 105) })
        open()
        tap("Treinos")
        tap("Adicionar treino")
        assertGone("Isto foi um treino?")
        runBlocking { hub.exportPending() }
        val sent = there().single()
        go(Route.Workout(sent))
        tap("Remover este treino")
        assertTrue("taken out of the app", await { runBlocking { hub.store.workout(sent) } == null })
        runBlocking { hub.exportPending() }
        assertEquals(emptyList<Long>(), there())
    }

    @Test
    fun `what was held back goes once repeating is allowed`() {
        val start = at(6, 9)
        imported(start)
        runBlocking {
            connect!!.from("com.other") {
                insertRecords(
                    listOf(
                        ExerciseSessionRecord(
                            Instant.ofEpochSecond(start + 20), null, Instant.ofEpochSecond(start + 1_790), null,
                            Metadata.manualEntry("w", 1), ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
                        ),
                    ),
                )
            }
            hub.exportPending()
        }
        assertEquals("another app has it", emptyList<Long>(), there())
        open()
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        assertSees("1 treino não enviado: outro app já tem")
        val works = WorkManager.getInstance(app).also { it.cancelUniqueWork(ON_CHANGE).result.get() }
        tap("Não repetir treinos, noites e medidas")
        assertGone("outro app já tem")
        assertTrue("nothing asked for it to be sent", await { works.getWorkInfosForUniqueWork(ON_CHANGE).get().any { !it.state.isFinished } })
        assertTrue(runBlocking { hub.exportPending() })
        assertEquals(listOf(start), there())
    }

    /** On the narrowest screen, in bold a little larger and at the largest text size, in both languages. */
    @Test
    fun `what is said of a sending is whole at every size`() {
        open()
        bring(at(9, 9))
        assertSees("Importação concluída")
        assertTrue(await { there().isNotEmpty() && !export.status.value.running })
        connect!!.fake.overrides.insertRecords = Stub { throw IOException("busy") }
        hub.store.putMinutes(offset(at(0, 0)), List(20) { MinuteSample(at(0, 0) + it * 60, steps = 90) })
        assertTrue(runBlocking { export.export() }.startsWith("Failed"))
        val found = mutableListOf<String>()
        fun note(where: String) = (badTexts() + unreadTexts()).forEach { found += "$where $it" }
        for ((language, month, unfinished, why) in listOf(
            listOf("pt-rBR", ONLY_A_MONTH, "A última troca não terminou", "Como é calculado"),
            listOf("en-rUS", "Only the last 30 days go to Health Connect on their own.", "The last exchange didn't finish", "How this is worked out"),
        )) for ((scale, bold) in listOf(1.15f to true, 2f to false)) {
            dropScreen()
            open(language, height = 9_000, fontScale = scale, width = 320, bold = bold)
            go(Route.SettingsSub(SettingsPage.IMPORT_MI_FITNESS))
            assertSees(month)
            note("$language $scale import")
            go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
            assertSees(unfinished)
            tap(why)
            settle(300)
            note("$language $scale Health Connect")
        }
        assertEquals("", found.joinToString("\n"))
    }

    private companion object {
        const val SAVED = "Salvo na Conexão Saúde"
        const val ONLY_A_MONTH = "Vão sozinhos para a Conexão Saúde só os últimos 30 dias."

        /** The work that sends once something changed. */
        const val ON_CHANGE = "health-connect-on-change"
        private var connect: FakeHealthConnect? = null

        @BeforeClass
        @JvmStatic
        fun ownHealthConnect() {
            HealthConnectAccess.replacement = { connect ?: FakeHealthConnect().also { connect = it } }
        }
    }
}
