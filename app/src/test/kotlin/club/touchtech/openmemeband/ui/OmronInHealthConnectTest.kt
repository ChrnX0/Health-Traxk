package club.touchtech.openmemeband.ui

import androidx.annotation.StringRes
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.FakeHealthConnect
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.omron.PretendOmron
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.reflect.KClass
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.robolectric.Shadows.shadowOf

private const val OFFICIAL = "jp.co.omron.healthcare.omron_connect"
private const val NO_REPEATS = "Não repetir treinos, noites e medidas"

/** What the user's own scale and blood pressure monitor measured, on its way to Health Connect: what goes, what stays here and why, and what each page says of it. */
class OmronInHealthConnectTest : RealOmron() {
    private val hub get() = app.features.health

    @Before
    fun allowHealthConnect() = TourHealthConnect.turnOn(app).let {}

    @After
    fun forgetHealthConnect() {
        connect = null
    }

    private fun LocalDateTime.moment() = atZone(ZoneId.systemDefault()).toInstant()

    /** What Omron's own app wrote there. */
    private fun official(vararg records: Record) = runBlocking<Unit> { connect!!.from(OFFICIAL) { insertRecords(records.toList()) } }

    private fun weight(at: LocalDateTime, kg: Double) = WeightRecord(at.moment(), null, Mass.kilograms(kg), Metadata.manualEntry("w$at", 1))

    /** The work that sends once something changed, which here has nobody to do it. */
    private fun send() = assertTrue("there was nothing to send", runBlocking { hub.exportPending() })

    private fun kilosThere() = runBlocking { connect!!.there<WeightRecord>().map { it.weight.inKilograms }.sorted() }

    /** The app may do there all that it asks for but write [these]. */
    private fun forbid(vararg these: KClass<out Record>) =
        connect!!.permissions.replaceGrantedPermissions(HealthConnectExport.PERMISSIONS - these.map { HealthPermission.getWritePermission(it) }.toSet())

    /** The page of Health Connect, with all that this app sends there open. */
    private fun sending(title: String = "O que este app grava") {
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        tap(title)
    }

    // --- the page of Health Connect ---

    @Test
    fun `what the own scale measured goes there, and the page counts it by kind`() {
        paired(scale)
        open(height = 9_000)
        sending()
        assertUnder("Peso", "Permitido · nada enviado ainda")
        scale.weigh(0, today("00:01").minusDays(200), 82.4)
        scale.weigh(0, today("00:01"), 80.4, fat = null)
        assertNull(read(scale))
        send()
        assertUnder("Peso", "2 enviados · ")
        assertUnder("Gordura corporal", "1 enviado · ")
        assertUnder("Metabolismo basal", "2 enviados · ")
        assertUnder("Pressão arterial", "Permitido · nada enviado ainda")
        assertEquals(listOf(80.4, 82.4), kilosThere())
    }

    @Test
    fun `what the own monitor measured goes there too`() {
        monitor.press(0, today("00:01"), 121, 78, 62)
        paired(monitor)
        open(height = 9_000)
        send()
        sending()
        assertUnder("Pressão arterial", "1 enviado · ")
        assertUnder("Peso", "Permitido · nada enviado ainda")
        assertEquals(listOf(121.0), runBlocking { connect!!.there<BloodPressureRecord>().map { it.systolic.inMillimetersOfMercury } })
    }

    @Test
    fun `what Omron's own app already sent isn't sent again, the page says so, and it goes once repeating is allowed`() {
        val at = today("00:01")
        scale.weigh(0, at, 80.4)
        paired(scale)
        open(height = 9_000)
        official(weight(at, 80.4))
        send()
        sending()
        assertUnder("Peso", "1 medida não enviada: outro app já tem")
        assertUnder("Gordura corporal", "1 enviado · ")
        assertEquals(emptyList<Double>(), kilosThere())
        tap(NO_REPEATS)
        send()
        assertUnder("Peso", "1 enviado · ")
        assertGone("outro app já tem")
        assertEquals(listOf(80.4), kilosThere())
    }

