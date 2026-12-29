package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.AppsInFront
import club.touchtech.openmemeband.protocol.discovery.LifeMoments
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Call
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Message
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Played
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Stay
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Used
import club.touchtech.openmemeband.protocol.discovery.LifeThing
import club.touchtech.openmemeband.protocol.discovery.StayPoints
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What goes on around the person on this phone, to hold their pulse against: who wrote, what played, which apps were in front and where the phone stopped.
 * Android forgets all of it within days or never keeps it. The calendar and the calls of the phone stay where they are.
 *
 * It is the most private thing the app has, and stays on this phone: out of the backups, the exports, the logs, what other apps can read and what an assistant
 * is told. What somebody wrote, which song it was and the way between two places aren't kept at all.
 */
class MomentLog internal constructor(context: Context) : SQLiteOpenHelper(context, "moments.db", null, 1) {
    private val _changes = MutableStateFlow(0L)

    /** Bumps when the person changes something here. What is noted meanwhile says nothing before the band has given the pulse of that time. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    /** To write over what is deleted, and not only let go of it. Android's own database does so by itself; another that a maker put there may not. */
    override fun onConfigure(db: SQLiteDatabase) {
        db.rawQuery("PRAGMA secure_delete = ON", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) = TABLES.forEach(db::execSQL)

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /** The same one again changes nothing: an app may show it more than once. */
    fun message(app: String, one: Message) {
        if (!erased(one.at)) insert("messages", SQLiteDatabase.CONFLICT_IGNORE, "at" to one.at, "app" to app, "who" to one.who, "crowd" to if (one.crowd) 1 else 0)
    }

    /** In another app than that of the phone. */
    fun call(app: String, one: Call) {
        if (!erased(one.span.start)) spanned("calls", one.span, "app" to app, "who" to one.who)
    }

    /** What plays is noted as it goes on, with a later end each time. */
    fun played(app: String, one: Played) {
        if (!erased(one.span.start)) spanned("played", one.span, "app" to app, "artist" to one.artist)
    }

    /** The [new] times in apps, all of them or none, and [again] is from when on to read the next time. */
    fun used(new: List<Used>, again: Long) = writableDatabase.together {
        new.forEach { spanned("apps", it.span, "app" to it.app) }
        mark(APPS_READ, again)
    }

    /** From when on the changes of apps are still to be read. Null before the first time. */
    fun appsReadUntil(): Long? = mark(APPS_READ)

    /**
     * Where the phone was found. A stop that is [over][StayPoints.Stop.over] becomes a visit to a place, and of the way to it and from it nothing is left.
     */
    fun found(fix: StayPoints.Fix) = writableDatabase.together {
        insert("fixes", SQLiteDatabase.CONFLICT_REPLACE, "at" to fix.at, "lat" to fix.lat, "lon" to fix.lon, "off_m" to fix.within)
        val stops = StayPoints.of(read("SELECT at, lat, lon, off_m FROM fixes ORDER BY at") { StayPoints.Fix(it.getLong(0), it.getDouble(1), it.getDouble(2), it.getDouble(3)) })
        for (stop in stops) if (stop.over) {
            val place = StayPoints.placeOf(stop.lat, stop.lon, places().map { it.at })?.id ?: insert("places", SQLiteDatabase.CONFLICT_ABORT, "lat" to stop.lat, "lon" to stop.lon)
            if (!isLeftOut(LifeThing.Group.PLACE, place.toString())) insert("visits", SQLiteDatabase.CONFLICT_REPLACE, "start" to stop.span.start, "end_ts" to stop.span.end, "place" to place)
        }
        // Kept is only what may still become part of a stop.
        val last = stops.lastOrNull()
        delete("fixes", "at < ?", if (last?.over == false) last.span.start else maxOf(last?.span?.end?.plus(1) ?: 0, fix.at - WAY_S))
    }

    /** Where the phone was found on the way, once nobody looks any more. */
    fun forgetWay() = delete("fixes", null).let {}

    /** A place that the phone stopped at, and what the person calls it. */
    data class Place(val at: StayPoints.Place, val name: String?)

    fun places(): List<Place> = read("SELECT id, lat, lon, name FROM places ORDER BY id") { Place(StayPoints.Place(it.getLong(0), it.getDouble(1), it.getDouble(2)), it.getString(3)) }

    fun namePlace(id: Long, name: String?) {
        writableDatabase.update("places", ContentValues().apply { put("name", name?.trim()?.ifEmpty { null }) }, "id = ?", arrayOf(id.toString()))
        changed()
    }

    fun messages(): List<Message> = read("SELECT at, who, crowd FROM messages ORDER BY at") { Message(it.getLong(0), it.getString(1), it.getInt(2) == 1) }

    fun calls(): List<Call> = read("SELECT start, end_ts, who FROM calls ORDER BY start") { Call(Span(it.getLong(0), it.getLong(1)), it.getString(2)) }

    fun played(): List<Played> = read("SELECT start, end_ts, artist FROM played ORDER BY start") { Played(Span(it.getLong(0), it.getLong(1)), it.getString(2)) }

    fun used(): List<Used> = read("SELECT start, end_ts, app FROM apps ORDER BY start") { Used(Span(it.getLong(0), it.getLong(1)), it.getString(2)) }

    fun stays(): List<Stay> = read("SELECT start, end_ts, place FROM visits ORDER BY start") { Stay(Span(it.getLong(0), it.getLong(1)), it.getLong(2)) }

    /** What the person wants to have nothing to do with their pulse, by the [key][LifeThing.key] it has in each [group]. */
    data class LeftOut(val group: LifeThing.Group, val key: String, val name: String)

    fun leftOut(): List<LeftOut> = read("SELECT kind, key, name FROM left_out ORDER BY name") { row ->
        LifeThing.Group.entries.firstOrNull { it.name == row.getString(0) }?.let { LeftOut(it, row.getString(1), row.getString(2)) }
    }.filterNotNull()

    fun isLeftOut(group: LifeThing.Group, key: String): Boolean = count("SELECT COUNT(*) FROM left_out WHERE kind = ? AND key = ?", group.name, key) > 0

    /** Forgets all that was noted of it, and notes nothing of it from now on. */
    fun leaveOut(one: LeftOut) {
        writableDatabase.together {
            insert("left_out", SQLiteDatabase.CONFLICT_REPLACE, "kind" to one.group.name, "key" to one.key, "name" to one.name)
            when (one.group) {
                LifeThing.Group.PERSON -> {
                    forget("messages", "who", one.key)
                    forget("calls", "who", one.key)
                }
                LifeThing.Group.ARTIST -> forget("played", "artist", one.key)
                LifeThing.Group.APP -> delete("apps", "app = ?", one.key)
                // The place itself stays, to know it when the phone is there again.
                LifeThing.Group.PLACE -> delete("visits", "place = ?", one.key)
                // The calendar isn't the app's.
                LifeThing.Group.MEETING, LifeThing.Group.GENERAL -> Unit
            }
        }
        tidy()
        changed()
    }

    fun takeBack(one: LeftOut) {
        delete("left_out", "kind = ? AND key = ?", one.group.name, one.key)
        changed()
    }

    /** How much there is of each, and since when. */
    data class Noted(val messages: Int, val calls: Int, val played: Int, val apps: Int, val visits: Int, val since: Long?) {
        val any: Boolean get() = messages + calls + played + apps + visits > 0
    }

    fun noted(): Noted = Noted(
        count("SELECT COUNT(*) FROM messages"), count("SELECT COUNT(*) FROM calls"), count("SELECT COUNT(*) FROM played"), count("SELECT COUNT(*) FROM apps"),
        count("SELECT COUNT(*) FROM visits"), SPANNED.mapNotNull { (table, first) -> read("SELECT MIN($first) FROM $table") { it.long(0) }.single() }.minOrNull(),
    )

    /**
     * All of it but what was [left out][leaveOut], which would otherwise come back. So would what is from before [now] and still to be found on the phone: the
     * time in apps, that Android has for some days, and the messages that wait to be read.
     */
    fun erase(now: Long) {
        writableDatabase.together {
            (SPANNED.map { it.first } + listOf("fixes", "places")).forEach { this@MomentLog.delete(it, null) }
            this@MomentLog.delete("left_out", "kind = ?", LifeThing.Group.PLACE.name) // of places that aren't known any more
            mark(APPS_READ, now)
            mark(ERASED, now)
        }
        tidy()
        changed()
    }

    /** Whether all that was known of [at] was [erased][erase]. A clock that was ahead then would leave nothing to be noted for as long. */
    private fun erased(at: Long): Boolean = mark(ERASED)?.let { at < it && it <= System.currentTimeMillis() / 1000 } == true

    /** What is over since before [oldest] says nothing of the person as they are now, nor does a place where they haven't been since. */
    fun prune(oldest: Long) = writableDatabase.together {
        for ((table, first) in SPANNED) this@MomentLog.delete(table, "$first < ?", oldest)
        execSQL("DELETE FROM places WHERE name IS NULL AND id NOT IN (SELECT place FROM visits) AND CAST(id AS TEXT) NOT IN (SELECT key FROM left_out WHERE kind = ?)", arrayOf(LifeThing.Group.PLACE.name))
    }

    private fun forget(table: String, column: String, key: String) {
        val names = read("SELECT DISTINCT $column FROM $table WHERE $column IS NOT NULL") { it.getString(0) }.filter { LifeMoments.keyOf(it) == key }
        names.forEach { delete(table, "$column = ?", it) }
    }

    /** What was deleted is still in the file of the last changes until that one begins anew. */
    private fun tidy() {
        runCatching { writableDatabase.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() } }
    }

