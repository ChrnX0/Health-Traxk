package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.database.Cursor
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.HeartRates

// Reading and writing nullable columns and raw files, shared by the HealthStore files.

internal fun ContentValues.putOrNull(key: String, value: Int?) = if (value == null) putNull(key) else put(key, value)

internal fun ContentValues.putOrNull(key: String, value: Long?) = if (value == null) putNull(key) else put(key, value)

internal fun Cursor.int(i: Int): Int? = if (isNull(i)) null else getInt(i)

internal fun Cursor.long(i: Int): Long? = if (isNull(i)) null else getLong(i)

internal fun Cursor.dbl(i: Int): Double? = if (isNull(i)) null else getDouble(i)

/** The raw file whose `bytes` are column [i] and whose `band` is the one after it. */
internal fun Cursor.activityFile(i: Int = 0): ActivityFile = ActivityFile.parse(getBlob(i), getInt(i + 1))

internal inline fun <T> Cursor.map(read: (Cursor) -> T): List<T> {
    val out = ArrayList<T>(count.coerceAtLeast(0))
    while (moveToNext()) out += read(this)
    return out
}

/** Rows of a moment and a heart rate, oldest first. */
internal fun Cursor.heartRates(): HeartRates {
    val times = LongArray(count)
    val bpm = IntArray(times.size)
    while (moveToNext()) {
        times[position] = getLong(0)
        bpm[position] = getInt(1)
    }
    return HeartRates(times, bpm)
}
