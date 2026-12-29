package club.touchtech.openmemeband.health

import android.annotation.SuppressLint
import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteStatement
import club.touchtech.openmemeband.diagnostics.LogBook
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.WeakHashMap

/**
 * What becomes of the history when SQLite finds a damaged page in it. Android's own answer is to delete the file, and the band has long
 * dropped what was in it. Here the file is put aside, and all that can still be read is brought into a new one before anyone sees that.
 * With no room for it the app goes on with the new one as it is, and tries again whenever it starts.
 */
internal class DamagedHistory(context: Context) : DatabaseErrorHandler {
    private val file = context.getDatabasePath("health.db")
    private val prefs = context.getSharedPreferences("damaged_history", Context.MODE_PRIVATE)

    /** Each damaged file has a folder of its own, where it keeps its name: by that SQLite finds the log beside it. Only a number until it was read. */
    private val aside = File(file.path + ".damaged")

    private fun waiting() = aside.listFiles { folder -> folder.name.toIntOrNull() != null && File(folder, file.name).isFile }.orEmpty().sortedBy { it.name.toInt() }

    /** Whether something has to be brought over before the history is opened. */
    @Volatile var waits = aside.isDirectory && waiting().isNotEmpty()
        private set

    private val seen = Collections.newSetFromMap(WeakHashMap<SQLiteDatabase, Boolean>())

    /** SQLite calls this in the middle of whatever was going on, maybe for several readers at once. The first of them puts the file aside. */
    @Synchronized
    override fun onCorruption(db: SQLiteDatabase) {
        runCatching { db.close() }
        if (!seen.add(db)) return
        LogBook.w("The history is damaged; put aside (${file.length()} bytes)")
        val folder = File(aside, "${(aside.list().orEmpty().mapNotNull { it.substringAfter(READ).toIntOrNull() }.maxOrNull() ?: 0) + 1}")
        folder.mkdirs()
        // The file last: an app closed in between finds it in its place, damaged as before, and starts over.
        for (part in listOf("-wal", "-journal", "")) File(file.path + part).takeIf { it.isFile }?.renameTo(File(folder, file.name + part))
        File(file.path + "-shm").delete()
        waits = waiting().isNotEmpty()
    }

    /** What the user is to know of it, until they say that they do. */
    enum class Outcome { ALL_SAVED, SOME_LOST, ALL_LOST, NO_ROOM }

    val outcome: Outcome? get() = prefs.getString(OUTCOME, null)?.let { name -> Outcome.entries.firstOrNull { it.name == name } }

    /**
     * Brings over what can be read, with nobody at the history meanwhile. The new file takes its place only once it is complete, so an app
     * closed in between begins again. [create] makes the tables of this version of the app.
     */
    @SuppressLint("ApplySharedPref") // the app may not live to the next line
    @Synchronized
    fun mend(create: (SQLiteDatabase) -> Unit) {
        if (!waits) return
        waits = false
        val folders = waiting()
        // The oldest first: what came later takes the place of what was there before.
        val olds = folders.map { File(it, file.name) } + listOf(file).filter { it.isFile && used(it) }
        val room = olds.sumOf { it.length() } + SPARE
        if (file.absoluteFile.parentFile!!.usableSpace < room) return prefs.edit().putString(OUTCOME, Outcome.NO_ROOM.name).putLong(ROOM, room).apply()
        val tries = prefs.getInt(TRIES, 0)
        prefs.edit().putInt(TRIES, tries + 1).commit()
        val made = File(file.path + ".mending")
        try {
            PARTS.forEach { File(made.path + it).delete() }
            val outcome = if (tries >= MOST_TRIES) Outcome.ALL_LOST else {
                val lost = open(made).use { db ->
                    lay(db, olds.last(), create)
                    olds.sumOf { bring(it, db) }
                }
                if (!sound(made)) throw IOException("What was brought over isn't sound")
                val outcome = if (lost == 0) Outcome.ALL_SAVED else if (used(made)) Outcome.SOME_LOST else Outcome.ALL_LOST
                // All that was in the one in use is in the new one too, which must not be taken for the one that its log belongs to.
                (PARTS - "").forEach { File(file.path + it).delete() }
                if (!made.renameTo(file)) throw IOException("The new file doesn't go to its place")
                outcome
            }
            LogBook.w("The history was mended: $outcome")
            prefs.edit().putString(OUTCOME, outcome.name).putBoolean(REREAD, outcome != Outcome.ALL_SAVED).remove(TRIES).remove(ROOM).commit()
            for (folder in folders) if (outcome == Outcome.ALL_SAVED) folder.deleteRecursively() else folder.renameTo(File(aside, READ + folder.name))
        } catch (e: SQLiteFullException) {
            LogBook.w("No room to mend the history", e)
            prefs.edit().putString(OUTCOME, Outcome.NO_ROOM.name).putLong(ROOM, room).putInt(TRIES, tries).commit()
        } catch (e: Exception) {
            LogBook.w("The history couldn't be mended", e)
        } finally {
            PARTS.forEach { File(made.path + it).delete() }
        }
    }

