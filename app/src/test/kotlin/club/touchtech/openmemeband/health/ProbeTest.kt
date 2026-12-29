package club.touchtech.openmemeband.health

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.RandomAccessFile
import kotlin.random.Random
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Every page of a small history damaged, one at a time: what is lost. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ProbeTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val file = context.getDatabasePath("health.db")

    private fun tables(db: SQLiteDatabase) = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata'", null)
        .use { all -> generateSequence { if (all.moveToNext()) all.getString(0) else null }.toList() }

    private fun content(db: SQLiteDatabase): Map<String, List<String>> = tables(db).associateWith { table ->
        db.rawQuery("SELECT * FROM $table", null).use { all ->
            generateSequence { if (!all.moveToNext()) null else (0 until all.columnCount).joinToString("|") { when (all.getType(it)) {
                4 -> all.getBlob(it).contentHashCode().toString() + "b" + all.getBlob(it).size
                0 -> "null"
                else -> all.getString(it)
            } } }.toList().sorted()
        }
    }

    @Test
    fun probe() {
        val store = HealthStore(context)
        val db = store.writableDatabase
        val random = Random(7)
        for (table in tables(db)) {
            data class C(val name: String, val type: String, val pk: Int)
            val columns = db.rawQuery("PRAGMA table_info($table)", null).use { all -> generateSequence { if (all.moveToNext()) C(all.getString(1), all.getString(2).uppercase(), all.getInt(5)) else null }.toList() }
            db.beginTransaction()
            val rows = when (table) { "minutes" -> 9_000; "raw_files" -> 60; "band_usage" -> 700; else -> 40 }
            repeat(rows) { n ->
                val values = columns.map { c ->
                    when {
                        c.pk > 0 && c.type == "INTEGER" -> 1_700_000_000L + n * 60L + c.pk
                        c.pk > 0 -> "key $n"
                        c.type == "BLOB" -> random.nextBytes(random.nextInt(0, 20_000))
                        c.type == "REAL" -> if (n % 3 == 0) n.toDouble() else random.nextDouble()
                        c.type == "TEXT" -> "text $n é " + "x".repeat(if (n % 17 == 0) 5_000 else n % 40)
                        else -> listOf<Any>(0L, 1L, random.nextInt(-128, 128).toLong(), random.nextInt(-40_000, 40_000).toLong(), random.nextInt().toLong(), random.nextLong() shr 20, random.nextLong())[random.nextInt(7)]
                    }
                }
                db.execSQL("INSERT OR IGNORE INTO $table (${columns.joinToString { it.name }}) VALUES (${columns.joinToString { "?" }})", values.toTypedArray())
            }
            db.setTransactionSuccessful()
            db.endTransaction()
        }
        val before = content(db)
        store.close()
        val good = file.readBytes()
        val pages = good.size / 4096
        println("PROBE pages $pages rows " + before.mapValues { it.value.size })
        val started = System.nanoTime()
        for (page in 1..pages) {
            file.parentFile!!.deleteRecursively(); file.parentFile!!.mkdirs()
            context.getSharedPreferences("damaged_history", 0).edit().clear().commit()
            file.writeBytes(good)
            RandomAccessFile(file, "rw").use { it.seek((page - 1L) * 4096); it.write(ByteArray(4096) { 0x5A }) }
            val again = HealthStore(context)
            val result = runCatching {
                val after = runCatching { content(again.readableDatabase) }.getOrElse { content(again.readableDatabase) }
                val lost = before.mapNotNull { (table, rows) -> (rows.size - after.getValue(table).size).takeIf { it != 0 }?.let { "$table -$it" } }
                val strange = before.mapNotNull { (table, rows) -> (after.getValue(table) - rows.toSet()).size.takeIf { it != 0 }?.let { "$table +$it" } }
                "$lost ${if (strange.isEmpty()) "" else "STRANGE $strange"} ${again.damaged.outcome}"
            }.getOrElse { "FAILED $it" }
            again.close()
            println("PROBE $page ${good[(page - 1) * 4096 + if (page == 1) 100 else 0]} $result ${file.parentFile!!.list()?.toList()}")
        }
        println("PROBE took ${(System.nanoTime() - started) / 1_000_000} ms")
    }
}
