package club.touchtech.openmemeband.health

import android.content.Context
import android.util.AtomicFile
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.BestTimes
import club.touchtech.openmemeband.protocol.activity.BestTimes.Distance
import club.touchtech.openmemeband.protocol.activity.BestTimes.Time
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * The best times of each workout over the usual distances. A route is thousands of places, so each is read once, and what it gave stays in
 * `cache/route-times.json`. Losing that costs no more than reading them again.
 */
internal class RouteTimes(context: Context, private val store: HealthStore) {
    /** The best times of each workout, by when it began. While routes are still [unread], one of those may have a better one. */
    data class Found(val of: Map<Long, List<Time>>, val unread: Int = 0)

    /** What a route gave when it was the one that [mark] tells. */
    private class Kept(val mark: String, val times: List<Time>)

    private val file = AtomicFile(File(context.cacheDir, FILE))
    private val lock = Mutex()
    private var read: MutableMap<Long, Kept>? = null

    /** The times of [workouts], which are all that there are, and again when a route comes. With many to read, it tells how many are left as it goes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun of(workouts: List<HealthStore.Workout>): Flow<Found> = store.changes.map { marks(workouts) }.distinctUntilChanged().transformLatest { marks ->
        val left = lock.withLock {
            if (kept().keys.retainAll(marks.keys)) save()
            workouts.filter { w -> marks[w.start]?.let { it != kept()[w.start]?.mark } == true }
        }
        left.forEachIndexed { i, w ->
            if (left.size > FEW && i % FEW == 0) emit(Found(known(), left.size - i))
            lock.withLock {
                val mark = marks.getValue(w.start)
                // Another page may have read it meanwhile.
                if (kept()[w.start]?.mark != mark) kept()[w.start] = Kept(mark, w.way(store.route(w.start))?.let { BestTimes.of(it, Sports.of(w).pace) }.orEmpty())
                if (i == left.lastIndex || i % FEW == FEW - 1) save()
            }
        }
        emit(Found(known()))
    }.flowOn(Dispatchers.IO)

    /** Tests make other routes for the same hours. */
    internal suspend fun forget() = lock.withLock {
        read = null
        file.delete()
    }

    /** What tells the route of each workout from another one, and the distance that it is drawn to. Without those that can have no best time. */
    private fun marks(workouts: List<HealthStore.Workout>): Map<Long, String> {
        val routes = store.kept("route marks") { store.routeMarks() }
        return workouts.mapNotNull { w ->
            val sport = Sports.of(w)
            val route = routes[w.start]?.takeIf { sport.timed && Sports.hasRoute(w) } ?: return@mapNotNull null
            val metres = w.shownDistance()?.takeIf { it >= if (sport.pace) SHORTEST_ON_FOOT else SHORTEST } ?: return@mapNotNull null
            w.start to "$VERSION $route $metres ${w.end} ${sport.pace}"
        }.toMap()
    }

    private suspend fun known(): Map<Long, List<Time>> = lock.withLock { kept().mapValues { it.value.times } }

    private fun kept(): MutableMap<Long, Kept> = read ?: open().also { read = it }

    private fun open(): MutableMap<Long, Kept> = runCatching {
        val root = JSONObject(file.readFully().decodeToString())
        root.keys().asSequence().associateTo(HashMap()) { start ->
            val one = root.getJSONObject(start)
            val times = one.getJSONArray("times")
            start.toLong() to Kept(one.getString("mark"), List(times.length()) { i -> times.getJSONArray(i).let { Time(Distance.valueOf(it.getString(0)), it.getInt(1), it.getInt(2), if (it.isNull(3)) null else it.getInt(3)) } })
        }
    }.getOrDefault(HashMap())

    private fun save() {
        val root = JSONObject()
        kept().forEach { (start, one) ->
            val times = JSONArray()
            one.times.forEach { times.put(JSONArray().put(it.distance.name).put(it.seconds).put(it.start).put(it.drop ?: JSONObject.NULL)) }
            root.put(start.toString(), JSONObject().put("mark", one.mark).put("times", times))
        }
        runCatching {
            val out = file.startWrite()
            runCatching { out.write(root.toString().toByteArray()) }.onSuccess { file.finishWrite(out) }.onFailure { file.failWrite(out) }.getOrThrow()
        }.onFailure { LogBook.w("Best times not kept (${it.javaClass.simpleName})") }
    }

    companion object {
        const val FILE = "route-times.json"

        /** Goes up when the way of a route or its best times are found in another manner. */
        private const val VERSION = 1

        /** So many routes are read without a word, and after each so many what was found is kept. */
        private const val FEW = 10

        private val SHORTEST_ON_FOOT = Distance.entries.filter { it.onFoot }.minOf { it.metres }
        private val SHORTEST = Distance.entries.filter { !it.onFoot }.minOf { it.metres }
    }
}
