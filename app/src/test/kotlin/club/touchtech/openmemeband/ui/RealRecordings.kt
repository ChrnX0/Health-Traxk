package club.touchtech.openmemeband.ui

import android.content.Intent
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.RecordingSyncer
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.recording
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.StudyFile
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.zip.ZipFile
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf

/** The real app with nights the band recorded, all made up: asleep at 23:40 and awake at 07:30 unless a test says otherwise. */
abstract class RealRecordings : RealApp() {
    protected val here: ZoneId = ZoneId.systemDefault()

    protected val band by lazy { SimulatedBand(app) }

    /** [time] of the night that ended [ago] days ago; before the hour it [end]ed at, it is of that same day. */
    protected fun at(time: String, ago: Int, end: String, zone: ZoneId = here): Long {
        val hour = LocalTime.parse(time)
        return LocalDate.now().minusDays(if (hour > LocalTime.parse(end)) ago + 1L else ago.toLong()).atTime(hour).atZone(zone).toEpochSecond()
    }

    private fun offset(zone: ZoneId, seconds: Long) = zone.rules.getOffset(Instant.ofEpochSecond(seconds)).totalSeconds

    /** The recording of the night that ended [ago] days ago is on the phone. The rest is what [recording] takes. */
    protected fun kept(
        ago: Int,
        asleep: String = "23:40",
        awake: String = "07:30",
        zone: ZoneId = here,
        finished: Boolean = true,
        blocks: Int = 1,
        seen: List<Int> = listOf(600, 600, 600),
        cut: Int? = null,
    ): StudyFile {
        val start = at(asleep, ago, awake, zone) - 600
        val woke = at(awake, ago, awake, zone)
        return recording(start, finished, woke, blocks, seen = seen, cut = cut, quarterHours = offset(zone, start) / 900).also { RecordingStore.keep(app, it, woke) }
    }

    /** The band's sleep of the same night. */
    protected fun slept(ago: Int, asleep: String = "23:40", awake: String = "07:30", zone: ZoneId = here) {
        val start = at(asleep, ago, awake, zone)
        val end = at(awake, ago, awake, zone)
        val store = app.features.health.store
        store.putSleep(
            HealthStore.Sleep(start, end, offset(zone, end), 0, ((end - start) / 60).toInt(), 0, 0, null, 55, 96, false),
            listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "night$start",
        )
        store.notifyChanged()
    }

    /** The sync that every connection begins with, on a band that records, would tell its own end over what a test puts there. */
    protected fun firstSync() {
        assertTrue("no first sync: ${band.commands}", await { "8/72" in band.commands && !app.features.health.syncer.status.value.running })
    }

    /** What the last sync says of the recordings. */
    protected fun coming(state: RecordingSyncer.State) {
        val flow = RecordingSyncer::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(app.features.health.recordings)
        @Suppress("UNCHECKED_CAST")
        (flow as MutableStateFlow<RecordingSyncer.State>).value = state
        settle(300)
    }

    /** The recordings on the phone, newest first. */
    protected fun nights(): List<String> = RecordingStore.list(app).map { it.key }

    /** The name a night has at the top of a page or on a row. */
    protected fun nightNames(): List<String> = texts().filter { it.startsWith("Noite de ") || it.startsWith("Sono de ") }

    /** The folders of the ZIP that was handed to Android to be shared. Before that it may still be half written. */
    protected fun shared(): List<String> {
        var file: File? = null
        assertTrue("nothing was shared: ${texts()}", await {
            val chooser = generateSequence { shadowOf(app).nextStartedActivity }.firstOrNull { it.action == Intent.ACTION_CHOOSER }
            val name = chooser?.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.getStringExtra(Intent.EXTRA_SUBJECT)
            file = name?.let { File(app.cacheDir, "shared/$it") }
            file != null
        })
        return ZipFile(file).use { zip -> zip.entries().asSequence().map { it.name }.filter { it.endsWith("/recording.bin") }.map { it.substringBefore('/') }.toList() }
    }
}
