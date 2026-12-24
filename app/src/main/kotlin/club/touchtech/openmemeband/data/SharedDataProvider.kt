package club.touchtech.openmemeband.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepScores
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.minutes
import club.touchtech.openmemeband.health.shownDistance
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.stages
import club.touchtech.openmemeband.health.stretches
import club.touchtech.openmemeband.health.told
import club.touchtech.openmemeband.health.whole
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.protocol.data.AccessGrant.Scope
import club.touchtech.openmemeband.protocol.data.AccessGrants
import java.time.ZoneId

/**
 * Read-only data for an app the user gave a key to: `content://<package>.shared/<steps|heart_rate|sleep|workouts>`,
 * with the key as the only selection argument and optional `from`/`to` (Unix seconds) in the address. Every try is
 * noted in [SharedAccess]; anything without a good key is refused. Routes, notes and cycle data are never offered.
 */
class SharedDataProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val context = context ?: throw IllegalStateException("not attached")
        val app = callingPackage ?: "uid ${Binder.getCallingUid()}"
        val identity = Binder.clearCallingIdentity()
        try {
            val now = System.currentTimeMillis() / 1000
            val scope = uri.pathSegments.singleOrNull()?.let { path -> Scope.entries.firstOrNull { it.name.lowercase() == path } }
            // The key goes in the arguments because addresses end up in logs.
            val decision = AccessGrants.decide(SharedAccess.grants(context), selectionArgs?.singleOrNull(), scope, now)
            fun note(rows: Int) = SharedAccess.note(context, AccessGrants.Read(now, decision.grant?.id, app, scope, decision.outcome, rows))
            val grant = decision.grant
            if (decision.outcome != AccessGrants.Outcome.ALLOWED || scope == null || grant == null) {
                note(0)
                throw SecurityException("Health Traxk: ${decision.outcome.name}")
            }
            val range = AccessGrants.range(grant, uri.time("from"), uri.time("to"), now, if (scope in BY_MINUTE) MONTH_S else YEAR_S)
            val rows = rows(HealthStore.get(context), scope, range)
            note(rows.count)
            return rows
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    private fun Uri.time(name: String) = getQueryParameter(name)?.toLongOrNull()

    private fun rows(store: HealthStore, scope: Scope, range: LongRange?): MatrixCursor {
        val from = range?.first ?: 0L
        val to = range?.let { it.last + 1 } ?: 0L
        return when (scope) {
            Scope.STEPS -> MatrixCursor(arrayOf("time", "steps")).apply {
                if (range != null) store.minutes(from, to).forEach { m -> m.steps?.let { addRow(arrayOf<Any?>(m.time, it)) } }
            }
            Scope.HEART_RATE -> MatrixCursor(arrayOf("time", "bpm")).apply {
                if (range != null) store.minutes(from, to).forEach { m -> m.hr?.takeIf { it > 0 }?.let { addRow(arrayOf<Any?>(m.time, it)) } }
            }
            Scope.SLEEP -> MatrixCursor(arrayOf("start", "end", "nap", "deep_min", "light_min", "rem_min", "awake_min", "score")).apply {
                if (range != null) {
                    // The nights before count in how regular one was.
                    val sleeps = store.sleeps(from - BEFORE_S, to)
                    val scores = sleeps.byDay(ZoneId.systemDefault()).flatMap { day ->
                        val score = day.whole { store.stages(it) }.let { SleepScores.of(it.session, it.stages, sleeps)?.value }
                        day.stretches.map { it.start to score }
                    }.toMap()
                    sleeps.filter { it.start >= from }.forEach {
                        addRow(arrayOf<Any?>(it.start, it.end, if (it.nap) 1 else 0, it.deepMin, it.lightMin, it.remMin, it.awakeMin, it.score ?: scores[it.start]))
                    }
                }
            }
            Scope.WORKOUTS -> MatrixCursor(arrayOf("start", "end", "sport", "distance_m", "kcal", "avg_hr", "max_hr")).apply {
                if (range != null) {
                    store.workoutsIn(from, to).filter { it.start in range }.map(store::told).forEach {
                        addRow(arrayOf<Any?>(it.start, it.end, it.sport, it.shownDistance(), it.kcal, it.avgHr, it.maxHr))
                    }
                }
            }
        }
    }

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri = refuse()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = refuse()

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = refuse()

    private fun refuse(): Nothing = throw UnsupportedOperationException("read only")

    private companion object {
        const val MONTH_S = 31 * 86_400L
        const val YEAR_S = 366 * 86_400L

        /** The night before the first one asked for, and what a correction can move it. */
        const val BEFORE_S = 3 * 86_400L
        val BY_MINUTE = setOf(Scope.STEPS, Scope.HEART_RATE)
    }
}
