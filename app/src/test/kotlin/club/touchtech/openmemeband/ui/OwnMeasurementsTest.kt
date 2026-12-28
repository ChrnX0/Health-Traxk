package club.touchtech.openmemeband.ui

import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Pressure
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.FakeHealthConnect
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.omron.PretendOmron
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.today.dayName
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/** Omron's app, which isn't installed here: the page knows its name all the same. */
private const val OFFICIAL = "jp.co.omron.healthcare.omron_connect"
private const val OFFICIAL_NAME = "OMRON connect"

/**
 * What the user's own scale and blood pressure monitor measured, in the rest of the app: with Health Connect off too, beside what other apps wrote
 * there, and never as if it had come from one of them.
 */
class OwnMeasurementsTest : RealOmron() {
    @After
    fun forgetHealthConnect() {
        connect = null
    }

    private fun wrote(app: String, vararg records: Record) = runBlocking<Unit> { connect!!.from(app) { insertRecords(records.toList()) } }

    private fun cuff(at: Long, systolic: Double, diastolic: Double) = BloodPressureRecord(
        Instant.ofEpochSecond(at), null, Metadata.manualEntry("p$at", 1), Pressure.millimetersOfMercury(systolic), Pressure.millimetersOfMercury(diastolic),
    )

    private fun weight(at: Long, kg: Double) = WeightRecord(Instant.ofEpochSecond(at), null, Mass.kilograms(kg), Metadata.manualEntry("w$at", 1))

    private fun burn(at: Long, kcal: Double) = BasalMetabolicRateRecord(Instant.ofEpochSecond(at), null, Power.kilocaloriesPerDay(kcal), Metadata.manualEntry("b$at", 1))

    /** What other apps wrote comes in, as when the app is opened again. */
    private fun fetch() = runBlocking { app.features.health.readOthers(background = false, minGapSeconds = 0L) }

    /** As if the last time that it came in were an hour ago. */
    private fun fetchedLongAgo() = store.writableDatabase.execSQL("UPDATE external_reads SET read_at = read_at - 3600")

    /** The app reads it, and nothing stands in the way. */
    private fun reads(device: PretendOmron) = assertNull(read(device))

    /** What the list of the open page of a measure says, from its title on. */
    private fun records() = written().dropWhile { it != "Registros" }.drop(1).takeWhile { it != "Como é calculado" }

    // --- Hoje ---

    @Test
    fun `the pressure of the own monitor comes to an open Hoje, with Health Connect off`() {
        paired(monitor)
        open(height = 6_000)
        assertGone("Pressão arterial")
        monitor.press(0, today("00:01"), 121, 78, 62)
        reads(monitor)
        assertSees("Pressão arterial")
        assertSees("121/78 mmHg")
        assertSees("Medidor de pressão Omron")
        tap("Pressão arterial")
        assertEquals(Route.OtherAppMetric("pressure"), pages().last())
        assertSees("121/78 mmHg")
    }

    /** In the same words everywhere: beats out of rhythm say nothing against the number, and a reading that wasn't well taken does. */
    @Test
    fun `a pressure that the monitor warned about says so wherever it is shown`() {
        fun told(what: String) = written().count { what in it }
        monitor.press(0, today("00:01"), 141, 90, 71, irregular = true)
        paired(monitor)
        open(height = 6_000)
        assertSees("141/90 mmHg")
        assertEquals(listOf(1, 0), listOf(told("batimentos irregulares"), told("com aviso do medidor")))
        tap("Pressão arterial")
        assertEquals("beside the number at the top, and in its row", listOf(2, 0), listOf(told("batimentos irregulares"), told("com aviso do medidor")))
        back()
        monitor.press(0, today("00:02"), 152, 95, 70, moved = true)
        reads(monitor)
        assertSees("152/95 mmHg")
        assertEquals(listOf(0, 1), listOf(told("batimentos irregulares"), told("com aviso do medidor")))
        monitor.press(0, today("00:03"), 118, 76, 64)
        reads(monitor)
        assertSees("118/76 mmHg")
        assertEquals(listOf(0, 0), listOf(told("batimentos irregulares"), told("com aviso do medidor")))
        tap("Pressão arterial")
        assertSees("118/76 mmHg")
        assertEquals("only in the rows of the first two", listOf(1, 1), listOf(told("batimentos irregulares"), told("com aviso do medidor")))
    }

