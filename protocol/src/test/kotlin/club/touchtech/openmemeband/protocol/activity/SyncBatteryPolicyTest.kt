package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncBatteryPolicyTest {
    private fun id(ts: Long, type: Int = 0, subtype: Int = 0, detailType: Int = 0, version: Int = 1): ActivityFileId =
        ActivityFileId(timestamp = ts, zoneQuarterHours = -12, version = version, type = type, subtype = subtype, detailType = detailType)

    private val oldDaily = id(1_000L, type = 0, subtype = 0, detailType = 0)
    private val oldWorkoutSummary = id(1_200L, type = 1, subtype = 1, detailType = 1)
    private val oldWorkoutGps = id(1_200L, type = 1, subtype = 1, detailType = 2)
    private val oldSleepStages = id(1_100L, type = 0, subtype = 3, detailType = 0)
    private val oldSleepDetails = id(1_150L, type = 0, subtype = 8, detailType = 0)
    private val todayDaily = id(2_000L, type = 0, subtype = 0, detailType = 0)
    private val todaySummary = id(2_000L, type = 0, subtype = 0, detailType = 1)
    private val todaySleep = id(2_100L, type = 0, subtype = 3, detailType = 0)

    @Test
    fun `disabled policy returns all pending files in default order`() {
        val decision = SyncBatteryPolicy.plan(
            enabled = false,
            bandBatteryPercent = 10,
            phoneBatteryPercent = 10,
            currentIds = setOf(todayDaily),
            earlierIds = setOf(oldDaily, oldSleepStages),
        )

        assertFalse(decision.active)
        assertEquals(SyncBatteryPolicy.Reason.NONE, decision.reason)
        assertEquals(listOf(oldDaily, oldSleepStages, todayDaily), decision.selected)
        assertTrue(decision.deferred.isEmpty())
    }

    @Test
    fun `battery above threshold returns all files without deferring`() {
        val decision = SyncBatteryPolicy.plan(
            enabled = true,
            bandBatteryPercent = 21,
            phoneBatteryPercent = 65,
            currentIds = setOf(todayDaily),
            earlierIds = setOf(oldDaily, oldWorkoutSummary),
        )

        assertFalse(decision.active)
        assertEquals(SyncBatteryPolicy.Reason.NONE, decision.reason)
        assertEquals(listOf(oldDaily, oldWorkoutSummary, todayDaily), decision.selected)
        assertTrue(decision.deferred.isEmpty())
    }

    @Test
    fun `low band battery prioritizes sleep then current and defers older non-sleep files`() {
        val decision = SyncBatteryPolicy.plan(
            enabled = true,
            bandBatteryPercent = 20,
            phoneBatteryPercent = 80,
            currentIds = setOf(todayDaily, todaySummary, todaySleep),
            earlierIds = setOf(oldDaily, oldWorkoutSummary, oldWorkoutGps, oldSleepStages, oldSleepDetails),
        )

        assertTrue(decision.active)
        assertEquals(SyncBatteryPolicy.Reason.BAND_LOW_BATTERY, decision.reason)
        assertEquals(
            listOf(todaySleep, oldSleepDetails, oldSleepStages, todaySummary, todayDaily),
            decision.selected,
        )
        assertEquals(listOf(oldDaily, oldWorkoutSummary, oldWorkoutGps), decision.deferred)
    }

    @Test
    fun `phone low battery and both low battery report accurate reasons`() {
        val phoneLow = SyncBatteryPolicy.plan(
            enabled = true,
            bandBatteryPercent = 75,
            phoneBatteryPercent = 15,
            currentIds = setOf(todayDaily),
            earlierIds = setOf(oldDaily),
        )
        assertTrue(phoneLow.active)
        assertEquals(SyncBatteryPolicy.Reason.PHONE_LOW_BATTERY, phoneLow.reason)
        assertEquals(listOf(oldDaily), phoneLow.deferred)

        val bothLow = SyncBatteryPolicy.plan(
            enabled = true,
            bandBatteryPercent = 12,
            phoneBatteryPercent = 10,
            currentIds = setOf(todayDaily),
            earlierIds = setOf(oldDaily),
        )
        assertTrue(bothLow.active)
        assertEquals(SyncBatteryPolicy.Reason.BOTH_LOW_BATTERY, bothLow.reason)
    }

    @Test
    fun `invalid battery values are treated as null`() {
        val decision = SyncBatteryPolicy.plan(
            enabled = true,
            bandBatteryPercent = -1,
            phoneBatteryPercent = Int.MIN_VALUE,
            currentIds = setOf(todayDaily),
            earlierIds = setOf(oldDaily),
        )
        assertFalse(decision.active)
        assertNull(decision.bandBatteryPercent)
        assertNull(decision.phoneBatteryPercent)

        val overHundred = SyncBatteryPolicy.plan(
            enabled = true,
            bandBatteryPercent = 105,
            phoneBatteryPercent = 50,
            currentIds = setOf(todayDaily),
            earlierIds = setOf(oldDaily),
        )
        assertFalse(overHundred.active)
        assertNull(overHundred.bandBatteryPercent)
        assertEquals(50, overHundred.phoneBatteryPercent)
    }

    @Test
    fun `reusable earlier files are excluded from both selected and deferred`() {
        val decision = SyncBatteryPolicy.plan(
            enabled = true,
            bandBatteryPercent = 15,
            phoneBatteryPercent = 80,
            currentIds = setOf(todayDaily),
            earlierIds = setOf(oldDaily, oldSleepStages, oldWorkoutSummary),
            reusableEarlierIds = setOf(oldDaily, oldSleepStages),
        )

        assertTrue(decision.active)
        assertEquals(listOf(todayDaily), decision.selected)
        assertEquals(listOf(oldWorkoutSummary), decision.deferred)
    }
}
