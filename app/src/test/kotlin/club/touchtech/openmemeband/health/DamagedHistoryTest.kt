package club.touchtech.openmemeband.health

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.health.DamagedHistory.Copy
import club.touchtech.openmemeband.health.DamagedHistory.State
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The band drops what the phone has told it to have, so the file with the history is the only copy of most of it. Left to itself Android
 * deletes a database at the first damaged page it meets. Here pages are damaged, and all that is on the others has to stay.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class DamagedHistoryTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val file = context.getDatabasePath("health.db")
    private val aside = File(file.path + ".damaged")
    private var room = Long.MAX_VALUE
    private lateinit var store: HealthStore

    @Before
    fun begin() {
        file.parentFile?.deleteRecursively()
        store = again()
    }

    @After
    fun close() = store.close()

    /** The app starts again. */
    private fun again() = HealthStore(context, DamagedHistory(context) { room })

    private fun tables(db: SQLiteDatabase = store.readableDatabase) = db.rawQuery(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name != 'android_metadata'", null,
    ).use { it.each { getString(0) } }

    private fun <T> Cursor.each(read: Cursor.() -> T): List<T> = generateSequence { if (moveToNext()) read() else null }.toList()

    /** Every value of every row, as a page that shows them reads them: a count alone could be taken from an index. */
    private fun content(table: String, db: SQLiteDatabase = store.readableDatabase): List<String> = db.rawQuery("SELECT * FROM $table", null).use { all ->
        all.each {
            (0 until columnCount).joinToString("|") {
                when (getType(it)) {
                    Cursor.FIELD_TYPE_BLOB -> "${getBlob(it).size} bytes ${getBlob(it).contentHashCode()}"
                    Cursor.FIELD_TYPE_NULL -> "-"
                    else -> getString(it)
                }
            }
        }.sorted()
    }

    /** As a screen does that is open when the damage is found: it gets nothing this once, and asks again. */
    private fun everything() = runCatching { tables().associateWith { content(it) } }.getOrElse { tables().associateWith { content(it) } }

    /** Rows of every kind in every table. */
    private fun fill(minutes: Int, files: Int, others: Int, random: Random = Random(7)) = store.tx { db ->
        class Column(val name: String, val type: String, val key: Boolean)
        for (table in tables(db)) {
            val columns = db.rawQuery("PRAGMA table_info($table)", null).use { it.each { Column(getString(1), getString(2).uppercase(), getInt(5) > 0) } }
            repeat(when (table) { "minutes" -> minutes; "raw_files" -> files; else -> others }) { n ->
                val values = columns.mapIndexed { place, column ->
                    when {
                        column.key && column.type == "INTEGER" -> 1_700_000_000L + n * 60L + place
                        column.key -> "key $n"
                        column.type == "BLOB" -> random.nextBytes(random.nextInt(0, 20_000))
                        column.type == "REAL" -> if (n % 3 == 0) n.toDouble() else random.nextDouble()
                        column.type == "TEXT" -> "text $n é " + "x".repeat(if (n % 11 == 0) 5_000 else n % 40)
                        else -> listOf(0L, 1L, random.nextInt(-128, 128).toLong(), random.nextInt(-40_000, 40_000).toLong(), random.nextInt().toLong(), random.nextLong() shr 20, random.nextLong()).random(random)
                    }
                }
                db.execSQL("INSERT OR IGNORE INTO $table (${columns.joinToString { it.name }}) VALUES (${columns.joinToString { "?" }})", values.toTypedArray())
            }
        }
    }

    /** A page that holds some of the rows of [table], but not all; and how many. */
    private fun someOf(table: String): Pair<Int, Int> = LaidOut(file).rows(table).also { assertTrue("$table: $it", it.size > 1) }.entries.first { it.value > 0 }.toPair()

    private fun prefs() = context.getSharedPreferences("damaged_history", Context.MODE_PRIVATE)

    private fun minute(at: Long) = store.tx { it.execSQL("INSERT INTO minutes (ts, tz, steps) VALUES (?, 0, 1)", arrayOf(at)) }

    private fun rawFile(name: String) = store.tx { it.execSQL("INSERT INTO raw_files (key, ts, bytes) VALUES (?, 1, x'00')", arrayOf(name)) }

    @Test
    fun `each page that is damaged costs what was on it and nothing else`() {
        fill(minutes = 700, files = 14, others = 12)
        val before = everything()
        store.close()
        val good = file.readBytes()
        val laid = LaidOut(file)
        val rows = before.keys.map(laid::rows).fold(emptyMap<Int, Int>()) { all, more -> all + more }
        assertTrue("pages of all kinds: ${laid.pages}", laid.pages in 150..400 && rows.size > before.size)
        val kinds = listOf<(Int) -> Byte>({ 0 }, { 0x5A }, { -1 })
        for (page in 1..laid.pages) {
            file.writeBytes(good)
            again().apply { readableDatabase }.close()
            laid.damage(page, kinds[page % kinds.size])
            store = again()
            store.check()
            val after = everything()
            val lost = total(before) - total(after)
            val strange = after.flatMap { (table, rows) -> (rows - before.getValue(table).toSet()).map { "$table: ${it.take(200)}" } }
            // Nothing tells zeros at the end of a long content from what was there, not even to SQLite's own check.
            if (page in rows || page % kinds.size != 0) assertEquals("page $page: nothing that wasn't there", emptyList<String>(), strange) else assertTrue("page $page: $strange", strange.size <= 1)
            // Any other page leads to rows, or has a part of a single one.
            rows[page]?.let { assertEquals("rows of page $page", it, lost) } ?: assertTrue("page $page took $lost", lost in 0..1)
            assertEquals("page $page: $lost rows", if (lost == 0) null else State.SOME_LOST, store.damaged.state.value)
            assertTrue("page $page: it is whole again", store.check())
            store.damaged.seen()
            store.close()
            store.damaged.forget()
            assertFalse(aside.exists())
        }
    }

    private fun total(content: Map<String, List<String>>) = content.values.sumOf { it.size }

    /** The history of a backup, that waits to take the place of the one here. */
    private val copy by lazy { File(context.cacheDir, "waits/health.db").apply { parentFile!!.mkdirs() } }

    private fun rescue(version: Int = HealthStore.SCHEMA_VERSION) = DamagedHistory(context) { room }.rescue(copy, version)

    private fun inCopy() = SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READONLY).use { db -> tables(db).associateWith { content(it, db) } }

    @Test
    fun `a page that is damaged in a backup costs what was on it and nothing else`() {
        fill(minutes = 700, files = 14, others = 12)
        val before = everything()
        store.close()
        val good = file.readBytes()
        val laid = LaidOut(file)
        val rows = before.keys.map(laid::rows).fold(emptyMap<Int, Int>()) { all, more -> all + more }
        val names = (2..laid.pages).filter { "CREATE " in String(good, (it - 1) * laid.size, laid.size, Charsets.ISO_8859_1) }
        for (page in (1..laid.pages step 3) + names) {
            copy.writeBytes(good)
            LaidOut(copy).damage(page)
            val found = rescue()
            assertEquals("page $page: nothing is left beside it", listOf("health.db"), copy.parentFile!!.list()!!.toList())
            // Where a table's name is lost nobody can say which one the app would miss.
            if (page in names) assertEquals("page $page", Copy.NONE, found) else {
                val after = inCopy()
                val lost = total(before) - total(after)
                rows[page]?.let { assertEquals("rows of page $page", it, lost) } ?: assertTrue("page $page took $lost", lost in 0..1)
                assertEquals("page $page: $lost rows", if (lost == 0) Copy.WHOLE else Copy.PARTLY, found)
                assertEquals("page $page: nothing that wasn't there", emptyList<String>(), after.flatMap { (table, rows) -> rows - before.getValue(table).toSet() })
                assertTrue("page $page: it is whole again", DamagedHistory.sound(copy))
                assertEquals("page $page: of the version it was", HealthStore.SCHEMA_VERSION, SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version })
            }
        }
        assertTrue("$names", names.isNotEmpty())
        assertNull("what is here has nothing to do with it", again().also { store = it }.damaged.state.value)
        assertEquals(before, everything())
    }

    @Test
    fun `a backup that is whole stays as it is, and one of something else is none`() {
        fill(minutes = 700, files = 14, others = 12)
        store.close()
        val good = file.readBytes()
        copy.writeBytes(good)
        assertEquals(Copy.WHOLE, rescue())
        assertArrayEquals(good, copy.readBytes())
        val older = HealthStore.SCHEMA_VERSION - 1
        SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.version = older }
        LaidOut(copy).run { damage(rows("minutes").keys.last()) }
        assertEquals(Copy.PARTLY, rescue(older))
        assertEquals("the app brings it up to date", older, SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version })
        copy.writeBytes(good)
        assertEquals("it says that it is of another version", Copy.NONE, rescue(HealthStore.SCHEMA_VERSION - 1))
        SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("DROP TABLE workouts") }
        assertEquals("a table is missing", Copy.NONE, rescue())
        copy.writeBytes(ByteArray(100_000) { 0x5A })
        assertEquals("no history at all", Copy.NONE, rescue())
        copy.writeBytes(ByteArray(0))
        assertEquals("nothing", Copy.NONE, rescue())
    }

    /** As backups have it that were made while the history still had a log. */
    @Test
    fun `what is in the log beside the history of a backup is of it too`() {
        fill(minutes = 700, files = 14, others = 12)
        val page = someOf("minutes").first
        store.close()
        file.copyTo(copy)
        val log = File(copy.path + "-wal")
        val (whole, late) = SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING).use { db ->
            db.execSQL("UPDATE minutes SET steps = 4321 WHERE ts = (SELECT max(ts) FROM minutes)")
            copy.readBytes() to log.readBytes()
        }
        assertTrue(late.isNotEmpty())
        // The first page holds no row, and SQLite brings the log into the file also when it can't read that page.
        for ((damaged, found) in listOf(null to Copy.WHOLE, page to Copy.PARTLY, 1 to Copy.WHOLE)) {
            copy.writeBytes(whole)
            damaged?.let(LaidOut(copy)::damage)
            log.writeBytes(late)
            assertEquals("page $damaged", found, rescue())
            assertEquals("page $damaged: what was looked at stays alone", listOf("health.db"), copy.parentFile!!.list()!!.toList())
            assertTrue("page $damaged", DamagedHistory.sound(copy))
            val there = SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READONLY).use { DatabaseUtils.longForQuery(it, "SELECT count(*) FROM minutes WHERE steps = 4321", null) }
            assertEquals("page $damaged", 1, there)
        }
    }

    /** Put in the place of the one here, it would be an empty history. */
    @Test
    fun `a backup of which nothing can be read is none`() {
        fill(minutes = 700, files = 14, others = 12)
        val tables = everything().keys
        store.close()
        file.copyTo(copy)
        val laid = LaidOut(file)
        tables.flatMap { laid.rows(it).keys }.forEach(LaidOut(copy)::damage)
        assertEquals(Copy.NONE, rescue())
        assertEquals(listOf("health.db"), copy.parentFile!!.list()!!.toList())
    }

    @Test
    fun `without room to mend a backup nothing is touched`() {
        fill(minutes = 700, files = 14, others = 12)
        val page = someOf("minutes").first
        store.close()
        file.copyTo(copy)
        LaidOut(copy).damage(page)
        val damaged = copy.readBytes()
        room = damaged.size.toLong()
        assertEquals(Copy.NO_ROOM, rescue())
        assertArrayEquals(damaged, copy.readBytes())
        room = Long.MAX_VALUE
        assertEquals(Copy.PARTLY, rescue())
    }

    @Test
    fun `a file damaged before anything was noted of it gives what it names itself`() {
        fill(minutes = 700, files = 14, others = 12)
        val before = everything()
        store.close()
        prefs().edit().clear().commit()
        LaidOut(file).damage(1)
        store = again()
        assertEquals(before, everything())
        assertNull(store.damaged.state.value)
        assertFalse("nothing is kept of it", aside.exists())
    }

    @Test
    fun `a file that ends too soon gives what is still there`() {
        fill(minutes = 3_000, files = 5, others = 3)
        val before = content("minutes")
        store.close()
        val laid = LaidOut(file)
        val left = laid.pages * 3 / 4
        val gone = laid.rows("minutes").filterKeys { it > left }.values.sum()
        assertTrue("some of them: $gone", gone in 100..2_900)
        RandomAccessFile(file, "rw").use { it.setLength(left.toLong() * laid.size) }
        store = again()
        assertEquals(before.size - gone, content("minutes").size)
        assertEquals(State.SOME_LOST, store.damaged.state.value)
    }

    @Test
    fun `an app closed while it mends begins again`() {
        fill(minutes = 700, files = 5, others = 3)
        val before = total(everything())
        store.close()
        val (page, rows) = someOf("minutes")
        LaidOut(file).damage(page)
        store = again()
        assertTrue("one reader meets it", runCatching { content("minutes") }.isFailure)
        store.close()
        File(file.path + ".mending").writeText("half of it")
        store = again()
        assertEquals(before - rows, total(everything()))
        assertEquals(State.SOME_LOST, store.damaged.state.value)
        assertEquals("the damaged one stays for a while, and nothing else does", listOf("read-1"), aside.list()!!.toList())
        assertFalse(File(file.path + ".mending").exists())
        store.damaged.seen()
        store.close()
        store = again()
        assertNull("told once", store.damaged.state.value)
        assertEquals(before - rows, total(everything()))
    }

    @Test
    fun `without room for it the app goes on, and brings everything over later`() {
        fill(minutes = 700, files = 5, others = 3)
        val before = total(everything())
        store.close()
        val (page, rows) = someOf("minutes")
        LaidOut(file).damage(page)
        room = 1_000_000
        store = again()
        runCatching { content("minutes") }
        assertEquals("a history that begins anew", 0, total(everything()))
        assertEquals(State.NO_ROOM, store.damaged.state.value)
        assertTrue("as much as it needs: ${store.damaged.room}", store.damaged.room > file.length())
        assertTrue("the last copy on Google Drive has what this one lacks", store.damaged.lacking)
        minute(1)
        rawFile("of today")
        store.close()

        // The new one has a page that is damaged too.
        LaidOut(file).run { damage(rows("minutes").keys.single()) }
        store = again()
        assertTrue(runCatching { content("minutes") }.isFailure)
        rawFile("of tomorrow")
        store.close()
        store = again()
        assertEquals("still no room", State.NO_ROOM, store.damaged.state.value)
        assertEquals(1, total(everything()))
        store.close()

        room = Long.MAX_VALUE
        store = again()
        assertEquals("all but the page of each", before - rows + 2, total(everything()))
        assertEquals(State.SOME_LOST, store.damaged.state.value)
        val files = store.readableDatabase.rawQuery("SELECT key FROM raw_files ORDER BY rowid", null).use { it.each { getString(0) } }
        assertEquals("what came later is read later", (0 until 5).map { "key $it" } + "of today" + "of tomorrow", files)
        assertEquals(listOf("read-1", "read-2"), aside.list()!!.sorted())
    }

    @Test
    fun `one that ends the app each time isn't tried at every start, and isn't thrown away`() {
        fill(minutes = 700, files = 5, others = 3)
        val before = total(everything())
        store.close()
        val (page, rows) = someOf("minutes")
        LaidOut(file).damage(page)
        store = again()
        runCatching { content("minutes") }
        store.close()
        prefs().edit().putInt("tries", 3).commit()
        repeat(2) {
            store = again()
            assertEquals(it, total(everything()))
            assertEquals(State.NOT_YET, store.damaged.state.value)
            minute(it.toLong())
            store.close()
        }
        store.damaged.tryAgain()
        store = again()
        assertEquals(before - rows + 2, total(everything()))
        assertEquals(State.SOME_LOST, store.damaged.state.value)
    }

    @Test
    fun `an app that it ends counts each try`() {
        fill(minutes = 700, files = 5, others = 3)
        store.close()
        // With nothing noted, and the page that names the tables gone, it is the app that lays out the new file: here that ends it.
        prefs().edit().clear().commit()
        LaidOut(file).damage(1)
        DamagedHistory(context).run { onCorruption(opened { SQLiteDatabase.create(null) }) }
        fun next() = DamagedHistory(context).apply { mend { throw OutOfMemoryError() } }
        repeat(3) { assertThrows(OutOfMemoryError::class.java) { next() } }
        assertEquals(State.NOT_YET, next().state.value)
        assertEquals("it waits", listOf("1"), aside.list()!!.toList())
    }

    @Test
    fun `a file of an earlier version is brought over as it is, and then updated`() {
        fill(minutes = 700, files = 5, others = 3)
        val before = everything()
        // Version 18 empties the breathing for it to be worked out again, and what version 20 brought wasn't there yet.
        val empty = setOf("breathing", "cpap_days", "cpap_minutes", "cpap_settings")
        assertEquals(setOf(3), empty.map { before.getValue(it).size }.toSet())
        store.writableDatabase.before18()
        store.writableDatabase.version = 17
        store.close()
        val (page, rows) = someOf("minutes")
        LaidOut(file).damage(page)
        store = again()
        runCatching { content("minutes") }
        val after = everything()
        assertEquals(HealthStore.SCHEMA_VERSION, store.readableDatabase.version)
        assertEquals(before.mapValues { (table, all) -> all.size - when (table) { "minutes" -> rows; in empty -> 3; else -> 0 } }, after.mapValues { it.value.size })
    }

    @Test
    fun `a page that only the file has wrong is found, and one that nobody can read goes the same way`() {
        fill(minutes = 700, files = 5, others = 3)
        val before = total(everything())
        // The app has the good one in memory.
        val copy = File(context.cacheDir, "copy.db").also { file.copyTo(it, overwrite = true) }
        val (page, rows) = LaidOut(copy).rows("minutes").entries.first()
        LaidOut(file).damage(page)
        assertFalse(store.check())
        assertEquals(before - rows, total(everything()))
        assertTrue(store.check())
    }

    @Test
    fun `the daily look finds what nobody has read, and throws the old file away a month later`() {
        fill(minutes = 700, files = 5, others = 3)
        val before = total(everything())
        store.close()
        val (page, rows) = someOf("minutes")
        LaidOut(file).damage(page)
        store = again()
        val now = System.currentTimeMillis()
        HistoryCheck.look(store, now)
        assertEquals(before - rows, total(everything()))
        val old = File(file.path + ".damaged/read-1/health.db")
        HistoryCheck.look(store, now + TimeUnit.DAYS.toMillis(HistoryCheck.KEPT_DAYS - 1))
        assertTrue("it may still be read better", old.isFile)
        HistoryCheck.look(store, now + TimeUnit.DAYS.toMillis(HistoryCheck.KEPT_DAYS + 1))
        assertFalse(old.exists())
    }

    @Test
    fun `without room to mend it a file stays where it is as long as it can be read`() {
        fill(minutes = 700, files = 5, others = 3)
        val before = total(everything())
        store.close()
        // Only leads to others.
        LaidOut(file).damage(2)
        room = 0
        store = again()
        assertFalse(store.check())
        assertEquals(before, total(everything()))
        assertTrue("it doesn't go over the last copy", store.damaged.lacking)
        assertNull(store.damaged.state.value)
        room = Long.MAX_VALUE
        assertFalse(store.check())
        assertEquals(before, total(everything()))
        assertTrue(store.check())
        assertFalse(store.damaged.lacking)
    }

    /** [work] is done by another part of the app, until it ends or has to wait for something that this one holds. */
    private fun meanwhile(work: () -> Unit) = Thread(work).apply {
        start()
        while (isAlive && state != Thread.State.BLOCKED) Thread.sleep(1)
    }

    @Test
    fun `who comes for the history as its file is put aside gets the mended one`() {
        fill(minutes = 700, files = 5, others = 3)
        assertEquals(700, content("minutes").size)
        store.close()
        val (page, rows) = someOf("minutes")
        LaidOut(file).damage(page)
        var asks: (() -> Unit)? = null
        val watched = object : ContextWrapper(context) {
            // What is noted of the file goes with it: that is read in the middle of putting it aside.
            override fun getSharedPreferences(name: String?, mode: Int) = super.getSharedPreferences(name, mode).let { prefs ->
                object : SharedPreferences by prefs {
                    override fun getString(key: String?, otherwise: String?): String? {
                        asks.also { asks = null }?.invoke()
                        return prefs.getString(key, otherwise)
                    }
                }
            }
        }
        store = HealthStore(context, DamagedHistory(watched) { room })
        tables()
        var found: Result<Int>? = null
        var other: Thread? = null
        asks = { other = meanwhile { found = runCatching { content("minutes").size } } }
        assertTrue("the one that finds it gets an error", runCatching { content("minutes") }.isFailure)
        other!!.join()
        assertEquals(Result.success(700 - rows), found)
        assertEquals(State.SOME_LOST, store.damaged.state.value)
        assertEquals(listOf("read-1"), aside.list()!!.toList())
    }

    @Test
    fun `one that has a file open that was put aside has no say on the one in its place`() {
        fill(minutes = 700, files = 5, others = 3)
        store.close()
        val (page, rows) = someOf("minutes")
        LaidOut(file).damage(page)
        tables()
        val first = store.readableDatabase
        val late = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE, store.damaged)
        assertTrue(runCatching { content("minutes") }.isFailure)
        // Another reader of the first one comes to the same page.
        store.damaged.onCorruption(first)
        assertEquals(listOf("1"), aside.list()!!.toList())
        assertEquals(700 - rows, content("minutes").size)
        assertTrue(runCatching { late.rawQuery("SELECT * FROM minutes", null).use { it.each { getLong(0) } } }.isFailure)
        assertFalse(late.isOpen)
        assertFalse("nothing has to be mended again", store.damaged.waits)
        assertEquals(700 - rows, content("minutes").size)
        assertEquals(State.SOME_LOST, store.damaged.state.value)
        assertTrue(store.damaged.reread)
        assertEquals(listOf("read-1"), aside.list()!!.toList())
        // The new one is looked after as the first was.
        store.close()
        LaidOut(file).damage(someOf("minutes").first)
        assertTrue(everything().getValue("minutes").size in 1 until 700 - rows)
        assertEquals(setOf("read-1", "read-2"), aside.list()!!.toSet())
    }

    /** What an app that ends right now would find when it starts again. */
    private fun written() = File(context.dataDir, "shared_prefs/damaged_history.xml").takeIf { it.isFile }?.readText().orEmpty()

    @Test
    fun `what is noted of a damage outlives an app that ends with it`() {
        fill(minutes = 700, files = 5, others = 3)
        store.close()
        LaidOut(file).damage(someOf("minutes").first)
        assertTrue(runCatching { content("minutes") }.isFailure)
        assertTrue("the last copy on Google Drive is safe: ${written()}", "name=\"lacking\" value=\"true\"" in written())
        prefs().edit().putInt("tries", 3).commit()
        store.damaged.tryAgain()
        assertFalse("it wouldn't be tried again: ${written()}", "tries" in written())
    }

    /** Tables of every kind that SQLite has, in a file with pages of any size, that grew, shrank and got another column on the way. */
    private fun drawn(random: Random, map: Int) {
        file.parentFile!!.deleteRecursively()
        file.parentFile!!.mkdirs()
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
            db.execSQL("PRAGMA page_size = ${512 shl random.nextInt(8)}")
            db.execSQL("PRAGMA auto_vacuum = $map")
            db.beginTransaction()
            db.execSQL("CREATE TABLE plain (a INTEGER, b TEXT, c BLOB, d REAL, UNIQUE (a, b))")
            db.execSQL("CREATE TABLE numbered (id INTEGER PRIMARY KEY, a INTEGER, b TEXT, c BLOB, d REAL)")
            db.execSQL("CREATE TABLE counted (id INTEGER PRIMARY KEY AUTOINCREMENT, a INTEGER, b TEXT, c BLOB, d REAL)")
            db.execSQL("CREATE TABLE keyed (c BLOB, a INTEGER NOT NULL, d REAL, b TEXT NOT NULL, PRIMARY KEY (b, a)) WITHOUT ROWID")
            val named = listOf("plain", "numbered", "counted", "keyed")
            fun any(): Array<Any?> = arrayOf(
                listOf(0L, 1L, -1L, random.nextLong(), random.nextLong() shr random.nextInt(64)).random(random), "é".repeat(random.nextInt(12)) + random.nextInt(),
                if (random.nextInt(4) == 0) null else random.nextBytes(random.nextInt(1 shl random.nextInt(13))), listOf(0.0, 3.0, random.nextDouble(), -1e300).random(random),
            )
            val steps = random.nextInt(400)
            repeat(steps) { step ->
                val table = named.random(random)
                if (step == steps / 2) named.forEach { db.execSQL("ALTER TABLE $it ADD COLUMN later INTEGER NOT NULL DEFAULT 7") }
                when (random.nextInt(10)) {
                    0 -> db.execSQL("DELETE FROM $table WHERE a % 5 = ${random.nextInt(5)}")
                    1 -> db.execSQL("UPDATE $table SET c = ? WHERE a % 3 = 1", arrayOf(any()[2]))
                    2 -> db.execSQL("UPDATE OR IGNORE $table SET a = ? WHERE a % 7 = 1", arrayOf(any()[0]))
                    else -> db.execSQL("INSERT OR REPLACE INTO $table (a, b, c, d) VALUES (?, ?, ?, ?)", any())
                }
            }
            db.setTransactionSuccessful()
            db.endTransaction()
            db.version = HealthStore.SCHEMA_VERSION
        }
        prefs().edit().clear().commit()
        store = again()
    }

    private fun lives(vararg seeds: Int) = seeds.forEach { seed ->
        val random = Random(seed)
        drawn(random, map = random.nextInt(3))
        val before = everything()
        store.damaged.onCorruption(store.writableDatabase)
        assertEquals("SEED $seed: nothing was damaged", before, everything())
        assertNull("SEED $seed", store.damaged.state.value)
        store.close()
        if (total(before) == 0) return@forEach

        drawn(Random(seed), map = 1 + seed % 2)
        val whole = everything()
        store.close()
        val laid = LaidOut(file)
        val rows = whole.keys.map(laid::rows).fold(emptyMap<Int, Int>()) { all, more -> all + more }
        val hit = List(1 + random.nextInt(3)) { 1 + random.nextInt(laid.pages) }.distinct()
        val zeros = hit.filter { page ->
            val kind = random.nextInt(4)
            laid.damage(page) { if (kind == 0) 0 else if (kind == 1) -1 else random.nextInt().toByte() }
            kind == 0
        }
        store = again()
        store.check()
        val after = everything()
        val told = "SEED $seed: pages $hit of ${laid.pages}, ${hit.map(rows::get)}"
        val strange = after.flatMap { (table, all) -> all - whole.getValue(table).toSet() }
        assertTrue("$told: $strange", strange.size <= zeros.count { it !in rows })
        val lost = total(whole) - total(after)
        val least = hit.sumOf { rows[it] ?: 0 }
        // Two pages that tell of the same others may be all there is to find those by.
        if (hit.size == 1 || hit.none { laid.isMap(it) }) assertTrue("$told: $lost", lost in least..least + hit.size) else assertTrue("$told: $lost", lost >= least)
        // Whether a table was empty can't be told once its only page is gone.
        if (lost > 0 || hit.none { rows[it] == 0 }) assertEquals(told, lost > 0, store.damaged.state.value != null)
        assertTrue(told, store.check())
        store.close()
    }

    @Test
    fun `whatever is in a file, all that isn't damaged is brought over as it was`() = lives(*IntArray(40) { it })
}
