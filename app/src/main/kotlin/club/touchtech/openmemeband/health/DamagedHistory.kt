package club.touchtech.openmemeband.health

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteCantOpenDatabaseException
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseLockedException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteOutOfMemoryException
import android.database.sqlite.SQLiteStatement
import android.os.SystemClock
import club.touchtech.openmemeband.diagnostics.LogBook
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * What becomes of the history when a page of its file is damaged. Android's own answer is to delete the file, and the band has long dropped
 * what was in it. Here the file is put aside, and all that can still be read is brought into a new one before anyone reads that.
 * With no room for it the app goes on with the new one as it is, and tries again whenever it starts.
 */
internal class DamagedHistory(context: Context, private val free: (File) -> Long = File::getUsableSpace) : DatabaseErrorHandler {
    private val file = context.getDatabasePath("health.db")
    private val prefs = context.getSharedPreferences("damaged_history", Context.MODE_PRIVATE)

    /** Each damaged file has a folder of its own, where it keeps its name: by that SQLite finds the log beside it. Only a number until it was read. */
    private val aside = File(file.path + ".damaged")

    private fun waiting() = aside.listFiles { folder -> folder.name.toIntOrNull() != null && File(folder, file.name).isFile }.orEmpty().sortedBy { it.name.toInt() }

    /** Whether something has to be brought over before the history is opened. */
    @Volatile var waits = aside.isDirectory && waiting().isNotEmpty()
        private set

    /** The one that the app has open. Whoever still reads another one reads a file that isn't in its place any more. */
    private var inUse: SQLiteDatabase? = null
    private var opening = false

    /** The only way to the history: who comes while its file is put aside would open the damaged one, and write to what nobody reads again. */
    @Synchronized
    fun opened(open: () -> SQLiteDatabase): SQLiteDatabase {
        opening = true
        return try {
            open().also { inUse = it }
        } finally {
            opening = false
        }
    }

    /** SQLite calls this in the middle of whatever was going on, maybe for several readers at once. The first of them puts the file aside. */
    @Synchronized
    override fun onCorruption(db: SQLiteDatabase) {
        runCatching { db.close() }
        foundAt = SystemClock.elapsedRealtime()
        if (!opening && db !== inUse) return
        inUse = null
        LogBook.w("The history is damaged; put aside (${file.length()} bytes)")
        val folder = File(aside, "${(aside.list().orEmpty().mapNotNull { it.substringAfter(READ).toIntOrNull() }.maxOrNull() ?: 0) + 1}")
        folder.mkdirs()
        runCatching { File(folder, PLAN).writeText(prefs.getString(PLAN, null)!!) }
        // The app may not live to the next line.
        prefs.edit().putBoolean(LACKING, true).commit()
        // The file last: an app closed in between finds it in its place, damaged as before, and starts over.
        for (part in listOf("-wal", "-journal", "")) File(file.path + part).takeIf { it.isFile }?.renameTo(File(folder, file.name + part))
        File(file.path + "-shm").delete()
        waits = waiting().isNotEmpty()
    }

    /** What is in use may lack something that the last copy on Google Drive has: the next one goes beside that, and not over it. */
    var lacking: Boolean
        get() = prefs.getBoolean(LACKING, false)
        set(value) = prefs.edit().putBoolean(LACKING, value).apply()

    /** Whether there is room to mend the one in use. */
    fun fits() = free(file.absoluteFile.parentFile!!) >= file.length() + SPARE

    /** What the user is to know of it. The first three end by themselves, the last two when the user has seen them. */
    enum class State { MENDING, NO_ROOM, NOT_YET, SOME_LOST, ALL_LOST }

    private val _state = MutableStateFlow(prefs.getString(STATE, null)?.let { name -> State.entries.firstOrNull { it.name == name } })
    val state: StateFlow<State?> = _state.asStateFlow()

    /** The room that mending asks for, in bytes. */
    val room: Long get() = prefs.getLong(ROOM, 0)

    /** Something was lost that the band's own files may still have. */
    var reread: Boolean
        get() = prefs.getBoolean(REREAD, false)
        set(value) = prefs.edit().putBoolean(REREAD, value).apply()

    fun seen() = tell(null)

    /** [work] brings back more of what was lost, and nobody gets to the history meanwhile: for the user it is all one. */
    fun <T> whileMending(work: () -> T): T {
        val then = _state.value
        _state.value = State.MENDING
        return try {
            work()
        } finally {
            _state.value = then
        }
    }