    @Test
    fun `the weight of the own scale comes to an open Hoje, with Health Connect off`() {
        paired(scale)
        open(height = 6_000)
        assertGone("Último peso")
        scale.weigh(0, today("00:01"), 80.4)
        reads(scale)
        assertSees("Último peso")
        assertSees("80,4 kg")
        assertSees("Balança Omron")
        tap("Último peso")
        assertEquals(Route.OtherAppMetric("weight"), pages().last())
        assertSees("80,4 kg")
    }

    @Test
    fun `of two monitors the last measurement is the one on Hoje`() {
        TourHealthConnect.turnOn(app)
        monitor.press(0, today("00:01"), 121, 78, 62)
        wrote("com.cuff", cuff(at("23:50", back = 1), 134.0, 86.0))
        paired(monitor)
        open(height = 6_000)
        // The page reads the first of them by itself. Google's pretend Health Connect tells of what changed since only once.
        assertTrue("nothing of other apps was read", await { app.features.health.others.state.value.version > 0 })
        assertSees("121/78 mmHg")
        assertGone("134/86 mmHg")
        wrote("com.cuff", cuff(at("00:10"), 129.0, 81.0))
        fetch()
        assertSees("129/81 mmHg")
        assertSees("com.cuff")
        assertGone("121/78 mmHg")
        tap("Pressão arterial")
        assertSees("Todos juntos")
        assertEquals("the page begins with the one that was tapped", "129/81 mmHg", written().first { it.endsWith(" mmHg") })
        assertEquals(listOf("129/81 mmHg", "121/78 mmHg", "134/86 mmHg"), records().filter { it.endsWith(" mmHg") })
    }

    /** That app tells the moment when it got them, some seconds later, and knows nothing of what the monitor warned about. */
    @Test
    fun `what the user measured is their device's on Hoje, also when Omron's app has it too`() {
        TourHealthConnect.turnOn(app)
        monitor.press(0, today("00:01"), 141, 90, 71, irregular = true)
        scale.weigh(0, today("00:01"), 80.45)
        wrote(OFFICIAL, cuff(at("00:01") + 40, 141.0, 90.0), weight(at("00:01") + 40, 80.4))
        paired(monitor)
        paired(scale)
        open(height = 6_000)
        assertTrue("nothing of other apps was read", await { app.features.health.others.state.value.version > 0 })
        assertSees("141/90 mmHg")
        assertSees("Medidor de pressão Omron")
        assertSees("batimentos irregulares")
        assertSees("80,5 kg")
        assertSees("Balança Omron")
        assertGone(OFFICIAL_NAME)
        assertEquals("omron:scale", app.features.state.value.weights.measured?.app)
    }

    /** Without Health Connect the app shows nothing that other apps wrote, and what it had copied before is no news. */
    @Test
    fun `with Health Connect off another app's later one doesn't hide the own one`() {
        TourHealthConnect.turnOn(app)
        monitor.press(0, today("00:01"), 121, 78, 62)
        wrote("com.cuff", cuff(at("00:10"), 129.0, 81.0))
        paired(monitor)
        open(height = 6_000)
        fetch()
        assertSees("129/81 mmHg")
        app.features.health.setAutomaticHealthConnect(false)
        dropScreen()
        open(height = 6_000)
        assertSees("121/78 mmHg")
        assertGone("129/81 mmHg")
    }

    @Test
    fun `a pressure of long ago isn't on Hoje`() {
        monitor.press(0, today("00:01").minusDays(40), 121, 78, 62)
        paired(monitor)
        open(height = 6_000)
        settle(2_000)
        assertGone("Pressão arterial")
        monitor.press(0, today("00:01").minusDays(29), 118, 76, 64)
        reads(monitor)
        assertSees("118/76 mmHg")
    }

