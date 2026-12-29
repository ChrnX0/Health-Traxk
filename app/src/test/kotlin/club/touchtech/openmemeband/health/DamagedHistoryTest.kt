package club.touchtech.openmemeband.health

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.RandomAccessFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The band drops what the phone has told it to have, so the file with the history is the only copy of most of it. Left to itself Android
 * deletes a database at the first damaged page it meets. Here a page is damaged, and all that was on the others has to stay.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class DamagedHistoryTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val file = context.getDatabasePath("health.db")
    private lateinit var store: HealthStore

    @Before
    fun fill() {
        file.parentFile?.deleteRecursively()
        store = HealthStore(context)
        store.tx { db ->
            db.execSQL("WITH RECURSIVE n(x) AS (SELECT 0 UNION ALL SELECT x + 1 FROM n WHERE x < 59999) INSERT INTO minutes (ts, tz, steps, hr) SELECT 1700000000 + x * 60, -12, x % 90, 50 + x % 70 FROM n")
            db.execSQL("WITH RECURSIVE n(x) AS (SELECT 0 UNION ALL SELECT x + 1 FROM n WHERE x < 499) INSERT INTO raw_files (key, ts, bytes, parsed) SELECT 'file ' || x, 1700000000 + x * 3600, randomblob(3000), 1 FROM n")
        }
        store.close()
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    /** Every row read for itself, as a page that shows them does: a count alone could be taken from an index. */
    private fun rows(table: String): Int = store.readableDatabase.rawQuery("SELECT * FROM $table", null).use { all -> generateSequence { all.moveToNext().takeIf { it } }.count() }

    /** The pages of a table, the ones that hold its rows last. */
    private fun pagesOf(table: String): List<Int> {
        val root = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT rootpage FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use { it.moveToFirst(); it.getInt(0) }
        }
        return RandomAccessFile(file, "r").use { db ->
            db.seek(16)
            val size = db.readUnsignedShort().let { if (it == 1) 65_536 else it }
            fun under(page: Int): List<Int> {
                val at = (page - 1L) * size + if (page == 1) 100 else 0
                db.seek(at)
                if (db.readUnsignedByte() != 5) return listOf(page)
                db.seek(at + 3)
                val cells = db.readUnsignedShort()
                db.seek(at + 8)
                val last = db.readInt()
                val children = List(cells) { cell ->
                    db.seek(at + 12 + 2 * cell)
                    db.seek((page - 1L) * size + db.readUnsignedShort())
                    db.readInt()
                } + last
                return listOf(page) + children.flatMap(::under)
            }
            under(root).also { pageSize = size }
        }
    }

    private var pageSize = 0

    private fun damage(page: Int) = RandomAccessFile(file, "rw").use { db ->
        db.seek((page - 1L) * pageSize)
        db.write(ByteArray(pageSize) { 0x5A })
    }

    @Test
    fun `one damaged page costs what was on it, not the history`() {
        assertEquals(60_000, rows("minutes"))
        store.close()
        val pages = pagesOf("minutes")
        println("PAGES ${pages.size} of $pageSize, file ${File(file.path).length()}")
        damage(pages[pages.size / 2])
        store = HealthStore(context)
        println("FIRST ${runCatching { rows("minutes") }}")
        println("THEN ${runCatching { rows("minutes") }} ${runCatching { rows("raw_files") }} ${file.parentFile?.list()?.toList()}")
        assertTrue("the minutes on the other pages are still here: ${rows("minutes")}", rows("minutes") > 59_000)
        assertEquals("what the band sent is on pages of its own", 500, rows("raw_files"))
    }
}