    @SuppressLint("ApplySharedPref") // the app may not live to the next line
    private fun tell(state: State?, more: SharedPreferences.Editor.() -> Unit = {}) {
        prefs.edit().putString(STATE, state?.name).apply(more).commit()
        _state.value = state
    }

    /**
     * Brings over what can be read, with nobody at the history meanwhile. The new file takes its place only once it is complete, so an app
     * closed in between begins again. [create] makes the tables of this version of the app.
     */
    @Synchronized
    fun mend(create: (SQLiteDatabase) -> Unit) {
        if (!waits) return
        waits = false
        val folders = waiting()
        // The oldest first: what came later takes the place of what was there before.
        val olds = folders.map { File(it, file.name) } + listOf(file).filter { it.isFile && used(it) }
        val room = olds.sumOf { it.length() } + SPARE
        if (free(file.absoluteFile.parentFile!!) < room) return tell(State.NO_ROOM) { putLong(ROOM, room) }
        val tries = prefs.getInt(TRIES, 0)
        if (tries >= MOST_TRIES) return tell(State.NOT_YET)
        prefs.edit().putInt(TRIES, tries + 1).commit()
        _state.value = State.MENDING
        val made = File(file.path + ".mending")
        try {
            PARTS.forEach { File(made.path + it).delete() }
            val lost = open(made).use { db ->
                lay(db, plan(olds.last()), create)
                olds.sumOf { bring(it, db) }
            }
            if (!sound(made)) throw IOException("What was brought over isn't sound")
            val state = if (lost == 0) null else if (used(made)) State.SOME_LOST else State.ALL_LOST
            // All that was in the one in use is in the new one too, which must not be taken for the one that its log belongs to.
            (PARTS - "").forEach { File(file.path + it).delete() }
            if (!made.renameTo(file)) throw IOException("The new file doesn't go to its place")
            LogBook.w("The history was mended: ${state ?: "nothing lost"}")
            tell(state) { putBoolean(REREAD, state != null).putBoolean(LACKING, state != null).remove(TRIES).remove(ROOM) }
            for (folder in folders) if (state == null) folder.deleteRecursively() else {
                folder.setLastModified(System.currentTimeMillis())
                folder.renameTo(File(aside, READ + folder.name))
            }
            aside.delete()
        } catch (e: SQLiteFullException) {
            LogBook.w("No room to mend the history", e)
            tell(State.NO_ROOM) { putLong(ROOM, room).putInt(TRIES, tries) }
        } catch (e: Exception) {
            LogBook.w("The history couldn't be mended", e)
            tell(State.NOT_YET)
        } finally {
            PARTS.forEach { File(made.path + it).delete() }
        }
    }

    /** For another try after too many: something may be different now. The app starts over for it, so it is written at once. */
    fun tryAgain() {
        prefs.edit().remove(TRIES).commit()
    }

    /** A file that was read is kept for a while, for a better reader than this one. It goes at once with the records that the user erases. */
    fun forget(olderThan: Long = Long.MAX_VALUE) {
        aside.listFiles().orEmpty().filter { it.name.startsWith(READ) && it.lastModified() < olderThan }.forEach { it.deleteRecursively() }
        aside.delete()
    }

    /** A restored backup is in the place of all that was here, maybe one that [lacks] some of what it had. For the start of the app, before anything opens the history. */
    fun replaced(lacks: Boolean = false) {
        aside.deleteRecursively()
        prefs.edit().clear().apply { if (lacks) putString(STATE, State.SOME_LOST.name).putBoolean(REREAD, true).putBoolean(LACKING, true) }.commit()
    }

    /** What there is of the history in a backup. */
    enum class Copy { WHOLE, PARTLY, NO_ROOM, NONE }

