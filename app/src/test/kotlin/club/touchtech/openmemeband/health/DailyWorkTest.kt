package club.touchtech.openmemeband.health

import android.content.Context
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.WorkInfo
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Work that belongs to an hour of the day keeps that hour. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class DailyWorkTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val seven = LocalTime.of(7, 0)

    @Before
    fun start() {
        val here = Executors.newSingleThreadExecutor()
        if (!WorkManager.isInitialized()) WorkManager.initialize(context, Configuration.Builder().setExecutor(here).setTaskExecutor(here).build())
        WorkManager.getInstance(context).cancelAllWork().result.get()
    }

    private fun next(): Long = WorkManager.getInstance(context).getWorkInfosForUniqueWork("w").get().single { it.state == WorkInfo.State.ENQUEUED }.nextScheduleTimeMillis

    private fun schedule(change: DailyWork.Change, now: ZonedDateTime = ZonedDateTime.now()) =
        DailyWork.schedule(context, "w", SleepBriefingWorker::class.java, seven, change, now)?.result?.get()

    private fun sevenIn(now: ZonedDateTime) = now.toLocalDate().atTime(seven).atZone(now.zone).let { if (it.isAfter(now)) it else it.plusDays(1) }.toInstant().toEpochMilli()

    @Test
    fun `after a trip it is seven o'clock there`() {
        val home = ZonedDateTime.now(ZoneId.of("America/Sao_Paulo"))
        val away = home.withZoneSameInstant(ZoneId.of("Asia/Tokyo"))
        schedule(DailyWork.Change.KEEP, home)
        assertEquals(sevenIn(home).toDouble(), next().toDouble(), 60_000.0)
        schedule(DailyWork.Change.KEEP, away)
        assertEquals("an app start changes nothing", sevenIn(home).toDouble(), next().toDouble(), 60_000.0)
        schedule(DailyWork.Change.CLOCK, away)
        assertEquals(sevenIn(away), next())
    }

    @Test
    fun `it can be moved before it exists`() {
        val now = ZonedDateTime.now()
        schedule(DailyWork.Change.MOVE, now)
        assertEquals(sevenIn(now), next())
    }

    @Test
    fun `a clock set by a second doesn't skip the run that is due`() {
        // Due an hour ago, and the phone slept through it.
        val before = ZonedDateTime.now().minusHours(2)
        val time = before.plusHours(1).toLocalTime()
        DailyWork.schedule(context, "w", SleepBriefingWorker::class.java, time, DailyWork.Change.MOVE, before)?.result?.get()
        val due = next()
        DailyWork.schedule(context, "w", SleepBriefingWorker::class.java, time, DailyWork.Change.CLOCK)?.result?.get()
        assertEquals(due, next())
    }
}