    private fun changed() = _changes.update { it + 1 }

    private fun mark(name: String): Long? = read("SELECT value FROM marks WHERE name = ?", name) { it.getLong(0) }.firstOrNull()

    private fun mark(name: String, value: Long) {
        insert("marks", SQLiteDatabase.CONFLICT_REPLACE, "name" to name, "value" to value)
    }

    private fun spanned(table: String, span: Span, vararg more: Pair<String, Any?>) {
        insert(table, SQLiteDatabase.CONFLICT_REPLACE, "start" to span.start, "end_ts" to span.end, *more)
    }

    private fun insert(table: String, conflict: Int, vararg values: Pair<String, Any?>): Long =
        writableDatabase.insertWithOnConflict(table, null, ContentValues().apply {
            for ((name, value) in values) when (value) {
                null -> putNull(name)
                is Long -> put(name, value)
                is Int -> put(name, value)
                is Double -> put(name, value)
                else -> put(name, value.toString())
            }
        }, conflict)

    private fun delete(table: String, where: String?, vararg args: Any) = writableDatabase.delete(table, where, Array(args.size) { args[it].toString() })

    private fun <T> read(sql: String, vararg args: String, row: (android.database.Cursor) -> T): List<T> = readableDatabase.rawQuery(sql, args).use { it.map(row) }

