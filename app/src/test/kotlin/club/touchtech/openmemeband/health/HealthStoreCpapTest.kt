package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.airsense.AirSenseSettings
import club.touchtech.openmemeband.protocol.airsense.MaskKind
import club.touchtech.openmemeband.protocol.airsense.TherapyMode
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapDetail
import club.touchtech.openmemeband.protocol.cpap.CpapMinute
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.CpapStretch
import club.touchtech.openmemeband.protocol.cpap.CpapSummary
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.protocol.cpap.MaskSpan
import club.touchtech.openmemeband.protocol.cpap.Spread
import java.time.LocalDate
import java.time.OffsetDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The nights of the CPAP in the database: beside what the band recorded, and never mixed with it. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthStoreCpapTest {
    private lateinit var store: HealthStore

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private val evening = LocalDate.of(2026, 1, 8)

    private fun at(time: String): Long = OffsetDateTime.parse("2026-01-$time:00-03:00").toEpochSecond()

    private val night = CpapNight(
        evening, usageMinutes = 412, ahi = 1.3, apneas = 0.4, hypopneas = 0.9, leak = 4.8, maskTimes = 2, apneaSeconds = 32,
        score = 96, usageScore = 70, leakScore = 16, ahiScore = 5, maskScore = 4,
        breathing = listOf(BreathingEvent("obstructiveApnea", at("09T01:00"), at("09T01:00") + 12, 12), BreathingEvent("newWord", null, null, null)),
        machine = listOf(MachineEvent("maskOn", at("08T23:00")), MachineEvent("maskOff", at("09T05:52"))),
    )

    private fun all() = store.cpapNights(LocalDate.MIN, LocalDate.MAX)

    @Test
    fun `a night comes back as it was read, and what nobody told stays untold`() {
        val bare = CpapNight(evening.minusDays(1), usageMinutes = 300)
        val quiet = CpapNight(evening.minusDays(2), usageMinutes = 200, ahi = 0.0, breathing = emptyList(), machine = emptyList())
        assertEquals(3, store.putCpap(listOf(night, bare, quiet)))
        assertEquals(listOf(quiet, bare, night), all())
        assertEquals(listOf(bare), store.cpapNights(evening.minusDays(1), evening.minusDays(1)))
        assertEquals(evening, store.newestCpap())
    }

    @Test
    fun `the list of nights has what its rows say, the newest first`() {
        assertEquals(emptyList<CpapSummary>(), store.cpapSummaries())
        store.putCpap(listOf(CpapNight(evening.minusDays(1), usageMinutes = 300), night, CpapNight(evening.minusDays(2), breathing = night.breathing)))
        assertEquals(
            listOf(CpapSummary(evening, 412, 1.3), CpapSummary(evening.minusDays(1), 300, null), CpapSummary(evening.minusDays(2), null, null)),
            store.cpapSummaries(),
        )
    }

    @Test
    fun `a night without use isn't kept`() {
        assertEquals(0, store.putCpap(listOf(CpapNight(evening), CpapNight(evening.minusDays(1), usageMinutes = 0))))
        assertEquals(emptyList<CpapNight>(), all())
        assertEquals(null, store.newestCpap())
    }

    @Test
    fun `reading a night again changes it only when it came different, and never empties what is known`() {
        store.putCpap(listOf(night))
        val before = store.changes.value
        assertEquals(0, store.putCpap(listOf(night)))
        assertEquals("nobody has to read the screens again for the same night", before, store.changes.value)

        assertEquals(1, store.putCpap(listOf(CpapNight(evening, usageMinutes = 430, ahi = 1.2))))
        assertEquals(listOf(night.copy(usageMinutes = 430, ahi = 1.2)), all())
        assertTrue(store.changes.value > before)

        val fewer = listOf(BreathingEvent("hypopnea", at("09T02:00"), at("09T02:00") + 10, 10))
        store.putCpap(listOf(night.copy(breathing = fewer)))
        assertEquals("the whole list takes the place of the one before", listOf(night.copy(breathing = fewer)), all())
    }

    @Test
    fun `between two moments come the events and the mask, of whichever evening`() {
        val next = CpapNight(
            evening.plusDays(1), usageMinutes = 60,
            breathing = listOf(BreathingEvent("centralApnea", at("09T14:00"), at("09T14:00") + 15, 15)),
            machine = listOf(MachineEvent("maskOn", at("09T13:30")), MachineEvent("maskOff", at("09T14:30"))),
        )
        store.putCpap(listOf(night, next, CpapNight(evening.minusDays(5), breathing = listOf(BreathingEvent("hypopnea", at("04T02:00"), at("04T02:00") + 10, 10)))))
        assertEquals(
            CpapStretch(
                listOf(night.breathing!!.first(), next.breathing!!.single()),
                listOf(MaskSpan(at("08T23:00"), at("09T05:52")), MaskSpan(at("09T13:30"), at("09T14:30"))),
            ),
            store.cpapBetween(at("08T22:00"), at("09T15:00")),
        )
        assertEquals(CpapStretch(emptyList(), listOf(MaskSpan(at("08T23:00"), at("09T05:52")))), store.cpapBetween(at("09T02:00"), at("09T04:00")))
        assertEquals(CpapStretch(emptyList(), emptyList()), store.cpapBetween(at("07T02:00"), at("07T04:00")))
    }

    // --- what the CPAP itself tells ---

    private val detail = CpapDetail(
        obstructive = 0.3, central = 0.1, unclassified = 0.0, arousals = 0.4, cheyneStokes = 0.0,
        leak = Spread(1.2, 8.4, 30.0), mask = Spread(9.1, 10.8, 12.3), inspiratory = Spread(9.4, 11.2, 12.4), expiratory = Spread(6.4, 8.2, 9.4),
        breaths = Spread(14.2, 17.4, 21.6), volume = Spread(0.46, 0.62, 0.9), ventilation = Spread(6.8, 8.9, 12.5),
    )

    private val minutes = listOf(CpapMinute(at("08T23:00"), 6.2, 4.0, 1.2, 14.25, 7.2), CpapMinute(at("08T23:01"), 6.6, null, null, 13.5, null))

    /** What myAir gives and the CPAP doesn't. */
    private val unscored = night.copy(score = null, usageScore = null, leakScore = null, ahiScore = null, maskScore = null)

    private fun read(night: CpapNight = unscored, detail: CpapDetail = this.detail, minutes: List<CpapMinute>? = this.minutes, ahead: Int? = null) =
        CpapRead(night, detail, readTo = minutes?.let { at("09T05:52") }, minutes, ahead)

    @Test
    fun `a night that the CPAP itself told comes back with all that only it tells`() {
        assertEquals(null, store.cpapDetail(evening))
        val bare = CpapDetail(leak = Spread(null, 4.8, null))
        assertEquals(2, store.putCpapRead(listOf(read(), read(CpapNight(evening.minusDays(1), usageMinutes = 300), bare, minutes = null))))
        assertEquals(listOf(CpapNight(evening.minusDays(1), usageMinutes = 300), unscored), all())
        assertEquals(detail, store.cpapDetail(evening))
        assertEquals(minutes, store.cpapMinutes(evening))
        assertEquals(bare, store.cpapDetail(evening.minusDays(1)))
        assertEquals(emptyList<CpapMinute>(), store.cpapMinutes(evening.minusDays(1)))
        assertEquals("of the other one only the day's own numbers were read", mapOf(evening to at("09T05:52")), store.cpapReadTo())

        val before = store.changes.value
        assertEquals(0, store.putCpapRead(listOf(read())))
        assertEquals(before, store.changes.value)
        assertEquals("what it measures is a change too", 1, store.putCpapRead(listOf(read(minutes = minutes.take(1)))))
        assertEquals(minutes.take(1), store.cpapMinutes(evening))
        assertEquals("nobody asked for the minutes again", 0, store.putCpapRead(listOf(CpapRead(unscored, detail, at("09T05:52"), null, null))))
        assertEquals(minutes.take(1), store.cpapMinutes(evening))
    }

    @Test
    fun `a night without use, or that the person deleted, isn't kept from the CPAP either`() {
        store.putCpapRead(listOf(read()))
        assertEquals(1, store.deleteCpapRange(at("08T22:00"), at("08T23:00")))
        assertEquals(0, store.putCpapRead(listOf(read(), read(CpapNight(evening.minusDays(1), usageMinutes = 0)))))
        assertEquals(List(4) { 0 }, listOf("cpap_nights", "cpap_events", "cpap_days", "cpap_minutes").map { store.counts(it).getValue(it) })
        assertEquals(null, store.cpapDetail(evening))
    }

    @Test
    fun `the hours of a clock that is off are told by the phone's, and kept as the CPAP has them`() {
        val late = 95
        fun Long.right() = this - late
        assertEquals(1, store.putCpapRead(listOf(read(ahead = late))))
        val shown = unscored.copy(
            breathing = unscored.breathing!!.map { it.copy(start = it.start?.right(), end = it.end?.right()) },
            machine = unscored.machine!!.map { it.copy(time = it.time.right()) },
        )
        assertEquals(listOf(shown), all())
        assertEquals(shown.mask, store.cpapBetween(at("08T22:00"), at("09T15:00")).mask)
        assertEquals(minutes.map { it.copy(time = it.time.right()) }, store.cpapMinutes(evening))
        assertEquals("nothing came different", 0, store.putCpapRead(listOf(read(ahead = late))))
        // myAir has the same hours of the same clock.
        assertEquals(1, store.putCpap(listOf(night)))
        assertEquals(listOf(shown.copy(score = 96, usageScore = 70, leakScore = 16, ahiScore = 5, maskScore = 4)), all())
        // It began at 22:58:25 by the phone's clock.
        assertEquals(0, store.countCpapRange(at("08T22:59"), at("08T23:30")))
        assertEquals(1, store.countCpapRange(at("08T22:58"), at("08T22:59")))
    }

    @Test
    fun `myAir only adds its score to a night that the CPAP told`() {
        store.putCpapRead(listOf(read()))
        val other = night.copy(ahi = 1.4, leak = 5.0, breathing = night.breathing!!.take(1))
        assertEquals(1, store.putCpap(listOf(other)))
        assertEquals(listOf(night), all())
        assertEquals("a score that changed", 1, store.putCpap(listOf(other.copy(score = 97, ahiScore = null))))
        assertEquals(listOf(night.copy(score = 97)), all())
        assertEquals(detail, store.cpapDetail(evening))
        assertEquals("the CPAP says the same again", 0, store.putCpapRead(listOf(read())))
        assertEquals(listOf(night.copy(score = 97)), all())
    }

    @Test
    fun `what the CPAP itself tells takes the place of what myAir told, and what it lost stays`() {
        store.putCpap(listOf(night))
        val listLost = unscored.copy(usageMinutes = 413, ahi = 1.4, breathing = null, apneaSeconds = null)
        assertEquals(1, store.putCpapRead(listOf(read(listLost))))
        assertEquals(listOf(night.copy(usageMinutes = 413, ahi = 1.4)), all())
    }

    /** A list of the events of half a night would look like all of them. */
    @Test
    fun `of two answers the one that saw more of the night tells it alone`() {
        val half = CpapNight(evening, usageMinutes = 180, ahi = 0.3, score = 40, breathing = night.breathing!!.take(1), machine = night.machine!!.take(1))
        val halfRead = read(half.copy(score = null), CpapDetail(obstructive = 0.3), minutes.take(1))

        store.putCpap(listOf(half))
        assertEquals("the CPAP saw all of it", 1, store.putCpapRead(listOf(read(unscored.copy(breathing = null)))))
        assertEquals(listOf(unscored.copy(breathing = null)), all())
        assertEquals("myAir has yet to hear of the rest", 0, store.putCpap(listOf(half)))
        assertEquals("an old answer", 0, store.putCpapRead(listOf(halfRead)))
        assertEquals(detail, store.cpapDetail(evening))

        store.forgetCpap()
        store.putCpapRead(listOf(halfRead))
        assertEquals("the CPAP was read in the middle of the night, and myAir saw all of it", 1, store.putCpap(listOf(night.copy(breathing = null))))
        assertEquals(listOf(night.copy(breathing = null)), all())
        assertEquals("what it added up of half a night is of no use", null, store.cpapDetail(evening))
        assertEquals(emptyList<CpapMinute>(), store.cpapMinutes(evening))
        assertEquals("so it has to be read again", emptyMap<LocalDate, Long>(), store.cpapReadTo())
        assertEquals(1, store.putCpapRead(listOf(read())))
        assertEquals(listOf(night), all())
    }

    @Test
    fun `how the CPAP was set comes back, each change once`() {
        val first = AirSenseSettings(
            at("01T12:00"), TherapyMode.AUTOSET, least = 6.0, greatest = 14.0, first = 4.0, relief = 2.0, reliefOnlyInRamp = false, ramp = 20, rampByItself = false,
            mask = MaskKind.NASAL, climateByItself = true, humidity = 4, tube = 27.0,
        )
        val then = AirSenseSettings(at("05T12:00"), null, null, null, null, null, null, null, null, null, null, null, null)
        assertEquals(emptyList<AirSenseSettings>(), store.cpapSettings())
        assertEquals(2, store.putCpapSettings(listOf(then, first)))
        assertEquals(listOf(first, then), store.cpapSettings())
        val before = store.changes.value
        assertEquals(0, store.putCpapSettings(listOf(first)))
        assertEquals(before, store.changes.value)
        val changed = then.copy(mode = TherapyMode.CPAP, least = 8.0, greatest = 8.0)
        assertEquals(1, store.putCpapSettings(listOf(first, changed)))
        assertEquals(listOf(first, changed), store.cpapSettings())
        assertEquals("the settings are no night", 0, store.forgetCpap())
        assertEquals(emptyList<AirSenseSettings>(), store.cpapSettings())
        assertTrue("and yet the pages have to know that they went", store.changes.value > before + 1)
    }

    // --- deleting ---

    @Test
    fun `a deleted night doesn't come back when myAir is read again, and the others stay`() {
        val summaryOnly = CpapNight(evening.minusDays(1), usageMinutes = 300)
        store.putCpap(listOf(night, summaryOnly))
        // The night began at 23:00 on the 8th.
        assertEquals(0, store.deleteCpapRange(at("08T23:01"), at("20T00:00")))
        assertEquals(0, store.deleteCpapRange(at("08T22:00"), at("08T22:59")))
        assertEquals(1, store.deleteCpapRange(at("08T22:00"), at("08T23:00")))
        assertEquals(0, store.putCpap(listOf(night)))
        assertEquals(listOf(summaryOnly), all())
        assertEquals("one that never said its hour goes with its evening", 1, store.deleteCpapRange(at("07T00:00"), at("07T23:59")))
        assertEquals(mapOf("cpap_nights" to 0, "cpap_events" to 0), store.counts("cpap_nights", "cpap_events"))
    }

    @Test
    fun `forgetting the CPAP leaves nothing of it, and another sign-in may bring it all again`() {
        store.putCpap(listOf(night))
        store.deleteCpapRange(0, Long.MAX_VALUE)
        store.putCpapRead(listOf(read(night.copy(evening = evening.minusDays(1)))))
        assertEquals(1, store.forgetCpap())
        assertEquals(List(5) { 0 }, listOf("cpap_nights", "cpap_events", "cpap_days", "cpap_minutes", "deleted_records").map { store.counts(it).getValue(it) })
        assertEquals(1, store.putCpap(listOf(night)))
    }

    @Test
    fun `deleting nights of sleep leaves the CPAP to its own deletion, and the other way round`() {
        store.putCpap(listOf(night))
        store.putSleep(HealthStore.Sleep(at("08T23:10"), at("09T05:50"), -10_800, 60, 300, 40, 0, null, null, null, false), emptyList(), "file")
        store.deleteSleepRange(at("08T23:10"), at("08T23:10"))
        assertEquals(1, all().size)
        store.deleteCpapRange(0, Long.MAX_VALUE)
        assertEquals(mapOf("sleep" to 0, "cpap_nights" to 0, "deleted_records" to 2), store.counts("sleep", "cpap_nights", "deleted_records"))
    }

    // --- an app installed before ---

    /** Closes the store and opens it again as an update from the schema before [version] finds it. */
    private fun updateFrom(version: Int, back: SQLiteDatabase.() -> Unit) {
        val path = store.writableDatabase.path
        store.close()
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.back()
            it.version = version
        }
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @Test
    fun `an app from before the CPAP was read by itself keeps the nights of myAir`() {
        store.putCpap(listOf(night))
        updateFrom(18) { before19() }
        assertEquals(HealthStore.SCHEMA_VERSION, store.readableDatabase.version)
        assertEquals(listOf(night), all())
        assertEquals(1, store.putCpapRead(listOf(read(ahead = 3))))
        assertEquals(minutes.size, store.cpapMinutes(evening).size)
    }

    @Test
    fun `an app from before the CPAP gets its tables and keeps all the rest`() {
        store.putSleep(HealthStore.Sleep(at("08T23:10"), at("09T05:50"), -10_800, 60, 300, 40, 0, null, null, null, false), emptyList(), "file")
        updateFrom(15) { before16() }
        assertEquals(1, store.sleeps(0, Long.MAX_VALUE).size)
        store.putCpap(listOf(night))
        assertEquals(listOf(night), all())
        assertEquals(HealthStore.SCHEMA_VERSION, store.readableDatabase.version)
    }
}

/** Takes away what schema 19 added. */
internal fun SQLiteDatabase.before19() = listOf("cpap_days", "cpap_minutes", "cpap_settings").forEach { execSQL("DROP TABLE $it") }

/** Takes away what schema 16 and the later ones added, as in a database that an earlier version wrote. */
internal fun SQLiteDatabase.before16() {
    before17()
    listOf("cpap_nights", "cpap_events").forEach { execSQL("DROP TABLE $it") }
}
