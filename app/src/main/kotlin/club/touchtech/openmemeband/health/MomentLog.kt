package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import club.touchtech.openmemeband.diagnostics.LogBook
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
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * What goes on around the person on this phone, to hold their pulse against: who wrote, what played, which apps were in front and where the phone stopped.
 * Android forgets all of it within days or never keeps it. The calendar and the calls of the phone stay where they are.
 *
 * It is the most private thing the app has, and stays on this phone: out of the backups, the exports, the logs, what other apps can read and what an assistant
 * is told. What somebody wrote, which song it was and the way between two places aren't kept at all.
 *
 * What the phone notes and what the person decides about it are apart. A note that a full phone has no room for is lost, and does no harm. A decision waits
 * there until it can be written, as all that somebody chooses in the app.
 */
class MomentLog internal constructor(private val context: Context) : SQLiteOpenHelper(context, "moments.db", null, 1) {
    private val choices = JsonFile("moment_choices.json")

    /** What the person calls the places, by their number, what is to be left out, and until when all was [erased][erase]. */
    private class Choices(val names: Map<Long, String>, val leftOut: List<LeftOut>, val erased: Long?) {
        /** The places that are known by more than the visits there. */
        val places: Set<Long> = names.keys + leftOut.filter { it.group == LifeThing.Group.PLACE }.mapNotNull { it.key.toLongOrNull() }
    }

    private val chosen = choices.kept { root ->
        val names = root.optJSONObject(NAMES) ?: JSONObject()
        Choices(
            names.keys().asSequence().mapNotNull { id -> id.toLongOrNull()?.let { it to names.getString(id) } }.toMap(),
            root.objects(LEFT_OUT) { LeftOut(LifeThing.Group.valueOf(it.getString("group")), it.getString("key"), it.getString("name")) },
            root.longOrNull(ERASED),
        )
    }

    private val choice: Choices get() = chosen(context)

    /** Bumps when the person changes something here. What is noted meanwhile says nothing before the band has given the pulse of that time. */
    val changes: StateFlow<Long> = choices.changes