    private class Table(val name: String, val root: Int, val sql: String) {
        /** One without row numbers, told apart by its key alone. */
        val keyed = sql.trimEnd().endsWith("WITHOUT ROWID", ignoreCase = true)
    }

    private class Column(val name: String, val type: String, val key: Int)

    /** The new file has the tables that the last one has, for an update of the app to find what it expects. Those that can't be told are this version's. */
    private fun lay(made: SQLiteDatabase, last: File, create: (SQLiteDatabase) -> Unit) {
        val (version, tables) = unlessDamaged { open(last).use { it.version to it.tables("main") } } ?: (0 to emptyList())
        made.beginTransaction()
        try {
            if (tables.isEmpty()) create(made) else {
                tables.forEach { made.execSQL(it.sql) }
                made.version = version
            }
            made.setTransactionSuccessful()
        } finally {
            made.endTransaction()
        }
    }

    /** Copies all that can be read in [old], and says in how many places something can't. */
    private fun bring(old: File, made: SQLiteDatabase): Int {
        val opens = unlessDamaged { made.execSQL("ATTACH DATABASE ? AS old", arrayOf(old.path)) } != null
        val pages = lazy { SqlitePages(old) }
        try {
            made.beginTransaction()
            try {
                var gone = 0
                val tables = if (opens) made.tables("old") else buildList {
                    gone += pages.value.rows(1) { _, (type, name, _, root, sql) ->
                        if (type == "table" && isOurs(name as String)) add(Table(name, (root as Long).toInt(), sql as String))
                        true
                    }
                    if (pages.value.cutShort) gone++
                }
                for (table in tables) gone += copy(table, made, opens) { pages.value }
                made.setTransactionSuccessful()
                return gone
            } finally {
                made.endTransaction()
            }
        } catch (e: IOException) {
            LogBook.w("Nothing can be read in the damaged history", e)
            return 1
        } finally {
            if (opens) made.execSQL("DETACH DATABASE old")
            if (pages.isInitialized()) pages.value.close()
        }
    }

