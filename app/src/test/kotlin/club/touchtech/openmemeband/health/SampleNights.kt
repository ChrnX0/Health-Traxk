package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandMotion
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.NightMotion
import java.time.Instant
import java.time.ZoneId

/** What the file of a quiet night leaves in the store: a movement an hour, and [rate] breaths a minute, clear in three quarters of it. */
internal fun HealthStore.putBreaths(start: Long, end: Long, tz: Int, rate: Double, file: String = "f") {
    val seconds = (end - start).toInt()
    putMotion(HealthStore.Motion(start, end, tz, NightMotion(seconds, seconds / 900, seconds / 3_600, 3_600)), file)
    putBreathing(HealthStore.Breathing(start, end, tz, rate, rate - 1.5, rate + 1.5, windows = seconds / 300, used = seconds / 400), file)
}

/**
 * An all-day sleep file: asleep for [minutes] from [start], with a movement of two seconds at each of [moves], in seconds after it, and
 * with the beats of someone who [breaths] times a minute, if any, and whose breathing stops each so many seconds, [pauses]. Without [breaths] at some
 * second, null, the band found no beat then.
 */
internal fun nightFile(
    start: Long,
    minutes: Int = 240,
    moves: List<Int> = emptyList(),
    pauses: ((Long) -> Double)? = null,
    breaths: ((Long) -> Double?)? = null,
): ActivityFile =
    BandFiles.sleep(listOf(BandSleep(start, listOf(1 to minutes))), motion = BandMotion(moves.map { start + it..start + it + 1 }), pauses = pauses, breaths = breaths)

/**
 * Keeps [sleeps] as the night that the [band] sent, its file too, with the beats of a breathing that stops each so many seconds, [pauses], if any, and with
 * the hours of the phone: a file only knows time zones by the quarter of an hour, and a test moves the phone's by the minute.
 */
internal fun HealthStore.putNight(band: Int, vararg sleeps: BandSleep, pauses: ((Long) -> Double)? = null) {
    val sent = BandFiles.sleep(sleeps.toList(), pauses = pauses)
    val file = ActivityFile(sent.id, sent.raw, band)
    putRaw(file)
    HealthIngest(this).ingest(file)
    val offset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(sleeps.first().start)).totalSeconds
    writableDatabase.execSQL("UPDATE sleep SET tz = ? WHERE file = ?", arrayOf<Any>(offset, file.key))
}
