package club.touchtech.openmemeband.ui

import android.content.Context
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.formatMinutes
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One phone and two bands: the one on the wrist, and another that lies on a desk or takes the place of the first. Both have a file for the
 * same day, and each knows only what it saw.
 */
class TwoBandsTest : RealUse() {
    private val spare by lazy { SimulatedBand(app, "AA:BB:CC:DD:EE:02") }
    private val sync get() = app.features.health.syncer.status.value

    private fun at(day: LocalDate, hour: Int) = day.atTime(hour, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** A walk from [hour] on: 80 steps, 4 kcal and 60 m in each of its [minutes]. */
    private fun SimulatedBand.walked(day: LocalDate, hour: Int, minutes: Int) =
        repeat(minutes) { memory.add(at(day, hour) + 60L * it, BandMinute(steps = 80, kcal = 4, meters = 60, heartRate = 110)) }

    /** A whole day on the desk: nothing in its minutes but the steps of being picked up once. */
    private fun SimulatedBand.lay(day: LocalDate) {
        for (minute in at(day, 0) until at(day.plusDays(1), 0) step 60) memory.add(minute, BandMinute())
        memory.add(at(day, 15), BandMinute(steps = 12))
    }

    private fun read(since: Long?) = assertTrue("never read: $sync", await { runServices(); !sync.running && sync.lastSyncMillis != since })

    /** The phone is paired with this band in the place of [other], and reads what it has. */
    private fun SimulatedBand.takesOver(other: SimulatedBand) {
        val before = sync.lastSyncMillis
        other.carryAway()
        turnOn()
        read(before)
    }

    /** What the page of the steps says of [day]. */
    private fun assertDay(day: LocalDate, steps: String, km: String, kcal: String) {
        go(Route.MetricDetail(Metric.STEPS, day))
        listOf("$steps de 8.000 passos", "$km km", "$kcal kcal").forEach(::assertSees)
        back()
    }

    @Test
    fun `a band that lay on the desk takes nothing from a day of the one on the wrist`() {
        val yesterday = LocalDate.now().minusDays(1)
        band.walked(yesterday, 10, minutes = 100)
        use()
        read(null)
        assertDay(yesterday, "8.000", "6,0", "400")
        spare.lay(yesterday)
        spare.takesOver(band)
        assertDay(yesterday, "8.012", "6,0", "400")
    }

    @Test
    fun `a day that began with one band and went on with another has what both counted`() {
        atHour(20)
        val today = LocalDate.now()
        band.walked(today, 10, minutes = 25)
        band.counters = Counters(steps = 2_000, kcal = 100, heartRate = 88, standingHours = 1)
        use()
        read(null)
        assertDay(today, "2.000", "1,5", "100")
        spare.walked(today, 14, minutes = 75)
        spare.counters = Counters(steps = 6_050, kcal = 302, heartRate = 88, standingHours = 2)
        spare.takesOver(band)
        // The 50 it has counted since its last file.
        assertDay(today, "8.050", "6,0", "400")
        band.walked(today, 18, minutes = 10)
        band.counters = Counters(steps = 2_810, kcal = 140, heartRate = 88, standingHours = 3)
        band.takesOver(spare)
        assertDay(today, "8.810", "6,6", "440")
    }

    @Test
    fun `a night that the band on the desk made up doesn't take the place of the one slept`() {
        atHour(8)
        val now = System.currentTimeMillis() / 1000
        fun assertSlept(minutes: Int) {
            go(Route.Sleep())
            assertSees(formatMinutes(minutes).replace('\u00a0', ' '))
            back()
        }
        band.memory.sleep = listOf(BandSleep(now - 8 * 3600, listOf(1 to 60, 2 to 90, 1 to 120, 3 to 60, 0 to 5, 1 to 115)))
        use()
        read(null)
        assertSlept(7 * 60 + 25)
        spare.memory.sleep = listOf(BandSleep(now - 9 * 3600, listOf(1 to 530)))
        spare.memory.sleepPulse = 0
        spare.takesOver(band)
        assertSlept(7 * 60 + 25)
    }

    /** The database as the version before left it, which took every band for the same one. */
    private fun asBefore(vararg sql: String) = (sql.toList() + "DELETE FROM bands" + "DELETE FROM band_summaries" + "UPDATE raw_files SET band = 1")
        .forEach(app.features.health.store.writableDatabase::execSQL)

    @Test
    fun `what was stored before an update is of the band that is paired, not of the first one to come`() {
        atHour(20)
        val today = LocalDate.now()
        band.walked(today, 10, minutes = 25)
        use()
        read(null)
        asBefore()
        // It runs flat, and only the other one is there after the update.
        band.carryAway()
        closedByAndroid()
        settle(1_000)
        spare.walked(today, 14, minutes = 75)
        spare.counters = Counters(steps = 6_000, kcal = 300, heartRate = 88, standingHours = 2)
        spare.turnOn()
        open()
        connected()
        read(null)
        assertDay(today, "8.000", "6,0", "400")
    }

    /** Yesterday as the version before left it: the zeros of the band on the desk over the walk of the one on the wrist. */
    private fun lostDay(): LocalDate {
        val yesterday = LocalDate.now().minusDays(1)
        band.walked(yesterday, 10, minutes = 100)
        use()
        read(null)
        spare.lay(yesterday)
        spare.takesOver(band)
        asBefore(
            "UPDATE minutes SET steps = 0, distance = 0, active_kcal = 0 WHERE ts != ${at(yesterday, 15)}",
            "UPDATE summaries SET band = 1, steps = 8012, steps_offset = 8000, steps_band = 12, active_kcal = 400, kcal_offset = 400, kcal_band = 0",
        )
        app.getSharedPreferences("activity_sync", Context.MODE_PRIVATE).edit().remove("minutes_recovered").commit()
        assertDay(yesterday, "12", "0,0", "0")
        return yesterday
    }

    @Test
    fun `a day that the version before had lost is back after the update`() {
        val yesterday = lostDay()
        closedByAndroid()
        open()
        assertDay(yesterday, "8.012", "6,0", "400")
    }

    @Test
    fun `a lost day found while its page is open shows on it`() {
        val yesterday = lostDay()
        go(Route.MetricDetail(Metric.STEPS, yesterday))
        assertSees("12 de 8.000 passos")
        // What the app does as it opens. Months of files take longer to read again than a page to open.
        app.features.health.syncer.recoverMinutesOnce()
        assertSees("8.012 de 8.000 passos")
    }
}