    /**
     * Looks at [copy], the history of a backup, which says that its tables are of this [version]. One from before the app checked what it copied
     * may have a damaged page. It isn't worth less for that: all that can still be read is brought into a new file, which takes its place.
     */
    fun rescue(copy: File, version: Int): Copy {
        val told = unlessDamaged { open(copy).use { Plan(it.version, it.tables()) } }
        // Without the first page SQLite knows of nothing, but the names are on others. One that is missing would be missed by the app later.
        val plan = told ?: try {
            SqlitePages(copy).use(::named).let { (tables, gone) -> Plan(version, tables).takeIf { gone == 0 } }
        } catch (_: IOException) {
            null
        }
        if (plan == null || plan.version != version || !plan.tables.map { it.name }.containsAll(ALWAYS)) return Copy.NONE
        if (told != null && sound(copy)) return Copy.WHOLE
        if (free(copy.absoluteFile.parentFile!!) < copy.length() + SPARE) return Copy.NO_ROOM
        val made = File(copy.path + ".mending")
        return try {
            val lost = open(made).use { db ->
                lay(db, plan) { }
                bring(copy, db)
            }
            if (!used(made) || !sound(made)) return Copy.NONE
            (PARTS - "").forEach { File(copy.path + it).delete() }
            if (!made.renameTo(copy)) throw IOException("The new file doesn't go to its place")
            LogBook.w("The history of a backup is damaged: $lost places can't be read")
            if (lost == 0) Copy.WHOLE else Copy.PARTLY
        } catch (_: SQLiteFullException) {
            Copy.NO_ROOM
        } finally {
            PARTS.forEach { File(made.path + it).delete() }
        }
    }

    private class Table(val name: String, val root: Int, val sql: String) {
        /** One without row numbers, told apart by its key alone. */
        val keyed = sql.trimEnd().endsWith("WITHOUT ROWID", ignoreCase = true)
    }

    private class Column(val name: String, val type: String, val key: Int)

    private class Plan(val version: Int, val tables: List<Table>)

    /** Kept whenever the history opens: on which page a table begins is told in a single place of the file, and without it all of its rows would be lost. */
    fun note(db: SQLiteDatabase) {
        val plan = JSONObject().put("version", db.version).put("tables", JSONArray(db.tables().map { JSONArray(listOf(it.name, it.root, it.sql)) })).toString()
        if (plan != prefs.getString(PLAN, null)) prefs.edit().putString(PLAN, plan).apply()
    }

    private fun noted(old: File): Plan? = runCatching {
        val plan = JSONObject(if (old == file) prefs.getString(PLAN, null)!! else File(old.parentFile, PLAN).readText())
        val tables = plan.getJSONArray("tables")
        Plan(plan.getInt("version"), List(tables.length()) { at -> tables.getJSONArray(at).let { Table(it.getString(0), it.getInt(1), it.getString(2)) } })
    }.getOrNull()

    /** The tables of [old]. SQLite itself first: it also puts back what a change cut in the middle left in the log beside the file. */
    private fun plan(old: File): Plan? = unlessDamaged { open(old).use { Plan(it.version, it.tables()) } } ?: noted(old)

    /** The tables as the pages themselves name them, where SQLite can't tell any more; and in how many places there may be more of them. */
    private fun named(pages: SqlitePages): Pair<List<Table>, Int> {
        val tables = mutableListOf<Table>()
        val gone = pages.rows(1) { _, (type, name, _, root, sql) ->
            if (type == "table" && isOurs(name as String)) tables += Table(name, (root as Long).toInt(), sql as String)
            true
        }
        return tables to gone
    }

    /** The new file has the tables that the last one has, for an update of the app to find what it expects. If they can't be told they are this version's. */
    private fun lay(made: SQLiteDatabase, plan: Plan?, create: (SQLiteDatabase) -> Unit) = made.inOne {
        if (plan == null || plan.tables.isEmpty()) create(made) else {
            plan.tables.forEach { made.execSQL(it.sql) }
            made.version = plan.version
        }
    }

    /**
     * Copies all that can be read in [old], and says in how many places something can't. Page by page also where SQLite would still answer: at
     * the end of a long content it takes a damaged page for a good one.
     */
    private fun bring(old: File, made: SQLiteDatabase): Int {
        val plan = plan(old)
        return try {
            SqlitePages(old).use { pages ->
                val (tables, unnamed) = plan?.let { it.tables to 0 } ?: named(pages)
                (if (pages.cutShort) 1 else 0) + unnamed + tables.sumOf { copy(it, pages, made) }
            }
        } catch (e: IOException) {
            LogBook.w("Nothing can be read in the damaged history", e)
            1
        }
    }