    @Test
    fun `some went and some another app has, and the page tells both`() {
        for (back in 1L..3L) scale.weigh(0, today("00:01").minusDays(back), 80.0 + back)
        paired(scale)
        open(height = 9_000)
        official(weight(today("00:01").minusDays(1), 81.0), weight(today("00:01").minusDays(3), 83.0))
        send()
        sending()
        assertUnder("Peso", "1 enviado · ")
        // Each in its own line, the second right after the first.
        val lines = written()
        assertEquals("$lines", "2 medidas não enviadas: outro app já tem", lines[lines.indexOf("Peso") + 2])
    }

    @Test
    fun `the switch against repeats asks to read the measurements of other apps too`() {
        open(height = 9_000)
        connect!!.permissions.replaceGrantedPermissions(HealthConnectExport.WRITE_PERMISSIONS)
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        tap(NO_REPEATS)
        val asked = shadowOf(activity).lastRequestedPermission.requestedPermissions.toSet()
        for (type in listOf(ExerciseSessionRecord::class, WeightRecord::class, BodyFatRecord::class, BasalMetabolicRateRecord::class, BloodPressureRecord::class)) {
            assertTrue("it doesn't ask for ${type.simpleName}", HealthPermission.getReadPermission(type) in asked)
        }
    }

    // --- the page of each device ---

    @Test
    fun `the page of each device says what Health Connect can't get yet, and leads to where it is allowed`() {
        scale.weigh(0, today("00:01"), 80.4)
        monitor.press(0, today("00:01"), 121, 78, 62)
        paired(scale)
        paired(monitor)
        open(height = 9_000)
        forbid(WeightRecord::class, BodyFatRecord::class)
        go(Route.Omron(monitor.model))
        assertSees("Ao longo do tempo")
        settle(1_000)
        assertGone("Enviar à Conexão Saúde")
        back()
        go(Route.Omron(scale.model))
        assertSees("Falta permitir: Peso, Gordura corporal")
        assertGone("Falta permitir: Peso, Gordura corporal, Metabolismo basal")
        tap("Enviar à Conexão Saúde")
        assertEquals(Route.SettingsSub(SettingsPage.HEALTH_CONNECT), pages().last())
        assertSees("Permitir o que falta")
        back()
        assertSees("Falta permitir: Peso, Gordura corporal")
        leave()
        // Allowed on Android's own page.
        forbid()
        comeBack()
        assertSees("Ao longo do tempo")
        assertGone("Enviar à Conexão Saúde")
    }

    @Test
    fun `where nothing at all is allowed, the page of the device says so too`() {
        monitor.press(0, today("00:01"), 121, 78, 62)
        paired(monitor)
        open(height = 9_000)
        connect!!.permissions.replaceGrantedPermissions(emptySet())
        go(Route.Omron(monitor.model))
        assertSees("Falta permitir: Pressão arterial")
    }

    @Test
    fun `with Health Connect off, or nothing measured, the page of the device doesn't speak of it`() {
        paired(scale)
        open(height = 9_000)
        forbid(WeightRecord::class)
        go(Route.Omron(scale.model))
        assertSees("Ler agora")
        settle(1_000)
        assertGone("Enviar à Conexão Saúde")
        scale.weigh(0, today("00:01"), 80.4)
        assertNull(read(scale))
        assertSees("Enviar à Conexão Saúde")
        hub.setAutomaticHealthConnect(false)
        dropScreen()
        open(height = 9_000)
        go(Route.Omron(scale.model))
        assertSees("Ao longo do tempo")
        settle(1_000)
        assertGone("Enviar à Conexão Saúde")
    }

    // --- deleting ---

    @Test
    fun `a measurement deleted here leaves Health Connect too, as its question says`() {
        scale.weigh(0, today("00:01").minusDays(1), 81.0)
        scale.weigh(0, today("00:02"), 61.3)
        paired(scale)
        open(height = 9_000)
        send()
        assertEquals(listOf(61.3, 81.0), kilosThere())
        go(Route.Omron(scale.model))
        tap(said("61,3", "Hoje"))
        tap("Excluir esta medida")
        assertOnSheet("Excluir a medida de 61,3 kg deste celular?")
        assertOnSheet("com a Conexão Saúde ligada, sai de lá também")
        tap("Excluir")
        assertSees("Medida excluída.")
        send()
        assertEquals(listOf(81.0), kilosThere())
    }

