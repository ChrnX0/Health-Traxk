package club.touchtech.openmemeband.ui

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Pressure
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.FakeHealthConnect
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.bodyReadings
import club.touchtech.openmemeband.health.deleteOmron
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * The weight has three ways in: typed in the profile, measured by a scale whose app writes it to Health Connect, or by one that this phone
 * reads itself. There is only one weight, though, the last one known, wherever the app shows it, counts with it or tells it to the band.
 */
class WeightTest : RealUse() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val yesterday = today.minusDays(1)
    private var readings = 0

    @Before
    fun allowHealthConnect() = TourHealthConnect.turnOn(app).let {}

    @After
    fun forgetHealthConnect() {
        connect = null
    }

    /** Someone steps on the scale, and its app writes it down. */
    private fun weighs(kg: Double, at: Instant = Instant.now().minusSeconds(60), id: String = "w${readings++}") = runBlocking<Unit> {
        connect!!.from("com.scale") { insertRecords(listOf(WeightRecord(at, null, Mass.kilograms(kg), Metadata.manualEntry(id, 1)))) }
    }

    /** Someone steps on the scale that this phone reads itself, and it is read. */
    private fun stepsOn(kg: Double, at: Instant = Instant.now().minusSeconds(60)) {
        val clock = LocalDateTime.ofInstant(at, zone).withNano(0)
        val reading = BodyReading(clock, kg, fat = 28.1, muscle = 31.9, visceral = 11, bmr = 1_700, bmi = 25.4, number = ++readings)
        app.features.health.store.putOmron(listOf(OmronRecord(0, ByteArray(32), reading)), OmronOwner("scale", 0))
    }

    private fun withoutHealthConnect() = app.features.health.setAutomaticHealthConnect(false)

    /** As the app does when it comes back to the screen, or on its own in the [background], without the minutes it leaves between two of them. */
    private fun read(background: Boolean = false) = runBlocking { app.features.health.readOthers(background, minGapSeconds = 0L) }

    /** Opens the editor of the profile, where [offered] is the weight already filled in, writes in the fields named and saves. */
    private fun edit(offered: String, vararg said: Pair<String, String>, button: String = "Editar perfil e metas") {
        go(Route.SettingsSub(SettingsPage.PROFILE))
        tap(button)
        assertSees("Peso (kg) $offered")
        for ((field, text) in said) type(field, text)
        tap("Salvar")
        back()
    }

    private fun burned(day: LocalDate, active: Int) {
        val midnight = day.atStartOfDay(zone)
        app.features.health.store.putSummary(DailySummary(midnight.toEpochSecond(), midnight.offset.totalSeconds, steps = 9_000, activeKcal = active), midnight.toEpochSecond())
    }

    /** Mifflin-St Jeor, for the profile [RealApp] fills in. */
    private fun rest(kg: Double, day: LocalDate) = (10 * kg + 6.25 * 178 - 5 * Period.between(LocalDate.of(1985, 5, 20), day).years + 5).roundToInt()

    private fun kcal(n: Int) = String.format(Locale.forLanguageTag("pt-BR"), "%,d kcal", n)

    /** On Hoje, in the profile, in the row of Controle and on the band; the profile also says who measured it, if anyone did. */
    private fun assertWeight(kg: Double, text: String, typed: Boolean = false, by: String = "com.scale") {
        assertSees("Último peso")
        assertSees(text)
        if (typed) assertSees("Do seu perfil") else assertGone("Do seu perfil")
        assertTrue("the band was told ${band.fromPhone.weight}", await { band.fromPhone.weight == kg.toFloat() })
        go(Route.SettingsSub(SettingsPage.PROFILE))
        assertSees(text)
        if (typed) assertGone("Medido por") else assertSees("Medido por $by")
        back()
        tap("Controle")
        assertSees("Você e suas metas")
        if (!sees(" cm · ")) tap("Você e suas metas")
        assertSees(" cm · $text")
        tap("Hoje")
    }

    @Test
    fun `the weight of the scale is the weight everywhere`() {
        weighs(80.4)
        // Then the cat.
        weighs(4.2, Instant.now().minusSeconds(30))
        useAtRest()
        assertWeight(80.4, "80,4 kg")
    }

    @Test
    fun `a weighing of long ago counts, though Hoje only shows a recent one`() {
        weighs(80.4, today.minusDays(40).atTime(8, 0).atZone(zone).toInstant())
        useAtRest()
        assertTrue("the band was told ${band.fromPhone.weight}", await { band.fromPhone.weight == 80.4f })
        assertGone("Último peso")
    }

    @Test
    fun `a weight typed in the profile counts until the next weighing`() {
        weighs(80.4)
        useAtRest()
        edit("80,4", "Peso (kg)" to "79,5")
        assertWeight(79.5, "79,5 kg", typed = true)
        weighs(81.0, Instant.now())
        read()
        assertWeight(81.0, "81,0 kg")
    }

    @Test
    fun `saving the rest of the profile leaves the weight as it was measured`() {
        weighs(80.25)
        useAtRest()
        edit("80,3", "Altura (cm)" to "179")
        assertTrue("the band was told ${band.fromPhone.height}", await { band.fromPhone.height == 179 })
        assertWeight(80.25, "80,3 kg")
    }

    /** A guest steps on the scale, and the user takes that out of the scale's app. */
    @Test
    fun `a weighing taken back gives way to the one before`() {
        weighs(82.0, yesterday.atTime(8, 0).atZone(zone).toInstant())
        weighs(60.0, id = "guest")
        useAtRest()
        assertWeight(60.0, "60,0 kg")
        runBlocking { connect!!.from("com.scale") { deleteRecords(WeightRecord::class, emptyList(), listOf("guest")) } }
        read()
        assertWeight(82.0, "82,0 kg")
    }

    @Test
    fun `without the permission the weight stays and nothing says where it came from`() {
        weighs(80.4)
        useAtRest()
        assertWeight(80.4, "80,4 kg")
        connect!!.permissions.replaceGrantedPermissions(HealthConnectExport.PERMISSIONS - HealthPermission.getReadPermission(WeightRecord::class))
        read()
        assertGone("Último peso")
        go(Route.SettingsSub(SettingsPage.PROFILE))
        assertGone("Medido por")
        assertSees("80,4 kg")
        back()
        connect!!.permissions.replaceGrantedPermissions(HealthConnectExport.PERMISSIONS)
        read()
        assertWeight(80.4, "80,4 kg")
    }

    /** Switched off, the app shows nothing that other apps wrote. It was still the last weight known, and the user's. */
    @Test
    fun `with Health Connect off the weight of another app leaves Hoje and stays the user's`() {
        weighs(80.4)
        useAtRest()
        assertWeight(80.4, "80,4 kg")
        withoutHealthConnect()
        dropScreen()
        open()
        assertSees("Passos")
        settle(2_000)
        assertGone("Último peso")
        assertEquals(80.4f, band.fromPhone.weight)
    }

    // --- the scale that this phone reads itself ---

    /** The first reading of all comes page by page, and Android may end the app in the middle of it. */
    @Test
    fun `a weight of another app doesn't count while only part of them was read`() {
        withoutHealthConnect()
        useAtRest()
        val now = Instant.now().epochSecond
        app.features.health.store.putExternal(listOf(ExternalRow("w", "weight", now - 60, now - 60, null, 82.0, app = "com.scale")), pass = 1)
        stepsOn(80.4, Instant.now().minusSeconds(3_600))
        assertWeight(80.4, "80,4 kg", by = "Balança Omron")
    }

    @Test
    fun `the weight of the own scale is the weight everywhere, with Health Connect off too`() {
        withoutHealthConnect()
        useAtRest()
        stepsOn(80.4)
        assertWeight(80.4, "80,4 kg", by = "Balança Omron")
        // The next one, while the app is open.
        stepsOn(79.9, Instant.now())
        assertWeight(79.9, "79,9 kg", by = "Balança Omron")
    }

    @Test
    fun `of two scales the last weighing is the one that counts`() {
        weighs(82.0, Instant.now().minusSeconds(7_200))
        useAtRest()
        stepsOn(80.4, Instant.now().minusSeconds(3_600))
        assertWeight(80.4, "80,4 kg", by = "Balança Omron")
        weighs(81.0)
        read()
        assertWeight(81.0, "81,0 kg")
    }

    /** The scale took a guest for the user, who deletes that one here. */
    @Test
    fun `an own weighing deleted here gives way to the one before, and the last of them to the weight typed`() {
        val store = app.features.health.store
        fun delete(kg: Double) = store.deleteOmron(OmronModel.SCALE, store.bodyReadings(0, Long.MAX_VALUE).single { it.reading.kg == kg }.id)
        useAtRest()
        edit("78", "Peso (kg)" to "79,5")
        stepsOn(82.0, Instant.now())
        stepsOn(60.0, Instant.now())
        assertTrue("the band was told ${band.fromPhone.weight}", await { band.fromPhone.weight == 60.0f })
        delete(60.0)
        assertWeight(82.0, "82,0 kg", by = "Balança Omron")
        delete(82.0)
        assertTrue("the band was told ${band.fromPhone.weight}", await { band.fromPhone.weight == 79.5f })
        assertGone("Último peso")
        go(Route.SettingsSub(SettingsPage.PROFILE))
        assertSees("79,5 kg")
        assertGone("Medido por")
    }

    @Test
    fun `with Health Connect off an own weighing deleted here gives way to the one before too`() {
        val store = app.features.health.store
        withoutHealthConnect()
        useAtRest()
        stepsOn(82.0, Instant.now().minusSeconds(120))
        stepsOn(60.0)
        assertTrue("the band was told ${band.fromPhone.weight}", await { band.fromPhone.weight == 60.0f })
        store.deleteOmron(OmronModel.SCALE, store.bodyReadings(0, Long.MAX_VALUE).single { it.reading.kg == 60.0 }.id)
        assertWeight(82.0, "82,0 kg", by = "Balança Omron")
    }

    @Test
    fun `without the permission for other apps the own scale still says that it measured the weight`() {
        weighs(82.0, Instant.now().minusSeconds(3_600))
        useAtRest()
        stepsOn(80.4)
        assertWeight(80.4, "80,4 kg", by = "Balança Omron")
        connect!!.permissions.replaceGrantedPermissions(HealthConnectExport.PERMISSIONS - HealthPermission.getReadPermission(WeightRecord::class))
        read()
        assertWeight(80.4, "80,4 kg", by = "Balança Omron")
    }

    /** It was the last one known, so it stays, as the user's own; the own scale goes on from there. */
    @Test
    fun `without the permission the later weight of another app stays until the own scale has a new one`() {
        stepsOn(82.0, Instant.now().minusSeconds(3_600))
        weighs(80.4)
        useAtRest()
        assertWeight(80.4, "80,4 kg")
        connect!!.permissions.replaceGrantedPermissions(HealthConnectExport.PERMISSIONS - HealthPermission.getReadPermission(WeightRecord::class))
        read()
        assertWeight(80.4, "80,4 kg", typed = true)
        stepsOn(79.9, Instant.now())
        assertWeight(79.9, "79,9 kg", by = "Balança Omron")
    }

    @Test
    fun `a day keeps the weight that the own scale measured`() {
        withoutHealthConnect()
        burned(yesterday, 450)
        stepsOn(90.0, yesterday.minusDays(2).atTime(8, 0).atZone(zone).toInstant())
        stepsOn(80.0)
        useAtRest()
        go(Route.MetricDetail(Metric.CALORIES, yesterday))
        assertSees(kcal(rest(90.0, yesterday)))
        assertSees(kcal(450 + rest(90.0, yesterday)))
    }

    /** The last weight is the same as before, and only that day has another one. */
    @Test
    fun `an open day follows an older weighing that is read later`() {
        withoutHealthConnect()
        burned(yesterday, 450)
        stepsOn(80.0)
        useAtRest()
        go(Route.MetricDetail(Metric.CALORIES, yesterday))
        assertSees(kcal(rest(80.0, yesterday)))
        stepsOn(90.0, yesterday.minusDays(2).atTime(8, 0).atZone(zone).toInstant())
        assertSees(kcal(rest(90.0, yesterday)))
    }

    // --- however it came ---

    @Test
    fun `a weighing read with the app away reaches the band once it is back`() {
        useAtRest()
        leave()
        band.carryAway()
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
        weighs(79.6)
        read(background = true)
        band.turnOn()
        connected()
        assertTrue("the band was told ${band.fromPhone.weight}", await { band.fromPhone.weight == 79.6f })
        comeBack()
        assertWeight(79.6, "79,6 kg")
    }

    @Test
    fun `the weight is still the scale's after Android closed the app`() {
        weighs(80.4)
        useAtRest()
        assertWeight(80.4, "80,4 kg")
        closedByAndroid()
        open()
        connected()
        assertWeight(80.4, "80,4 kg")
    }

    /** The scale told it before the app was even installed, and the user fills in the rest. */
    @Test
    fun `a first profile starts from the weight of the scale`() {
        weighs(80.4)
        use()
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).firstInstallTime = System.currentTimeMillis()
        runBlocking { app.features.update { it.copy(profile = null, weights = it.weights.copy(typed = null)) } }
        edit("80,4", "Altura (cm)" to "178", button = "Definir perfil e metas")
        assertWeight(80.4, "80,4 kg")
    }

    @Test
    fun `a day keeps the weight it had`() {
        burned(yesterday, 450)
        weighs(90.0, yesterday.minusDays(2).atTime(8, 0).atZone(zone).toInstant())
        weighs(80.0)
        useAtRest()
        go(Route.MetricDetail(Metric.CALORIES, yesterday))
        assertSees(kcal(rest(90.0, yesterday)))
        assertSees(kcal(450 + rest(90.0, yesterday)))
    }

    /**
     * Halfway between two tenths, one page rounded up and the other to the even one. A scale that counts in twentieths tells one like this every other
     * time, and the phone keeps this one as a hair less than half.
     */
    @Test
    fun `a weight is rounded the same way on every page`() {
        weighs(80.45)
        useAtRest()
        assertWeight(80.45, "80,5 kg")
        go(Route.OtherAppMetric("weight"))
        assertSees("Registros")
        assertSees("80,5 kg")
        assertGone("80,4 kg")
    }

    /** Its neighbour on Hoje, from a cuff whose app keeps halves. */
    @Test
    fun `blood pressure is rounded the same way on Hoje and on its own page`() {
        runBlocking {
            connect!!.from("com.cuff") {
                insertRecords(listOf(BloodPressureRecord(Instant.now().minusSeconds(60), null, Metadata.manualEntry("p", 1), Pressure.millimetersOfMercury(126.5), Pressure.millimetersOfMercury(80.5))))
            }
        }
        use()
        assertSees("Pressão arterial")
        val shown = texts().firstNotNullOf { Regex("\\d+/\\d+ mmHg").find(it) }.value
        go(Route.OtherAppMetric("pressure"))
        assertSees("Registros")
        assertSees(shown)
    }

    /** Persian and some Arabic phones write numbers in digits of their own, and the field doesn't read those. */
    @Test
    fun `the weight can be typed where numbers have other digits`() {
        open("fa-rIR")
        go(Route.SettingsSub(SettingsPage.PROFILE))
        assertSees("\u06F7\u06F8\u066B\u06F0 kg")
        tap("Edit profile and goals")
        assertSees("Weight (kg) 78")
        type("Weight (kg)", "79.5")
        tap("Save")
        assertSees("\u06F7\u06F9\u066B\u06F5 kg")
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
