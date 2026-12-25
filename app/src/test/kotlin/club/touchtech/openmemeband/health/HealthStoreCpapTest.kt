package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.CpapStretch
import club.touchtech.openmemeband.protocol.cpap.CpapSummary
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.protocol.cpap.MaskSpan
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
        store.putCpap(listOf(night.copy(evening = evening.minusDays(1))))
        assertEquals(1, store.forgetCpap())
        assertEquals(emptyList<CpapNight>(), all())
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

    @Test
    fun `an app from before the CPAP gets its tables and keeps all the rest`() {
        store.putSleep(HealthStore.Sleep(at("08T23:10"), at("09T05:50"), -10_800, 60, 300, 40, 0, null, null, null, false), emptyList(), "file")
        val path = store.writableDatabase.path
        store.close()
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.before16()
            it.version = 15
        }
        store = HealthStore(RuntimeEnvironment.getApplication())
        assertEquals(1, store.sleeps(0, Long.MAX_VALUE).size)
        store.putCpap(listOf(night))
        assertEquals(listOf(night), all())
        assertEquals(HealthStore.SCHEMA_VERSION, store.readableDatabase.version)
    }
}

/** Takes away what schema 16 and the later ones added, as in a database that an earlier version wrote. */
internal fun SQLiteDatabase.before16() {
    before17()
    listOf("cpap_nights", "cpap_events").forEach { execSQL("DROP TABLE $it") }
}
