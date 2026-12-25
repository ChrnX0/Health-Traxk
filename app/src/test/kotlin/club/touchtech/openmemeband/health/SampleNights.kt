package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandMotion
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.NightBreathing
import club.touchtech.openmemeband.protocol.activity.NightMotion
import java.time.Instant
import java.time.ZoneId

/** What the file of a quiet night leaves in the store: a movement an hour, and [average] breaths a minute counted all through it. */
internal fun HealthStore.putBreaths(start: Long, end: Long, tz: Int, average: Double, file: String = "f") {
    val seconds = (end - start).toInt()
    putMotion(
        HealthStore.Motion(start, end, tz, NightMotion(seconds, seconds / 900, seconds / 3_600, 3_600), NightBreathing(average, average.toInt() - 2, average.toInt() + 2, seconds)),
        file,
    )
}

/** What versions before schema 12 kept of a night's breathing: every reading worth the same, however short the stillness it was taken in. */
internal fun HealthStore.putOldBreathing(start: Long, end: Long, average: Double, file: String) =
    writableDatabase.execSQL("INSERT INTO breathing VALUES (?, ?, 0, ?, 9, 27, 60, ?)", arrayOf<Any>(start, end, average, file))

/** An all-day sleep file: asleep for [minutes] from [start], with a movement of two seconds at each of [moves], in seconds after it. */
internal fun nightFile(start: Long, minutes: Int = 240, moves: List<Int>, breaths: (LongRange) -> Int = { 14 }): ActivityFile =
    BandFiles.sleep(listOf(BandSleep(start, listOf(1 to minutes))), motion = BandMotion(moves.map { start + it..start + it + 1 }, breaths))

/** Keeps [sleeps] as the night that the [band] sent, its file too, with the hours of the phone: a file only knows time zones by the quarter of an hour, and a test moves the phone's by the minute. */
internal fun HealthStore.putNight(band: Int, vararg sleeps: BandSleep) {
    val sent = BandFiles.sleep(sleeps.toList())
    val file = ActivityFile(sent.id, sent.raw, band)
    putRaw(file)
    HealthIngest(this).ingest(file)
    val offset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(sleeps.first().start)).totalSeconds
    writableDatabase.execSQL("UPDATE sleep SET tz = ? WHERE file = ?", arrayOf<Any>(offset, file.key))
}
