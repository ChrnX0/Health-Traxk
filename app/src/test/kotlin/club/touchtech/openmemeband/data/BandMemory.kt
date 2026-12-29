package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.protocol.activity.ActivityFile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentSkipListMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * What the band has measured, and the files it makes of it (docs/protocol/spec-activity-sync.md §4). Today's files are still
 * being written, so the app can fetch and acknowledge them as often as it likes and they are listed again; so is a night,
 * which a real Band 10 lists with the earlier files. A finished file is gone once the app says that it has it.
 */
class BandMemory {
    val minutes = ConcurrentSkipListMap<Long, BandMinute>()

    @Volatile
    var restingHr = 0

    /** Whether it was told to measure light and movement (docs/protocol/spec-light-movement.md). The minutes it adds meanwhile have both. */
    @Volatile
    var lightAndMovement = false

    /** Bit i: stood in hour i of today. */
    @Volatile
    var standing = 0

    /** The night or nap being written; the pieces of one night share a file. */
    @Volatile
    var sleep = listOf<BandSleep>()

    /** What it felt all through that night, 0 for nothing. */
    @Volatile
    var sleepPulse = 54

    /** What it noticed by itself. */
    val kept = CopyOnWriteArrayList<BandOccurrence>()

    /** Files as another band made them. They are handed over as they are. */
    val more = CopyOnWriteArrayList<ActivityFile>()
    private val workouts = CopyOnWriteArrayList<BandWorkout>()
    private val delivered = mutableSetOf<String>()

    private fun today() = LocalDate.now(ZoneId.systemDefault())
    private fun day(time: Long) = Instant.ofEpochSecond(time).atZone(ZoneId.systemDefault()).toLocalDate()

    fun on(day: LocalDate): Map<Long, BandMinute> = minutes.filterKeys { day(it) == day }

    /**
     * Adds to the minute of [time] (seconds). What isn't counted, such as the heart rate, takes the newest value. The band sees the light
     * and the movement of [seen] only while it has to measure them.
     */
    fun add(time: Long, seen: BandMinute) {
        val more = if (lightAndMovement) seen else seen.copy(light = 0, movement = 0)
        val at = time / 60 * 60
        val old = minutes[at] ?: BandMinute()
        minutes[at] = BandMinute(
            old.steps + more.steps, old.kcal + more.kcal, old.meters + more.meters, more.heartRate.takeIf { it > 0 } ?: old.heartRate,
            more.spo2.takeIf { it > 0 } ?: old.spo2, more.stress.takeIf { it > 0 } ?: old.stress, more.energy.takeIf { it > 0 } ?: old.energy,
            more.light.takeIf { it > 0 } ?: old.light, more.movement.takeIf { it > 0 } ?: old.movement,
        )
    }

    /** Its files are complete, and listed from here on. */
    fun finish(workout: BandWorkout) {
        workouts += workout
    }

    private fun filesOf(day: LocalDate): List<ActivityFile> {
        val measured = on(day)
        val daily = if (measured.isEmpty()) emptyList() else listOf(BandFiles.details(measured), BandFiles.summary(day, measured, restingHr, if (day == today()) standing else 0))
        return daily + kept.filter { day(it.start) == day }.groupBy { it.kind }.values.map { BandFiles.occurrences(day, it) }
    }

    fun listed(today: Boolean): List<ActivityFile> {
        val ran = workouts.filter { (day(it.start) == today()) == today }.flatMap(BandFiles::workout)
        val files = if (today) filesOf(today()) else (minutes.keys + kept.map { it.start }).map(::day).distinct().filter { it < today() }.flatMap(::filesOf)
        val night = if (today) emptyList() else listOfNotNull(night())
        val others = more.filter { (day(it.id.timestamp) == today()) == today }
        return (files + ran + night + others).filterNot { it.id.key() in delivered }
    }

    /** The file of [sleep]. */
    fun night(): ActivityFile? = if (sleep.isEmpty()) null else BandFiles.sleep(sleep, sleepPulse)

    fun file(id: ByteArray): ActivityFile? = (listed(true) + listed(false)).firstOrNull { it.id.toBytes().contentEquals(id) }

    fun acknowledged(id: ByteArray) {
        val file = file(id) ?: return
        val growing = file.id.type == 0 && (file.id.subtype == 8 || day(file.id.timestamp) == today())
        if (!growing) delivered += file.id.key()
    }

    /** The last file that the phone asked for, until it says that it has it. */
    private var asked: String? = null

    fun asked(id: ByteArray): ActivityFile? = file(id)?.also { asked = it.id.key() }

    /**
     * Right after today's details are acknowledged, a real Band 10 has sent them once more without being asked. With its maker's app nothing
     * more came once a file that had come like that was acknowledged as well.
     */
    fun unasked(id: ByteArray): ActivityFile? {
        val again = file(id)?.takeIf { it.id.key() == asked && it.id.type == 0 && it.id.subtype == 0 && it.id.detailType == 0 && day(it.id.timestamp) == today() }
        asked = null
        return again
    }
}
