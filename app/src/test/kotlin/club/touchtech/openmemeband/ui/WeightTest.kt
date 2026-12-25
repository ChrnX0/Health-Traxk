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
import club.touchtech.openmemeband.health.FakeHealthConnect
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * The weight has two ways in: typed in the profile, or measured by a scale whose app writes it to Health Connect. There is only one
 * weight, though, the last one known, wherever the app shows it, counts with it or tells it to the band.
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
    private fun assertWeight(kg: Double, text: String, typed: Boolean = false) {
        assertSees("Último peso")
        assertSees(text)
        if (typed) assertSees("Do seu perfil") else assertGone("Do seu perfil")
        assertTrue("the band was told ${band.fromPhone.weight}", await { band.fromPhone.weight == kg.toFloat() })
        go(Route.SettingsSub(SettingsPage.PROFILE))
        assertSees(text)
        if (typed) assertGone("Medido por") else assertSees("Medido por com.scale")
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

    /** Halfway between two tenths, one page rounded up and the other to the even one. */
    @Test
    fun `a weight is rounded the same way on every page`() {
        weighs(80.25)
        useAtRest()
        assertWeight(80.25, "80,3 kg")
        go(Route.OtherAppMetric("weight"))
        assertSees("Registros")
        assertSees("80,3 kg")
        assertGone("80,2 kg")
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