    @Test
    fun `deleting a time of them takes them out of Health Connect, and only of these is it said`() {
        scale.weigh(0, today("00:01").minusDays(40), 82.0)
        scale.weigh(0, today("00:01"), 80.4)
        paired(scale)
        night(1, "23:00" to "06:30")
        open(height = 9_000)
        send()
        assertEquals(listOf(80.4, 82.0), kilosThere())
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        tap("Apagar os dados escolhidos")
        assertOnSheet("O que já foi ao backup do Google Drive precisa ser apagado lá.")
        assertOnSheet("O que este app enviou destes registros sai de lá também.")
        tap("Cancelar")
        tap("Peso, altura e pressão")
        tap("Apagar os dados escolhidos")
        assertOnSheet("Com a Conexão Saúde ligada, as que este app enviou saem de lá também.")
        assertTrue(inFront().none { "Apagar também da Conexão Saúde" in words(it) })
        tap("Apagar deste celular")
        assertSees("Registros apagados: 1.")
        send()
        assertEquals(listOf(82.0), kilosThere())
    }

    // --- all of it at every size ---

    private val found = mutableListOf<String>()

    private fun plain(text: String) = text.replace('\u00a0', ' ').replace("\uFEFF", "")

    private fun word(@StringRes text: Int, vararg with: Any) = plain(activity.getString(text, *with))

    private fun look(where: String) {
        settle(300)
        (badTexts() + unreadTexts()).forEach { found += "$where: $it" }
    }

    /** What is new on the pages of Health Connect, of the scale and of the synced data, with the longest that each can say. */
    private fun visits(language: String, fontScale: Float, width: Int, bold: Boolean) {
        open(language, height = if (width < 384) 18_000 else 12_000, fontScale = fontScale, width = width, bold = bold)
        forbid()
        sending(word(R.string.hcx_writes_title))
        tap(word(R.string.ux_explain))
        assertSees(word(R.string.hcx_why_devices))
        assertSees(word(R.string.traxk_shared_title))
        look("Health Connect")
        back()
        forbid(WeightRecord::class, BodyFatRecord::class, BasalMetabolicRateRecord::class)
        go(Route.Omron(scale.model))
        assertSees(word(R.string.omron_send))
        tap(word(R.string.ux_how_it_works))
        assertSees(word(R.string.omron_note_kept))
        look("the scale")
        tap(nodes().map(::words).first { "80" in it && it.startsWith(word(R.string.h_today)) && it != "80,4 kg" })
        tap(word(R.string.omron_delete))
        look("the question about one")
        tap(word(R.string.cancel))
        tap(word(R.string.sheet_handle))
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        tap(word(R.string.traxk_delete_cat_omron))
        tap(word(R.string.traxk_delete_action))
        assertOnSheet(word(R.string.omron_delete_warning))
        look("the question about a time")
        tap(word(R.string.cancel))
    }

    private fun wholeIn(language: String) {
        for (back in 0L..3L) scale.weigh(0, today("00:01").minusDays(back), 80.4)
        paired(scale)
        open(language)
        official(weight(today("00:01").minusDays(1), 80.4), weight(today("00:01").minusDays(3), 80.4))
        send()
        for ((fontScale, width, bold) in listOf(Triple(1f, 384, false), Triple(1.5f, 384, false), Triple(1.15f, 320, true), Triple(2f, 320, false))) {
            dropScreen()
            visits(language, fontScale, width, bold)
        }
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `all that is said of it is whole at every size, in Portuguese`() = wholeIn("pt-rBR")

    @Test
    fun `all that is said of it is whole at every size, in English`() = wholeIn("en-rUS")

    companion object {
        /** One for each test, however many times its app is closed and opened. */
        private var connect: FakeHealthConnect? = null

        @BeforeClass
        @JvmStatic
        fun ownHealthConnect() {
            HealthConnectAccess.replacement = { connect ?: FakeHealthConnect().also { connect = it } }
        }
    }
}
