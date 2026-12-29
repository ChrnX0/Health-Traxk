package club.touchtech.openmemeband.health

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.RandomAccessFile

/**
 * A SQLite file as its layout is described (https://www.sqlite.org/fileformat2.html), for a test that damages a page of it and has to know what
 * was there. It goes down from the first page of a table, unlike the app's own reader, and only works with a file that is whole.
 */
internal class LaidOut(private val file: File) {
    /** The file of [store], which is closed for it. The app's own store is one for all tests, and so is where its file lies. */
    constructor(store: HealthStore) : this(File(store.readableDatabase.path).also { store.close() })

    val size = RandomAccessFile(file, "r").use { it.seek(16); it.readUnsignedShort() }.let { if (it == 1) 65_536 else it }
    val pages = (file.length() / size).toInt()

    /** The pages that hold rows of [table], with how many there are on each. */
    fun rows(table: String): Map<Int, Int> = RandomAccessFile(file, "r").use { db ->
        fun short(at: Long) = db.run { seek(at); readUnsignedShort() }
        fun int(at: Long) = db.run { seek(at); readInt() }
        fun under(page: Int): Map<Int, Int> {
            val at = (page - 1L) * size
            val kind = db.run { seek(at); readUnsignedByte() }
            val cells = short(at + 3)
            if (kind == 13 || kind == 10) return mapOf(page to cells)
            val below = List(cells) { int(at + short(at + 12 + 2 * it)) } + int(at + 8)
            // In a table without row numbers the pages above hold rows as well.
            return below.fold(if (kind == 2) mapOf(page to cells) else emptyMap()) { all, next -> all + under(next) }
        }
        under(root(table))
    }

    private fun root(table: String) = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        db.rawQuery("SELECT rootpage FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use { it.moveToFirst(); it.getInt(0) }
    }

    /** Whether [page] tells which page is above each of those that follow it. */
    fun isMap(page: Int) = page >= 2 && (page - 2) % (size / 5 + 1) == 0

    fun damage(page: Int, with: (Int) -> Byte = { 0x5A }) = RandomAccessFile(file, "rw").use { db ->
        db.seek((page - 1L) * size)
        db.write(ByteArray(size, with))
    }
}
