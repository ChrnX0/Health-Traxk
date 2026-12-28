package club.touchtech.openmemeband.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.testing.stubs.Stub
import androidx.work.WorkManager
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.FakeHealthConnect
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.exportOnly
import club.touchtech.openmemeband.health.hiddenSleeps
import club.touchtech.openmemeband.health.importBatch
import club.touchtech.openmemeband.health.markParsed
import club.touchtech.openmemeband.health.pendingHealthExport
import club.touchtech.openmemeband.health.putBreaths
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.workout
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.dayName
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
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
        assertTrue(runBlocking { export.exportOnly("workout") })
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
        val held = holdAt(old)
        tap("Enviar todo o histórico")
        val sending = AtWork(HISTORY)
        assertSees("Começa pelos dados mais antigos.")
        assertGone("Enviar todo o histórico")
        held.countDown()
        sending.ends()
        assertSees(ALL_WENT)
        assertSees(ONLY_A_MONTH)
        assertEquals(listOf(old, recent), there())
        assertTrue(said(old))
    }

    /** Six runs, a month one from the other, the oldest first. Of them Health Connect has none, and nothing else waits to go. */
    private fun halfYear(): List<Long> {
        val starts = (1L..6).map { at(it * 31, 9) }.sorted()
        starts.forEach(::imported)
        assertTrue(runBlocking { hub.exportPending() })
        assertEquals(emptyList<Long>(), there())
        return starts
    }

    private fun List<Long>.onTheirWay(call: FakeHealthConnect.Call) = filter { "health-traxk-workout-$it" in call.sends }

    /** The run that began at [start] is on its way until the latch opens. */
    private fun holdAt(start: Long) = CountDownLatch(1).also { held -> connect!!.onCall = { if (listOf(start).onTheirWay(it).isNotEmpty()) held.await() } }

    private fun refuse(start: Long) {
        connect!!.onCall = { if (listOf(start).onTheirWay(it).isNotEmpty()) throw IOException("busy") }
    }

    /** The day that a history begun with [starts] got to when the third of them is still to go: two weeks go at a time. */
    private fun reached(starts: List<Long>) =
        Instant.ofEpochSecond(starts[0] + 56 * 86_400).atZone(zone).toLocalDate()
            .let { app.resources.dayName(it, inside = true, LocalDate.now(zone), Locale.forLanguageTag("pt-BR")) }.replace('\u00A0', ' ')

    private fun waiting() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(HISTORY).get().filter { !it.state.isFinished }.map { it.id }

    /** What waits under [HISTORY] once [action] had it go now, whenever the next try would have been. */
    private fun goesNowAfter(action: () -> Unit): AtWork {
        val before = waiting()
        action()
        assertTrue("nothing has it go now", await { waiting().let { it.isNotEmpty() && it != before } })
        return AtWork(HISTORY)
    }

    @Test
    fun `everything goes though the app is closed on the way, and the page says how far it got`() {
        val starts = halfYear()
        open()
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        val held = holdAt(starts[2])
        tap("Enviar todo o histórico")
        assertSees("Começa pelos dados mais antigos.")
        val sending = AtWork(HISTORY)
        assertSees("Enviando todo o histórico")
        assertSees("Já foi até ${reached(starts)}, e continua daí se você fechar o app.")
        assertEquals(starts.take(2), there())
        dropScreen()
        sending.stops()
        held.countDown()
        sending.ends()

        open()
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        assertSees("Já foi até ${reached(starts)}, e continua daí")
        val again = ArrayList<Long>()
        connect!!.onCall = { again += starts.onTheirWay(it) }
        AtWork(HISTORY, later = Duration.ofMinutes(1)).ends()
        assertSees(ALL_WENT)
        assertSees("Em dia com os outros apps")
        assertEquals(starts, there())
        assertEquals("what was there already doesn't go again", starts.drop(2), again)
    }

    @Test
    fun `a history stopped on the page leaves what went, and can be asked for again`() {
        val starts = halfYear()
        open()
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        val held = holdAt(starts[2])
        tap("Enviar todo o histórico")
        val sending = AtWork(HISTORY)
        assertSees("Já foi até ${reached(starts)}, e continua daí")
        assertGone("Enviar todo o histórico")
        go(Tab.BAND)
        tap("Conexão e dados")
        assertSees("Ativado · Enviando todo o histórico")
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        tap("Parar o envio")
        assertSees("Envio parado. O que já foi continua na Conexão Saúde.")
        assertGone("Já foi até")
        assertGone("Parar o envio")
        held.countDown()
        sending.ends()
        assertTrue("it is still to go on", await { waiting().isEmpty() })
        assertEquals("the one on its way arrives", starts.take(3), there())

        connect!!.onCall = { if (it.writes) throw IOException("busy") }
        tap("Enviar todo o histórico")
        AtWork(HISTORY).ends()
        assertSees("O histórico ainda não começou a ir.")
        assertEquals("it is to be tried again", 1, waiting().size)
        tap("Parar o envio")
        assertTrue("it is still to be tried again", await { waiting().isEmpty() })

        connect!!.onCall = {}
        tap("Enviar todo o histórico")
        AtWork(HISTORY).ends()
        assertSees(ALL_WENT)
        assertEquals(starts, there())
    }

    @Test
    fun `a history that is refused says where it stopped, and goes on when asked to or when the app is opened`() {
        val starts = halfYear()
        open()
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        refuse(starts[2])
        tap("Enviar todo o histórico")
        AtWork(HISTORY).ends()
        assertSees("A última troca não terminou")
        assertSees("O envio do histórico foi até ${reached(starts)} e parou. O app tenta de novo sozinho e continua daí.")
        go(Tab.BAND)
        tap("Conexão e dados")
        assertSees("Ativado · O último envio falhou")
        assertEquals(starts.take(2), there())
        assertEquals("it is tried again by itself", 1, waiting().size)

        refuse(starts[4])
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        goesNowAfter { tap("Sincronizar agora") }.ends()
        assertTrue("it goes on", await { there() == starts.take(4) })
        assertSees("A última troca não terminou")

        connect!!.onCall = {}
        leave()
        goesNowAfter { comeBack() }.ends()
        assertSees(ALL_WENT)
        assertSees("Em dia com os outros apps")
        assertEquals(starts, there())
    }

    @Test
    fun `a history that can't be told what other apps have waits until the app is opened`() {
        val starts = halfYear()
        open()
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        tap("Enviar todo o histórico")
        leave()
        connect!!.closed = true
        AtWork(HISTORY).ends()
        assertEquals(emptyList<Long>(), there())
        connect!!.closed = false
        val sending = goesNowAfter { comeBack() }
        sending.ends()
        assertSees(ALL_WENT)
        assertEquals(starts, there())
    }

    @Test
    fun `a history waits while Health Connect is off, and goes on once it is on again`() {
        val starts = halfYear()
        open()
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        val held = holdAt(starts[2])
        tap("Enviar todo o histórico")
        val sending = AtWork(HISTORY)
        assertSees("Já foi até ${reached(starts)}, e continua daí")
        flip(0)
        assertSees("Nada sai nem entra")
        assertGone("Já foi até")
        assertGone("Parar o envio")
        held.countDown()
        sending.ends()
        assertTrue("it is still to go on", await { waiting().isEmpty() })
        assertEquals("the one on its way arrives", starts.take(3), there())
        goesNowAfter { flip(0) }.ends()
        assertSees(ALL_WENT)
        assertEquals(starts, there())
    }

    @Test
    fun `what the band tells of a day already gone by goes before the end of the history, and when it can't, the end waits for it`() {
        val starts = halfYear()
        open()
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        val held = holdAt(starts[2])
        tap("Enviar todo o histórico")
        val sending = AtWork(HISTORY)
        assertSees("Já foi até ${reached(starts)}, e continua daí")
        val late = at(170, 9)
        imported(late)
        hub.store.markParsed(ActivityFileId(late, -12, 1, 0, 0, 0), ok = true, note = null)
        connect!!.onCall = { if (listOf(late).onTheirWay(it).isNotEmpty()) throw IOException("busy") }
        held.countDown()
        sending.ends()
        assertSees("A última troca não terminou")
        assertSees("O envio do histórico foi até ")
        assertEquals("the others went", starts, there())
        connect!!.onCall = {}
        goesNowAfter { tap("Sincronizar agora") }.ends()
        assertSees(ALL_WENT)
        assertEquals((starts + late).sorted(), there())
    }

    @Test
    fun `what is imported while a history is on its way goes with it`() {
        val starts = halfYear()
        open()
        // As after the app was closed: the third of them is still to go, and nothing waits to send it.
        runBlocking {
            export.askForHistory()
            repeat(5) { assertTrue(export.sendHistory()) }
        }
        assertEquals(starts.take(2), there())
        val older = at(200, 9)
        bring(older)
        assertSees("Envio de todo o histórico à Conexão Saúde")
        AtWork(HISTORY).ends()
        assertSees(ALL_WENT)
        assertEquals(listOf(older) + starts, there())
    }

    /** The page of Health Connect with the kinds that go there. */
    private fun kinds() {
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        tap("O que este app grava")
    }

    /** The button in the row of [kind]: those of the others have the same name. */
    private fun beside(kind: String, name: String): SemanticsNode {
        val title = parts().last { words(it) == kind }
        return inFront().filter { SemanticsActions.OnClick in it.config && words(it) == name }
            .minBy { abs(it.positionInRoot.y + it.size.height / 2f - title.positionInRoot.y) }
    }

    private fun press(kind: String, name: String) {
        able("$name, $kind") { beside(kind, name) }.config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
    }

    /** Steps of long ago, which don't go with the workouts. */
    private fun walkedLongAgo() = at(100, 9).let { hub.store.putMinutes(offset(it), List(20) { i -> MinuteSample(it + i * 60, steps = 90) }) }

    private fun steps() = runBlocking { connect!!.there<StepsRecord>().sumOf { it.count } }

    /** Those of [walkedLongAgo] and of the six runs of [halfYear]. */
    private val allSteps = 20 * 90L + 6 * 5_000

    @Test
    fun `one kind goes alone though the app is closed on the way, and its row says how far it got`() {
        val starts = halfYear()
        walkedLongAgo()
        open()
        kinds()
        val held = holdAt(starts[2])
        press("Treinos", "Enviar")
        assertUnder("Treinos", "Enviando o histórico")
        val sending = AtWork(HISTORY)
        assertUnder("Treinos", "Já foi até ${reached(starts)}")
        assertSees("Treinos: enviando o histórico")
        assertSees("Já foi até ${reached(starts)}, e continua daí se você fechar o app.")
        assertTrue("two at a time", SemanticsProperties.Disabled in beside("Passos", "Enviar").config)
        assertEquals(starts.take(2), there())
        go(Tab.BAND)
        tap("Conexão e dados")
        assertSees("Ativado · Treinos: enviando o histórico")
        dropScreen()
        sending.stops()
        held.countDown()
        sending.ends()

        open()
        kinds()
        assertUnder("Treinos", "Já foi até ${reached(starts)}")
        val again = ArrayList<Long>()
        connect!!.onCall = { again += starts.onTheirWay(it) }
        AtWork(HISTORY, later = Duration.ofMinutes(1)).ends()
        assertSees("Treinos: histórico enviado à Conexão Saúde")
        assertUnder("Treinos", "6 enviados · ")
        assertGone("Já foi até")
        assertEquals(starts, there())
        assertEquals("what was there already doesn't go again", starts.drop(2), again)
        assertEquals("the steps are another kind", 0L, steps())
        press("Passos", "Enviar")
        AtWork(HISTORY).ends()
        assertSees("Passos: histórico enviado à Conexão Saúde")
        assertEquals(allSteps, steps())
    }

    @Test
    fun `one kind is stopped where it was asked for, and can be asked for again`() {
        val starts = halfYear()
        open()
        kinds()
        val held = holdAt(starts[2])
        press("Treinos", "Enviar")
        val sending = AtWork(HISTORY)
        assertUnder("Treinos", "Já foi até ")
        press("Treinos", "Parar")
        assertSees("Envio parado. O que já foi continua na Conexão Saúde.")
        assertGone("Já foi até")
        held.countDown()
        sending.ends()
        assertTrue("it is still to go on", await { waiting().isEmpty() })
        assertEquals("the one on its way arrives", starts.take(3), there())
        press("Treinos", "Enviar")
        AtWork(HISTORY).ends()
        assertSees("Treinos: histórico enviado à Conexão Saúde")
        assertEquals(starts, there())
    }

    @Test
    fun `one kind that is refused says so in its row, and goes on once Health Connect was off and on again`() {
        val starts = halfYear()
        open()
        kinds()
        refuse(starts[2])
        press("Treinos", "Enviar")
        AtWork(HISTORY).ends()
        assertUnder("Treinos", "O último envio falhou")
        assertSees("A última troca não terminou")
        assertSees("O envio do histórico foi até ${reached(starts)} e parou. O app tenta de novo sozinho e continua daí.")
        assertEquals(starts.take(2), there())
        flip(0)
        assertUnder("Treinos", "Permitido · nada enviado ainda")
        assertGone("Parar")
        connect!!.onCall = {}
        goesNowAfter { flip(0) }.ends()
        assertSees("Treinos: histórico enviado à Conexão Saúde")
        assertUnder("Treinos", "6 enviados · ")
        assertEquals(starts, there())
    }

    @Test
    fun `what is imported while one kind is on its way goes with it, and the rest can still be sent`() {
        val starts = halfYear()
        walkedLongAgo()
        open()
        runBlocking {
            export.askForHistory("workout")
            repeat(5) { assertTrue(export.sendHistory()) }
        }
        assertEquals(starts.take(2), there())
        val older = at(200, 9)
        bring(older)
        assertSees("Importação concluída")
        assertSees(ONLY_A_MONTH)
        AtWork(HISTORY).ends()
        assertSees("Treinos: histórico enviado à Conexão Saúde")
        assertEquals(listOf(older) + starts, there())
        assertEquals("the steps are another kind", 0L, steps())
        tap("Enviar todo o histórico")
        AtWork(HISTORY).ends()
        assertSees(ALL_WENT)
        assertEquals(allSteps, steps())
    }

    @Test
    fun `a history that nothing waits to send goes on when the app starts`() {
        val starts = halfYear()
        export.askForHistory()
        hub.start()
        AtWork(HISTORY).ends()
        assertEquals(starts, there())
    }

    @Test
    fun `with a history as the first to go the page doesn't say that nothing went`() {
        imported(at(90, 9))
        open()
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        assertSees("Nenhum envio ainda")
        runBlocking {
            export.askForHistory()
            repeat(2) { assertTrue(export.sendHistory()) }
        }
        assertSees("Já foi até")
        assertGone("Nenhum envio ainda")
    }

    @Test
    fun `a history of nothing says so`() {
        open()
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        tap("Enviar todo o histórico")
        AtWork(HISTORY).ends()
        assertSees("Nenhum registro para enviar")
        assertSees("Enviar todo o histórico")
    }

    /** When each night of this app that Health Connect has begins and ends. */
    private fun nights() = runBlocking { connect!!.there<SleepSessionRecord>().map { it.startTime.epochSecond to it.endTime.epochSecond } }

    private val asleep = at(10, 23)
    private val up = at(9, 7)

    /** The page of a night that is there, and that the usual export no longer goes back to. */
    private fun nightOfLongAgo() {
        hub.store.putSleep(HealthStore.Sleep(asleep, up, offset(up), 90, 300, 90, 0, null, null, null, false), listOf(HealthStore.Stage(asleep, up, SleepStage.LIGHT)), "night")
        runBlocking { export.export() }
        assertEquals(listOf(asleep to up), nights())
        open()
        go(Route.Sleep(today.minusDays(9)))
    }

    @Test
    fun `a night corrected while Health Connect refuses everything is corrected there once it doesn't`() {
        nightOfLongAgo()
        val refused = CountDownLatch(1)
        connect!!.onCall = {
            refused.countDown()
            throw IOException("busy")
        }
        tap("Ajustar horários")
        repeat(6) { tap("+5 min") }
        tap("Salvar ajuste")
        assertSees("Na cama das 23:30 às 07:00")
        runBlocking { hub.exportPending() }
        assertTrue("nobody asked anything of Health Connect", await { refused.count == 0L })
        assertEquals(listOf(asleep to up), nights())
        connect!!.onCall = {}
        assertTrue(runBlocking { hub.exportPending() })
        assertEquals(listOf(asleep + 1_800 to up), nights())
    }

    @Test
    fun `whatever is said of a night of long ago gets there, and so does taking it back`() {
        nightOfLongAgo()
        // What waits when each change is told of: the work it asks for may begin at once.
        val waiting = CopyOnWriteArrayList<List<Long>>()
        val listening = CoroutineScope(Dispatchers.Unconfined).launch { hub.store.changes.drop(1).collect { waiting += hub.store.pendingHealthExport().fileTimes } }
        fun sent(): List<Triple<Long, Long, String?>> {
            assertTrue(runBlocking { hub.exportPending() })
            return runBlocking { connect!!.there<SleepSessionRecord>().map { Triple(it.startTime.epochSecond, it.endTime.epochSecond, it.title) } }
        }
        val asRecorded = listOf(Triple(asleep, up, null))
        tap("Registro errado?")
        tap("Cochilo")
        assertSees("Tipo corrigido por você · original preservado")
        assertEquals(listOf(Triple(asleep, up, "Nap")), sent())
        tap("Registro errado?")
        tap("Voltar ao original")
        assertGone("Tipo corrigido por você · original preservado")
        assertEquals(asRecorded, sent())

        tap("Ajustar horários")
        repeat(3) { tap("+5 min") }
        tap("Salvar ajuste")
        assertSees("Ajustado manualmente · original preservado")
        assertEquals(listOf(Triple(asleep + 900, up, null)), sent())
        tap("Ajustar horários")
        tap("Restaurar original")
        assertGone("Ajustado manualmente · original preservado")
        assertEquals(asRecorded, sent())

        tap("Registro errado?")
        tap("Não era sono: ocultar")
        tap("Registros ocultos (1)")
        assertEquals(emptyList<Any>(), sent())
        tap("Trazer de volta")
        assertSees("Na cama das 23:00 às 07:00")
        assertEquals(asRecorded, sent())
        listening.cancel()
        assertEquals(List(6) { listOf(asleep) }, waiting)
    }

    @Test
    fun `a night hidden while something else is on its way is taken back though the app is closed`() {
        nightOfLongAgo()
        val (asked, held) = CountDownLatch(1) to CountDownLatch(1)
        connect!!.onCall = {
            asked.countDown()
            held.await()
        }
        val sending = thread { runBlocking { export.export() } }
        assertTrue("nothing is on its way", await { asked.count == 0L })
        tap("Registro errado?")
        tap("Não era sono: ocultar")
        assertTrue("it isn't hidden", await { hub.store.hiddenSleeps().size == 1 })
        dropScreen()
        held.countDown()
        sending.join()
        connect!!.onCall = {}
        assertTrue(runBlocking { hub.exportPending() })
        assertEquals(emptyList<Any>(), nights())
    }

    @Test
    fun `a night corrected with Health Connect off is corrected there once it is on again`() {
        nightOfLongAgo()
        hub.setAutomaticHealthConnect(false)
        tap("Ajustar horários")
        repeat(6) { tap("+5 min") }
        tap("Salvar ajuste")
        assertSees("Na cama das 23:30 às 07:00")
        assertTrue(runBlocking { hub.exportPending() })
        assertEquals(listOf(asleep to up), nights())
        hub.setAutomaticHealthConnect(true)
        assertTrue(runBlocking { hub.exportPending() })
        assertEquals(listOf(asleep + 1_800 to up), nights())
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
        assertSees("À espera de ir para a Conexão Saúde: 1")
        tap("Alça do painel")
        hub.setAutomaticHealthConnect(false)
        dropScreen()
        open()
        tap("Pulseira conectada")
        assertSees("Fila de sincronização")
        assertSees("Sincronização desativada")
        assertGone("À espera de ir para a Conexão Saúde")
        tap("Conexão Saúde")
        assertSees("Dados de outros apps")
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

    /** At the same sizes, on the two pages that tell of it. */
    @Test
    fun `what is said of a history on its way is whole at every size`() {
        imported(at(60, 9))
        open()
        bring(at(9, 9))
        assertSees("Importação concluída")
        val found = mutableListOf<String>()
        for ((language, said) in listOf(
            "pt-rBR" to listOf("Começa pelos dados mais antigos.", "O histórico ainda não começou a ir.", "Já foi até ", "O envio do histórico foi até "),
            "en-rUS" to listOf("It starts with the oldest data.", "The history hasn't started to go yet.", "Sent up to ", "The history got to "),
        )) for ((scale, bold) in listOf(1.15f to true, 2f to false)) {
            dropScreen()
            open(language, height = 9_000, fontScale = scale, width = 320, bold = bold)
            export.askForHistory()
            said.forEachIndexed { step, words ->
                if (step == 2) runBlocking { repeat(3) { assertTrue(export.sendHistory()) } } else if (step > 0) export.holdHistory()
                for (page in listOf(SettingsPage.IMPORT_MI_FITNESS, SettingsPage.HEALTH_CONNECT)) {
                    go(Route.SettingsSub(page))
                    assertSees(words)
                    (badTexts() + unreadTexts()).forEach { found += "$language $scale $page '$words': $it" }
                }
            }
            export.dropHistory()
        }
        assertEquals("", found.joinToString("\n"))
    }

    /** The kinds with the longest names, at the same sizes: in their rows, at the top of the page, in Controle and in the message at the end. */
    @Test
    fun `what is said of one kind on its way is whole at every size`() {
        val night = at(40, 1)
        hub.store.putSleep(HealthStore.Sleep(night, night + 7 * 3_600, offset(night), 60, 300, 50, 10, 77, 55, 96, false), emptyList(), "band")
        hub.store.putBreaths(night, night + 7 * 3_600, offset(night), 14.0, "band")
        open()
        val found = mutableListOf<String>()
        for ((language, list, settings, said) in listOf(
            listOf("pt-rBR", "O que este app grava", "Conexão e dados", "Respiração durante o sono: enviando o histórico|Enviando o histórico|Já foi até |O último envio falhou|Respiração durante o sono: histórico enviado à Conexão Saúde"),
            listOf("en-rUS", "What this app sends", "Connection and data", "Breathing during sleep: sending the history|Sending the history|Sent up to |The last export failed|Breathing during sleep: history sent to Health Connect"),
        )) for ((scale, bold) in listOf(1.15f to true, 2f to false)) {
            dropScreen()
            open(language, height = 18_000, fontScale = scale, width = 320, bold = bold)
            fun look(words: String) {
                assertSees(words)
                (badTexts() + unreadTexts()).forEach { found += "$language $scale '$words': $it" }
            }
            val (title, begun, reached, failed, went) = said.split("|")
            export.askForHistory("breathing")
            go(Tab.BAND)
            tap(settings)
            look(title)
            go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
            tap(list)
            look(begun)
            runBlocking { assertTrue(export.sendHistory()) }
            look(reached)
            export.holdHistory()
            look(failed)
            runBlocking { while (export.history.value != null) assertTrue(export.sendHistory()) }
            look(went)
        }
        assertEquals("", found.joinToString("\n"))
    }

    private companion object {
        const val SAVED = "Salvo na Conexão Saúde"
        const val ONLY_A_MONTH = "Vão sozinhos para a Conexão Saúde só os últimos 30 dias."

        const val ALL_WENT = "Todo o histórico foi enviado à Conexão Saúde"

        /** The work that sends once something changed. */
        const val ON_CHANGE = "health-connect-on-change"

        /** The work that sends all there is. */
        const val HISTORY = "health-connect-history"
        private var connect: FakeHealthConnect? = null

        @BeforeClass
        @JvmStatic
        fun ownHealthConnect() {
            HealthConnectAccess.replacement = { connect ?: FakeHealthConnect().also { connect = it } }
        }
    }
}