    private fun count(sql: String, vararg args: String): Int = read(sql, *args) { it.getInt(0) }.single()

    private inline fun SQLiteDatabase.together(work: SQLiteDatabase.() -> Unit) {
        beginTransaction()
        try {
            work()
            setTransactionSuccessful()
        } finally {
            endTransaction()
        }
    }

    companion object {
        /** How long a fix is kept that belongs to no stop yet. Less than [StayPoints.LEAST_S] would miss one. */
        internal const val WAY_S = 40 * 60L
        private const val APPS_READ = "apps_read"
        private const val ERASED = "erased"

        private val TABLES = listOf(
            "CREATE TABLE messages (at INTEGER NOT NULL, app TEXT NOT NULL, who TEXT NOT NULL, crowd INTEGER NOT NULL, PRIMARY KEY (at, app, who)) WITHOUT ROWID",
            "CREATE TABLE calls (start INTEGER NOT NULL, end_ts INTEGER NOT NULL, app TEXT NOT NULL, who TEXT, PRIMARY KEY (start, app))",
            "CREATE TABLE played (start INTEGER NOT NULL, end_ts INTEGER NOT NULL, app TEXT NOT NULL, artist TEXT, PRIMARY KEY (start, app))",
            "CREATE TABLE apps (start INTEGER NOT NULL, end_ts INTEGER NOT NULL, app TEXT NOT NULL, PRIMARY KEY (start, app)) WITHOUT ROWID",
            "CREATE TABLE fixes (at INTEGER PRIMARY KEY, lat REAL NOT NULL, lon REAL NOT NULL, off_m REAL NOT NULL)",
            "CREATE TABLE places (id INTEGER PRIMARY KEY AUTOINCREMENT, lat REAL NOT NULL, lon REAL NOT NULL, name TEXT)",
            "CREATE TABLE visits (start INTEGER PRIMARY KEY, end_ts INTEGER NOT NULL, place INTEGER NOT NULL)",
            "CREATE TABLE left_out (kind TEXT NOT NULL, key TEXT NOT NULL, name TEXT NOT NULL, PRIMARY KEY (kind, key))",
            "CREATE TABLE marks (name TEXT PRIMARY KEY, value INTEGER NOT NULL)",
        )

        /** Those with what was noted by its time, and the column of that. */
        private val SPANNED = listOf("messages" to "at", "calls" to "start", "played" to "start", "apps" to "start", "visits" to "start")

        @Volatile
        private var instance: MomentLog? = null

        fun get(context: Context): MomentLog = instance ?: synchronized(this) { instance ?: MomentLog(context.applicationContext).also { instance = it } }
    }
}