    /** Their clocks are set by hand and know nothing of time zones. Whatever hour a device tells, what it tells has been measured. */
    @Test
    fun `what a device with its clock ahead measured counts as soon as it is read`() {
        monitor.press(0, today("00:01"), 121, 78, 62)
        scale.weigh(0, today("00:01"), 80.4)
        paired(monitor)
        paired(scale)
        open(height = 6_000)
        assertSees("121/78 mmHg")
        assertSees("80,4 kg")
        // It is nine in the morning here.
        for ((at, pressure, kg) in listOf(Triple(today("11:30"), 118 to 76, 79.9), Triple(today("02:00").plusDays(1), 116 to 74, 79.5))) {
            monitor.press(0, at, pressure.first, pressure.second, 64)
            scale.weigh(0, at, kg)
            reads(monitor)
            reads(scale)
            val (told, weight) = "${pressure.first}/${pressure.second} mmHg" to "$kg kg".replace('.', ',')
            assertSees(told)
            assertSees(weight)
            assertEquals("the weight of the profile", kg.toFloat(), app.features.state.value.weights.now?.kg)
            tap("Pressão arterial")
            assertSees(told)
            assertEquals("the pressure at the top of its page", told, written().first { it.endsWith(" mmHg") })
            assertEquals("and in the list", told, records().first { it.endsWith(" mmHg") })
            back()
            tap("Último peso")
            assertSees(weight)
            assertEquals("the weight at the top of its page", weight, written().first { it.endsWith(" kg") })
            assertEquals("and in the list", weight, records().first { it.endsWith(" kg") })
            // The first weighing of a day is the one that counts, and two in the morning is still the day before.
            assertEquals("and the last in the chart", "79,9 kg", tips("Peso").last().split(" · ")[1])
            back()
        }
    }

    // --- the page of a measure ---

    @Test
    fun `the page of a measure tells who measured it, and the user picks one of them`() {
        TourHealthConnect.turnOn(app)
        for (back in 1L..3L) scale.weigh(0, today("00:01").minusDays(back), 80.0 + back)
        wrote("com.scale", weight(at("00:10"), 79.2))
        paired(scale)
        open(height = 6_000)
        fetch()
        go(Route.OtherAppMetric("weight"))
        assertSees("79,2 kg")
        assertSees("81,0 kg")
        tap("Balança Omron")
        assertSees("81,0 kg")
        assertGone("79,2 kg")
        tap("Como é calculado")
        assertSees("O que os seus aparelhos mediram fica separado aqui.")
        assertGone("O que outros apps gravaram fica separado aqui.")
        tap("com.scale")
        assertSees("79,2 kg")
        assertGone("81,0 kg")
        assertSees("O que outros apps gravaram fica separado aqui.")
        assertGone("O que os seus aparelhos mediram fica separado aqui.")
        tap("Balança Omron")
        assertSees("81,0 kg")
    }

    @Test
    fun `what the own scale and other apps measured is one history, each weighing once, until the user picks one of them`() {
        TourHealthConnect.turnOn(app)
        for (back in 1L..3L) scale.weigh(0, today("00:01").minusDays(back), 80.0 + back)
        // Omron's app has them since long before this phone read the scale.
        wrote(OFFICIAL, *(2L..6L).map { weight(at("00:01", back = it) + 40, 80.0 + it) }.toTypedArray())
        paired(scale)
        open(height = 6_000)
        fetch()
        go(Route.OtherAppMetric("weight"))
        assertSees("Todos juntos")
        fun list(vararg said: String) = records().let { all -> all.filter { it.endsWith(" kg") } to said.map { name -> all.count { it.startsWith(name) } } }
        fun kilos(back: IntRange) = back.map { "8$it,0 kg" }
        assertEquals("each says who measured it", kilos(1..6) to listOf(3, 3), list("Balança Omron", OFFICIAL_NAME))
        tap("Como é calculado")
        assertSees("cada medida uma vez só")
        tap(OFFICIAL_NAME)
        assertEquals("all that it has, and its name is over them already", kilos(2..6) to listOf(0), list(OFFICIAL_NAME))
        tap("Balança Omron")
        assertEquals(kilos(1..3) to listOf(0), list("Balança Omron"))
        tap("Todos juntos")
        assertEquals(kilos(1..6), list().first)
    }

    @Test
    fun `two apps are never put together where no device of the user's measured the same thing`() {
        TourHealthConnect.turnOn(app)
        wrote("com.scale", weight(at("00:10"), 79.2))
        wrote("com.other", weight(at("00:20"), 78.8))
        open(height = 6_000)
        fetch()
        go(Route.OtherAppMetric("weight"))
        assertSees("78,8 kg")
        assertSees("com.scale")
        assertGone("Todos juntos")
        assertGone("79,2 kg")
    }

    @Test
    fun `a measurement that is read shows on the open page of its measure`() {
        scale.weigh(0, today("00:01").minusDays(1), 81.0)
        paired(scale)
        open(height = 6_000)
        go(Route.OtherAppMetric("weight"))
        assertSees("81,0 kg")
        scale.weigh(0, today("00:01"), 80.4)
        reads(scale)
        assertSees("80,4 kg")
    }