    /** To write over what is deleted, and not only let go of it. Android's own database does so by itself; another that a maker put there may not. */
    override fun onConfigure(db: SQLiteDatabase) {
        db.rawQuery("PRAGMA secure_delete = ON", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        TABLES.forEach(db::execSQL)
        // An earlier file was lost, and what the person chose goes by the numbers of its places. None of those may come to mean another place.
        choice.places.maxOrNull()?.let { db.execSQL("INSERT INTO sqlite_sequence (name, seq) VALUES ('places', ?)", arrayOf(it)) }
    }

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
    fun appsReadUntil(): Long? = listed("SELECT value FROM marks WHERE name = ?", APPS_READ) { it.getLong(0) }.firstOrNull() ?: choice.erased

    /**
     * Where the phone was found. A stop that is [over][StayPoints.Stop.over] becomes a visit to a place, and of the way to it and from it nothing is left.
     */
    fun found(fix: StayPoints.Fix) = writableDatabase.together {
        insert("fixes", SQLiteDatabase.CONFLICT_REPLACE, "at" to fix.at, "lat" to fix.lat, "lon" to fix.lon, "off_m" to fix.within)
        val stops = StayPoints.of(read("SELECT at, lat, lon, off_m FROM fixes ORDER BY at") { StayPoints.Fix(it.getLong(0), it.getDouble(1), it.getDouble(2), it.getDouble(3)) })
        for (stop in stops) if (stop.over) {
            val known = read("SELECT id, lat, lon FROM places", row = ::placeAt)
            val place = StayPoints.placeOf(stop.lat, stop.lon, known)?.id ?: insert("places", SQLiteDatabase.CONFLICT_ABORT, "lat" to stop.lat, "lon" to stop.lon)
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

    fun places(): List<Place> = choice.names.let { names -> listed("SELECT id, lat, lon FROM places ORDER BY id", row = ::placeAt).map { Place(it, names[it.id]) } }

    private fun placeAt(row: Cursor) = StayPoints.Place(row.getLong(0), row.getDouble(1), row.getDouble(2))

    fun namePlace(id: Long, name: String?) = choices.edit(context) { root ->
        val names = root.optJSONObject(NAMES) ?: JSONObject()
        val new = name.orEmpty().trim()
        root.put(NAMES, if (new.isEmpty()) names.apply { remove("$id") } else names.put("$id", new))
    }

    fun messages(): List<Message> = listed("SELECT at, who, crowd FROM messages ORDER BY at") { Message(it.getLong(0), it.getString(1), it.getInt(2) == 1) }

    fun calls(): List<Call> = listed("SELECT start, end_ts, who FROM calls ORDER BY start") { Call(Span(it.getLong(0), it.getLong(1)), it.getString(2)) }

    fun played(): List<Played> = listed("SELECT start, end_ts, artist FROM played ORDER BY start") { Played(Span(it.getLong(0), it.getLong(1)), it.getString(2)) }

    fun used(): List<Used> = listed("SELECT start, end_ts, app FROM apps ORDER BY start") { Used(Span(it.getLong(0), it.getLong(1)), it.getString(2)) }

    fun stays(): List<Stay> = listed("SELECT start, end_ts, place FROM visits ORDER BY start") { Stay(Span(it.getLong(0), it.getLong(1)), it.getLong(2)) }

    /** What the person wants to have nothing to do with their pulse, by the [key][LifeThing.key] it has in each [group]. */
    data class LeftOut(val group: LifeThing.Group, val key: String, val name: String)

    fun leftOut(): List<LeftOut> = choice.leftOut.sortedBy { it.name }

    fun isLeftOut(group: LifeThing.Group, key: String): Boolean = choice.leftOut.any { it.group == group && it.key == key }

    /** Forgets all that was noted of it, and notes nothing of it from now on. */
    fun leaveOut(one: LeftOut) {
        try {
            writableDatabase.together { forget(one) }
            tidy()
        } catch (e: SQLiteException) {
            // A full phone has no room to delete either. Nothing of it is shown any more, and it goes with the next [prune].
            failed(e)
        }
        choices.edit(context) { it.putLeftOut(allBut(one) + one) }
    }

    fun takeBack(one: LeftOut) = choices.edit(context) { it.putLeftOut(allBut(one)) }

    private fun allBut(one: LeftOut) = choice.leftOut.filterNot { it.group == one.group && it.key == one.key }

    private fun JSONObject.putLeftOut(all: List<LeftOut>) {
        put(LEFT_OUT, JSONArray(all.map { JSONObject().put("group", it.group.name).put("key", it.key).put("name", it.name) }))
    }

    private fun forget(one: LeftOut) {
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

    /** How much there is of each, and since when. */
    data class Noted(val messages: Int, val calls: Int, val played: Int, val apps: Int, val visits: Int, val since: Long?) {
        val all: Int get() = messages + calls + played + apps + visits
        val any: Boolean get() = all > 0
    }

    fun noted(): Noted = Noted(
        count("messages"), count("calls"), count("played"), count("apps"), count("visits"),
        SPANNED.mapNotNull { (table, first) -> listed("SELECT MIN($first) FROM $table") { it.long(0) }.firstOrNull() }.minOrNull(),
    )

    /**
     * All of it but what was [left out][leaveOut], which would otherwise come back. So would what is from before [now] and still to be found on the phone: the
     * time in apps, that Android has for some days, and the messages that wait to be read.
     */
    fun erase(now: Long) {
        try {
            writableDatabase.together {
                (SPANNED.map { it.first } + listOf("fixes", "places")).forEach { this@MomentLog.delete(it, null) }
                mark(APPS_READ, now)
            }
            tidy()
        } catch (e: SQLiteException) {
            // To write over it takes room, which a full phone hasn't got. To take the file away takes none.
            failed(e)
            close()
            context.deleteDatabase(databaseName)
        }
        choices.edit(context) { root ->
            root.put(ERASED, now)
            // The numbers of the places say nothing any more.
            root.remove(NAMES)
            root.putLeftOut(choice.leftOut.filter { it.group != LifeThing.Group.PLACE })
        }
        choices.forgetDamaged(context)
    }

    /** How much was noted that began in [time], in Unix seconds. */
    fun count(time: LongRange): Int = SPANNED.sumOf { (table, first) ->
        listed("SELECT COUNT(*) FROM $table WHERE $first BETWEEN ? AND ?", "${time.first}", "${time.last}") { it.getInt(0) }.firstOrNull() ?: 0
    }

    /**
     * Only what began in [time], and the places where the phone was at no other. Returns how much that was, and nothing where a full phone has no room to
     * delete. Where [time] goes up to [now], what is still to be found on the phone doesn't come back either.
     */
    fun erase(now: Long, time: LongRange): Int {
        val gone = count(time)
        val upToNow = now in time
        try {
            writableDatabase.together {
                for ((table, first) in SPANNED + ("fixes" to "at")) this@MomentLog.delete(table, "$first BETWEEN ? AND ?", time.first, time.last)
                forgetPlaces()
                if (upToNow) mark(APPS_READ, now)
            }
            tidy()
        } catch (e: SQLiteException) {
            failed(e)
            return 0
        }
        choices.edit(context) { if (upToNow) it.put(ERASED, now) }
        return gone
    }

    /** Whether all that was known of [at] was [erased][erase]. A clock that was ahead then would leave nothing to be noted for as long. */
    private fun erased(at: Long): Boolean = choice.erased?.let { at < it && it <= System.currentTimeMillis() / 1000 } == true

    /** What is over since before [oldest] says nothing of the person as they are now, nor does a place where they haven't been since. */
    fun prune(oldest: Long) = writableDatabase.together {
        for ((table, first) in SPANNED) this@MomentLog.delete(table, "$first < ?", oldest)
        choice.leftOut.forEach(::forget)
        forgetPlaces()
    }

    /** Those with no visit left, unless the person named them or left them out. */
    private fun SQLiteDatabase.forgetPlaces() =
        execSQL("DELETE FROM places WHERE id NOT IN (SELECT place FROM visits) AND id NOT IN (${choice.places.joinToString()})")

    private fun forget(table: String, column: String, key: String) {
        val names = read("SELECT DISTINCT $column FROM $table WHERE $column IS NOT NULL") { it.getString(0) }.filter { LifeMoments.keyOf(it) == key }
        names.forEach { delete(table, "$column = ?", it) }
    }

    /** What was deleted is still in the file of the last changes until that one begins anew. */
    private fun tidy() {
        runCatching { writableDatabase.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() } }
    }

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

    private fun <T> read(sql: String, vararg args: String, row: (Cursor) -> T): List<T> = readableDatabase.rawQuery(sql, args).use { it.map(row) }

    /**
     * As [read], and nothing where that can't be: a full phone has no room for a new file, and [erase] may take this one away meanwhile. The page that asks
     * has more to show.
     */
    private fun <T> listed(sql: String, vararg args: String, row: (Cursor) -> T): List<T> = try {
        read(sql, *args, row = row)
    } catch (e: SQLiteException) {
        failed(e)
        emptyList()
    } catch (e: IllegalStateException) {
        failed(e)
        emptyList()
    }

    private fun count(table: String): Int = listed("SELECT COUNT(*) FROM $table") { it.getInt(0) }.firstOrNull() ?: 0

    private var lastFailure: Class<*>? = null

    /** Without its message, which could hold a name. And once, for a page asks for many things and again with every reading of the band. */
    private fun failed(error: RuntimeException) {
        if (error.javaClass != lastFailure) LogBook.w("What was noted around the person can't be read or changed: ${error.javaClass.simpleName}")
        lastFailure = error.javaClass
    }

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

        // In the file of the choices.
        private const val NAMES = "names"
        private const val LEFT_OUT = "leftOut"
        private const val ERASED = "erased"

        private val TABLES = listOf(
            "CREATE TABLE messages (at INTEGER NOT NULL, app TEXT NOT NULL, who TEXT NOT NULL, crowd INTEGER NOT NULL, PRIMARY KEY (at, app, who)) WITHOUT ROWID",
            "CREATE TABLE calls (start INTEGER NOT NULL, end_ts INTEGER NOT NULL, app TEXT NOT NULL, who TEXT, PRIMARY KEY (start, app))",
            "CREATE TABLE played (start INTEGER NOT NULL, end_ts INTEGER NOT NULL, app TEXT NOT NULL, artist TEXT, PRIMARY KEY (start, app))",
            "CREATE TABLE apps (start INTEGER NOT NULL, end_ts INTEGER NOT NULL, app TEXT NOT NULL, PRIMARY KEY (start, app)) WITHOUT ROWID",
            "CREATE TABLE fixes (at INTEGER PRIMARY KEY, lat REAL NOT NULL, lon REAL NOT NULL, off_m REAL NOT NULL)",
            "CREATE TABLE places (id INTEGER PRIMARY KEY AUTOINCREMENT, lat REAL NOT NULL, lon REAL NOT NULL)",
            "CREATE TABLE visits (start INTEGER PRIMARY KEY, end_ts INTEGER NOT NULL, place INTEGER NOT NULL)",
            "CREATE TABLE marks (name TEXT PRIMARY KEY, value INTEGER NOT NULL)",
        )

        /** Those with what was noted by its time, and the column of that. */
        private val SPANNED = listOf("messages" to "at", "calls" to "start", "played" to "start", "apps" to "start", "visits" to "start")

        @Volatile
        private var instance: MomentLog? = null

        fun get(context: Context): MomentLog = instance ?: synchronized(this) { instance ?: MomentLog(context.applicationContext).also { instance = it } }
    }
}
