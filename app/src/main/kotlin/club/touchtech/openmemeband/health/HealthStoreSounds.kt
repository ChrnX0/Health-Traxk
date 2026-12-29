package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.sound.HeardMinute
import club.touchtech.openmemeband.protocol.sound.SoundNight
import kotlin.math.roundToInt

// What the phone's microphone heard on the nights the person asked it to listen: for each minute, the kinds of sound and when. Nothing of the
// sound itself is kept, here or anywhere. One subject of [HealthStore], which holds the database itself.

/** Why the app stopped listening. The [code] is what is kept, so it never changes. */
enum class ListeningEnd(val code: Int) {
    /** Nobody said: it is still listening, or Android closed the app or the phone went off. */
    CUT(0),

    /** The person asked. */
    ASKED(1),

    /** It had listened for as long as it ever does. */
    LONG(2),

    /** The battery was running out. */
    BATTERY(3),

    /** The microphone gave no more sound. */
    MICROPHONE(4),

    /** The person was up: the phone was in use for a while, or the band said they were awake. */
    UP(5),
    ;

    companion object {
        fun of(code: Int): ListeningEnd = entries.firstOrNull { it.code == code } ?: CUT
    }
}

/**
 * A time of listening from [start] to the end of the last minute told, both Unix seconds, where the clocks were [tz] seconds ahead of UTC. [network] is
 * which version of the app's network told the sounds. Any sound at all came for [heard] seconds, [snored] of them of snoring, with [coughs] coughs in
 * them: as [SoundNight] makes it of the minutes, and kept, for a list of years of nights to need no more than this.
 */
data class Listening(
    val start: Long,
    val end: Long,
    val tz: Int,
    val network: Int,
    val ended: ListeningEnd,
    val heard: Int,
    val snored: Int,
    val coughs: Int,
)

private const val NIGHT = "start, end_ts, tz, network, ended, heard, snored, coughs"
private const val MINUTE = "at, quiet, heard, sounds"

/**
 * Keeps what was heard in [minutes] of the listening that began at [start], which counts as cut short until [endListening] says otherwise. Deleted while it
 * goes on, it is there again with what is heard from then on. The screens aren't told: this happens every minute of a night, and each time all of them
 * would work out everything again. [endListening] tells them.
 */
internal fun HealthStore.putHeard(start: Long, tz: Int, network: Int, minutes: List<HeardMinute>) = tx { db ->
    for (minute in minutes) {
        // The clock of the phone may go back. What was heard first stays.
        db.execSQL(
            "INSERT OR IGNORE INTO sound_minutes (night, $MINUTE) VALUES (?, ?, ?, ?, ?)",
            arrayOf<Any?>(start, minute.at, minute.quiet, minute.heard, minute.packed()),
        )
    }
    val all = minutes(db, start)
    val night = SoundNight(all)
    db.execSQL(
        "INSERT OR REPLACE INTO sound_nights ($NIGHT) VALUES (?, ?, ?, ?, ${ListeningEnd.CUT.code}, ?, ?, ?)",
        arrayOf<Any>(start, all.maxOf { it.at } + HeardMinute.SECONDS, tz, network, seconds(night.heard), seconds(night.snored), night.coughs.size),
    )
}

private fun seconds(ms: Long) = (ms / 1000.0).roundToInt()

/** Keeps why the listening that began at [start] was over. One that was over before anything was told left nothing. */
internal fun HealthStore.endListening(start: Long, why: ListeningEnd) {
    tx { db -> db.execSQL("UPDATE sound_nights SET ended = ? WHERE start = ?", arrayOf<Any>(why.code, start)) }
    notifyChanged()
}

/** Every time of listening, the newest first. */
internal fun HealthStore.listenings(): List<Listening> = listenings(readableDatabase, "1")

/** The times of listening that touch [from] to [to], Unix seconds, the newest first. */
internal fun HealthStore.listeningsIn(from: Long, to: Long): List<Listening> = listenings(readableDatabase, "end_ts > ? AND start < ?", from, to)

private fun listenings(db: SQLiteDatabase, where: String, vararg args: Long): List<Listening> =
    db.rawQuery("SELECT $NIGHT FROM sound_nights WHERE $where ORDER BY start DESC", args.map { it.toString() }.toTypedArray()).use { c ->
        c.map { Listening(it.getLong(0), it.getLong(1), it.getInt(2), it.getInt(3), ListeningEnd.of(it.getInt(4)), it.getInt(5), it.getInt(6), it.getInt(7)) }
    }

/** What was heard in the listening that began at [start], the oldest minute first. */
internal fun HealthStore.minutesHeard(start: Long): List<HeardMinute> = minutes(readableDatabase, start)

private fun minutes(db: SQLiteDatabase, start: Long): List<HeardMinute> =
    db.rawQuery("SELECT $MINUTE FROM sound_minutes WHERE night = ? ORDER BY at", arrayOf(start.toString()))
        .use { c -> c.map { HeardMinute(it.getLong(0), it.int(1), it.getInt(2), HeardMinute.sounds(it.getString(3))) } }

/** How many times of listening [deleteSoundRange] would delete. */
internal fun HealthStore.countSoundRange(from: Long, to: Long): Int = listenings(readableDatabase, "start BETWEEN ? AND ?", from, to).size

/** Deletes the times of listening that began from [from] to [to], Unix seconds, with all that was heard in them. */
internal fun HealthStore.deleteSoundRange(from: Long, to: Long): Int {
    val range = arrayOf(from.toString(), to.toString())
    var deleted = 0
    tx { db ->
        db.delete("sound_minutes", "night BETWEEN ? AND ?", range)
        deleted = db.delete("sound_nights", "start BETWEEN ? AND ?", range)
    }
    if (deleted > 0) notifyChanged()
    return deleted
}