    @Test
    fun `a measurement of long before the page shows is told by its day, once it is read`() {
        fun newest(back: Long) = LocalDate.now().let { today ->
            val day = activity.resources.dayName(today.minusDays(back), inside = true, today, Locale.forLanguageTag("pt-BR"))
            "O registro mais recente é de $day".replace('\u00A0', ' ')
        }
        TourHealthConnect.turnOn(app)
        paired(scale)
        open(height = 6_000)
        fetch()
        go(Route.OtherAppMetric("bmr"))
        assertSees("Nada gravado neste período.")
        assertGone("O registro mais recente é de")
        wrote("com.scale", burn(at("00:01", back = 60), 1_700.0))
        fetch()
        assertSees(newest(back = 60))
        scale.weigh(0, today("00:01").minusDays(40), 81.0, bmr = 1_712)
        reads(scale)
        assertSees(newest(back = 40))
    }

    @Test
    fun `what another app wrote comes in when the page of its measure is opened, and while it is open`() {
        TourHealthConnect.turnOn(app)
        open(height = 6_000)
        fetch()
        fun follows(kind: String, before: Pair<Record, String>, then: Pair<Record, String>) {
            wrote("com.scale", before.first)
            fetchedLongAgo()
            go(Route.OtherAppMetric(kind))
            assertSees(before.second)
            wrote("com.scale", then.first)
            fetch()
            assertSees(then.second)
            back()
        }
        follows("weight", weight(at("00:10"), 79.2) to "79,2 kg", weight(at("00:20"), 78.8) to "78,8 kg")
        follows("pressure", cuff(at("00:10"), 129.0, 81.0) to "129/81 mmHg", cuff(at("00:20"), 125.0, 79.0) to "125/79 mmHg")
    }

    @Test
    fun `the fat and the resting burn that the scale worked out have their pages too`() {
        scale.weigh(0, today("00:01"), 80.4, fat = 24.3, bmr = 1_712)
        // One that knows nothing but the weight.
        scale.weigh(0, today("00:02"), 80.5, fat = null, muscle = null, visceral = null, bmr = null)
        paired(scale)
        open(height = 6_000)
        go(Route.OtherAppMetric("body_fat"))
        assertSees("24,3%")
        assertSees("Balança Omron")
        assertGone("Todos juntos")
        back()
        go(Route.OtherAppMetric("bmr"))
        assertSees("1.712 kcal")
    }

    @Test
    fun `what came from other apps doesn't list what this phone read itself`() {
        scale.weigh(0, today("00:01"), 80.4)
        paired(scale)
        open(height = 6_000)
        go(Route.SettingsSub(SettingsPage.OTHER_APPS))
        assertSees("Ligue a Conexão Saúde para ver isto")
        assertGone("Balança Omron")
    }

    // --- the page of each device ---

    @Test
    fun `the page of each device leads to its measures over time, once there are some`() {
        paired(scale)
        paired(monitor)
        open(height = 9_000)
        go(Route.Omron(scale.model))
        assertSees("Ler agora")
        assertGone("Ao longo do tempo")
        scale.weigh(0, today("00:01"), 80.4)
        reads(scale)
        assertSees("Ao longo do tempo")
        for ((name, kind) in listOf("Peso" to "weight", "Gordura corporal" to "body_fat", "Metabolismo basal" to "bmr")) {
            tap(name)
            assertEquals(Route.OtherAppMetric(kind), pages().last())
            back()
        }
        back()
        monitor.press(0, today("00:01"), 121, 78, 62)
        reads(monitor)
        go(Route.Omron(monitor.model))
        assertSees("Ao longo do tempo")
        tap("Pressão arterial")
        assertEquals(Route.OtherAppMetric("pressure"), pages().last())
    }

    @Test
    fun `what the official app sends shows on the page while it is open`() {
        TourHealthConnect.turnOn(app)
        open(height = 9_000)
        go(Route.Omron(monitor.model))
        assertSees("Ou continue com o OMRON connect")
        assertGone("Já chegam medidas pelo OMRON connect")
        wrote(OFFICIAL, cuff(at("00:10"), 129.0, 81.0))
        fetch()
        assertSees("Já chegam medidas pelo OMRON connect")
    }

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
