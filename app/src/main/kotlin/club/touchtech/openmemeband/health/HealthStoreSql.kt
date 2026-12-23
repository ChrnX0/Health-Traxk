package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.database.Cursor

// Reading and writing nullable columns, shared by the HealthStore files.

internal fun ContentValues.putOrNull(key: String, value: Int?) = if (value == null) putNull(key) else put(key, value)

internal fun ContentValues.putOrNull(key: String, value: Long?) = if (value == null) putNull(key) else put(key, value)

internal fun Cursor.int(i: Int): Int? = if (isNull(i)) null else getInt(i)

internal fun Cursor.long(i: Int): Long? = if (isNull(i)) null else getLong(i)

internal fun Cursor.dbl(i: Int): Double? = if (isNull(i)) null else getDouble(i)

internal inline fun <T> Cursor.map(read: (Cursor) -> T): List<T> {
    val out = ArrayList<T>(count.coerceAtLeast(0))
    while (moveToNext()) out += read(this)
    return out
}