    private fun copy(table: Table, made: SQLiteDatabase, opens: Boolean, pages: () -> SqlitePages): Int {
        val name = "\"${table.name}\""
        val here = made.columns(table.name).map { it.name }.toSet()
        if (here.isEmpty()) return 0
        val columns = SQLiteDatabase.create(null).use { plan ->
            plan.execSQL(table.sql)
            plan.columns(table.name)
        }
        // A key that is a whole number is the row's own number.
        val number = columns.singleOrNull { it.key > 0 }?.takeIf { !table.keyed && it.type.equals("INTEGER", ignoreCase = true) }?.name ?: "rowid".takeUnless { table.keyed }
        // Where it says nothing but the order in which rows came, those of a later file go on from the ones before.
        val after = if (number == "rowid" || "AUTOINCREMENT" in table.sql) made.number("SELECT max($number) FROM main.$name") else 0
        if (opens) unlessDamaged {
            val both = listOfNotNull(number) + columns.map { it.name }.filter { it in here && it != number }
            made.execSQL("INSERT OR REPLACE INTO main.$name (${both.joinToString()}) SELECT ${both.joinToString { if (it == number) "$it + $after" else it }} FROM old.$name NOT INDEXED")
            return 0
        }
        // In a row the key's columns come first if the key is all that it has.
        val order = if (table.keyed) columns.filter { it.key > 0 }.sortedBy { it.key } + columns.filter { it.key == 0 } else columns
        val inserts = HashMap<Int, SQLiteStatement>()
        try {
            return pages().rows(table.root, table.keyed) { own, values ->
                // Rows from before a column was added end where it begins.
                val both = order.take(values.size).withIndex().filter { (_, column) -> column.name in here && column.name != number }
                if (values.size > order.size) return@rows false
                val insert = inserts.getOrPut(values.size) {
                    val names = listOfNotNull(number) + both.map { it.value.name }
                    made.compileStatement("INSERT OR REPLACE INTO main.$name (${names.joinToString()}) VALUES (${names.joinToString { "?" }})")
                }
                insert.clearBindings()
                var at = 0
                if (number != null) insert.bindLong(++at, own + after)
                for ((place, _) in both) when (val value = values[place]) {
                    null -> insert.bindNull(++at)
                    is Long -> insert.bindLong(++at, value)
                    is Double -> insert.bindDouble(++at, value)
                    is String -> insert.bindString(++at, value)
                    else -> insert.bindBlob(++at, value as ByteArray)
                }
                try {
                    insert.executeInsert()
                    true
                } catch (_: SQLiteConstraintException) {
                    false
                }
            }.also { LogBook.w("Damaged history: ${table.name} has $it places that can't be read") }
        } finally {
            inserts.values.forEach { it.close() }
        }
    }

    companion object {
        private const val READ = "read-"
        private const val TRIES = "tries"
        private const val OUTCOME = "outcome"
        private const val REREAD = "reread"
        private const val ROOM = "room"
        private const val MOST_TRIES = 3
        private const val SPARE = 20_000_000L
        private val PARTS = listOf("", "-wal", "-journal", "-shm")

        private fun isOurs(table: String) = !table.startsWith("sqlite_") && table != "android_metadata"

        private inline fun <T> unlessDamaged(read: () -> T): T? = try {
            read()
        } catch (_: SQLiteDatabaseCorruptException) {
            null
        }

        /** With an answer to damage of its own, which is none: no file is to be touched for it here. */
        private fun open(file: File) =
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS) { }

        private fun SQLiteDatabase.number(sql: String) = rawQuery(sql, null).use { if (it.moveToFirst()) it.getLong(0) else 0 }

        private fun SQLiteDatabase.tables(schema: String) = rawQuery("SELECT name, rootpage, sql FROM $schema.sqlite_master WHERE type = 'table'", null).use { all ->
            generateSequence { if (all.moveToNext()) Table(all.getString(0), all.getInt(1), all.getString(2)) else null }.filter { isOurs(it.name) }.toList()
        }

        private fun SQLiteDatabase.columns(table: String) = rawQuery("PRAGMA main.table_info(\"$table\")", null).use { all ->
            generateSequence { if (all.moveToNext()) Column(all.getString(1), all.getString(2), all.getInt(5)) else null }.toList()
        }

        /** Whether there is anything in [file], or something that can't be read. */
        private fun used(file: File) = unlessDamaged {
            open(file).use { db -> db.tables("main").any { db.number("SELECT EXISTS (SELECT 1 FROM \"${it.name}\")") > 0 } }
        } ?: true

        /** Whether SQLite finds every page of [file] in order. */
        fun sound(file: File): Boolean = unlessDamaged {
            open(file).use { db -> db.rawQuery("PRAGMA quick_check(1)", null).use { it.moveToFirst() && it.getString(0) == "ok" } }
        } ?: false
    }
}