    private fun copy(table: Table, pages: SqlitePages, made: SQLiteDatabase): Int {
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
        val after = if (number == "rowid" || "AUTOINCREMENT" in table.sql) made.number("SELECT max($number) FROM $name") else 0
        // In a row the key's columns come first if the key is all that it has.
        val order = if (table.keyed) columns.filter { it.key > 0 }.sortedBy { it.key } + columns.filter { it.key == 0 } else columns
        val inserts = HashMap<Int, SQLiteStatement>()
        var gone = 0
        try {
            made.inOne {
                gone = pages.rows(table.root, table.keyed) { own, values ->
                    if (values.size > order.size) return@rows false
                    // Rows from before a column was added end where it begins.
                    val both = order.take(values.size).withIndex().filter { (_, column) -> column.name in here && column.name != number }
                    val insert = inserts.getOrPut(values.size) {
                        val names = listOfNotNull(number) + both.map { it.value.name }
                        made.compileStatement("INSERT OR REPLACE INTO $name (${names.joinToString()}) VALUES (${names.joinToString { "?" }})")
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
                }
            }
        } finally {
            inserts.values.forEach { it.close() }
        }
        if (gone > 0) LogBook.w("Damaged history: ${table.name} has $gone places that can't be read")
        return gone
    }

    companion object {
        private const val READ = "read-"
        private const val PLAN = "plan"
        private const val TRIES = "tries"
        private const val STATE = "state"
        private const val REREAD = "reread"
        private const val LACKING = "lacking"
        private const val ROOM = "room"
        private const val MOST_TRIES = 3
        private const val JUST_NOW = 60_000L
        private const val SPARE = 20_000_000L
        private val PARTS = listOf("", "-wal", "-journal", "-shm")

        /** The tables that every version of the app has had. */
        private val ALWAYS = listOf("sleep", "minutes", "workouts", "raw_files")

        @Volatile private var foundAt = Long.MIN_VALUE / 2

        /** Whether damage turned up a moment ago. Whoever was at the history then gets an error, also who had nothing to do with the damaged page. */
        fun wasJustFound() = SystemClock.elapsedRealtime() - foundAt in 0..JUST_NOW

        private fun isOurs(table: String) = !table.startsWith("sqlite_") && table != "android_metadata"

        /** SQLite calls a damaged page what it takes it for: mostly damage, but also a full disk. */
        private inline fun <T> unlessDamaged(read: () -> T): T? = try {
            read()
        } catch (e: SQLiteException) {
            if (e is SQLiteDatabaseLockedException || e is SQLiteCantOpenDatabaseException || e is SQLiteOutOfMemoryException) throw e
            null
        }

        /** All of it or nothing. A change that found no room was undone by SQLite already, which then says that there is nothing to undo. */
        private inline fun SQLiteDatabase.inOne(work: () -> Unit) {
            beginTransaction()
            try {
                work()
                setTransactionSuccessful()
            } catch (e: Exception) {
                runCatching { endTransaction() }
                throw e
            }
            endTransaction()
        }

        /** With an answer to damage of its own, which is none: no file is to be touched for it here. */
        private fun open(file: File) =
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS) { }

        private fun SQLiteDatabase.number(sql: String) = rawQuery(sql, null).use { if (it.moveToFirst()) it.getLong(0) else 0 }

        private fun SQLiteDatabase.tables() = rawQuery("SELECT name, rootpage, sql FROM sqlite_master WHERE type = 'table'", null).use { all ->
            generateSequence { if (all.moveToNext()) Table(all.getString(0), all.getInt(1), all.getString(2)) else null }.filter { isOurs(it.name) }.toList()
        }

        private fun SQLiteDatabase.columns(table: String) = rawQuery("PRAGMA table_info(\"$table\")", null).use { all ->
            generateSequence { if (all.moveToNext()) Column(all.getString(1), all.getString(2), all.getInt(5)) else null }.toList()
        }

        /** Whether there is anything in [file], or something that can't be read. */
        private fun used(file: File) = unlessDamaged {
            open(file).use { db -> db.tables().any { db.number("SELECT EXISTS (SELECT 1 FROM \"${it.name}\")") > 0 } }
        } ?: true

        /** Whether SQLite finds every page of [file] in order. */
        fun sound(file: File): Boolean = unlessDamaged {
            open(file).use { db -> db.rawQuery("PRAGMA quick_check(1)", null).use { it.moveToFirst() && it.getString(0) == "ok" } }
        } ?: false
    }
}
