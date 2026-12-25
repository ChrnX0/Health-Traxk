package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.SelfTrial
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the user told the Discoveries screen: which past alerts had a reason, and the trials on themselves.
 * The nights themselves are never copied here. Included in app backups.
 */
internal object DiscoveryStore {
    /** [factor] is a diary key ([SleepDiaryStore.Factor]) or the user's own words. [notFollowed] are waking days. */
    data class Trial(val id: String, val factor: String, val plan: SelfTrial.Plan, val notFollowed: Set<Long> = emptySet())

    data class Saved(
        /** By the first day of the alert. */
        val reasons: Map<Long, Boolean> = emptyMap(),
        /** Oldest first. */
        val trials: List<Trial> = emptyList(),
    )

    private const val REASONS = "reasons"
    private const val TRIALS = "trials"
    private const val FACTOR_MAX = 60

    private val file = JsonFile("discoveries.json")
    val changes: StateFlow<Long> = file.changes

    fun read(context: Context): Saved {
        val root = file.read(context)
        val reasons = root.optJSONObject(REASONS) ?: JSONObject()
        return Saved(
            reasons.keys().asSequence().mapNotNull { key -> key.toLongOrNull()?.let { it to reasons.optBoolean(key) } }.toMap(),
            root.objects(TRIALS, ::trial),
        )
    }

    /** [hadReason] null takes the answer back. */
    fun setReason(context: Context, day: Long, hadReason: Boolean?) = file.edit(context) { root ->
        val reasons = root.optJSONObject(REASONS) ?: JSONObject().also { root.put(REASONS, it) }
        if (hadReason == null) reasons.remove(day.toString()) else reasons.put(day.toString(), hadReason)
    }

    private fun reasonsIn(context: Context, fromDay: Long, toDay: Long) = read(context).reasons.keys.filter { it in fromDay..toDay }

    /** How many answers [deleteReasons] would delete. */
    fun countReasons(context: Context, fromDay: Long, toDay: Long): Int = reasonsIn(context, fromDay, toDay).size

    fun deleteReasons(context: Context, fromDay: Long, toDay: Long): Int {
        val gone = reasonsIn(context, fromDay, toDay)
        if (gone.isNotEmpty()) file.edit(context) { root -> root.optJSONObject(REASONS)?.let { r -> gone.forEach { r.remove(it.toString()) } } }
        return gone.size
    }

    fun save(context: Context, trial: Trial) = file.edit(context) { root ->
        val others = root.objects(TRIALS) { it }
        val at = others.indexOfFirst { it.optString("id") == trial.id }
        val all = if (at < 0) others + json(trial) else others.toMutableList().apply { set(at, json(trial)) }
        root.put(TRIALS, JSONArray(all))
    }

    /** Marks one day of a trial, from what is saved now: two quick taps can't undo each other. */
    fun setFollowed(context: Context, id: String, day: Long, followed: Boolean) = file.edit(context) { root ->
        val saved = root.optJSONArray(TRIALS)?.let { all -> (0 until all.length()).mapNotNull(all::optJSONObject).firstOrNull { it.optString("id") == id } } ?: return@edit
        val skipped = saved.optJSONArray("notFollowed") ?: JSONArray()
        val days = (0 until skipped.length()).map { skipped.getLong(it) }.toSet()
        saved.put("notFollowed", JSONArray((if (followed) days - day else days + day).sorted()))
    }

    fun deleteTrial(context: Context, id: String) = file.edit(context) { root ->
        root.put(TRIALS, JSONArray(root.objects(TRIALS) { it }.filter { it.optString("id") != id }))
    }

    private fun json(t: Trial): JSONObject = JSONObject()
        .put("id", t.id)
        .put("factor", t.factor.trim().take(FACTOR_MAX))
        .put("metric", t.plan.metric.name)
        // The whole draw, not its seed: another version could draw differently.
        .put("nights", JSONArray(t.plan.nights.map { JSONObject().put("day", it.day).put("block", it.block).put("with", it.withFactor) }))
        .put("notFollowed", JSONArray(t.notFollowed.sorted()))

    private fun trial(o: JSONObject): Trial? {
        val nights = o.objects("nights") { SelfTrial.PlannedNight(it.getLong("day"), it.getInt("block"), it.getBoolean("with")) }
        if (nights.isEmpty()) return null
        val skipped = o.optJSONArray("notFollowed") ?: JSONArray()
        return Trial(
            o.getString("id"),
            o.getString("factor"),
            SelfTrial.Plan(NightMetric.valueOf(o.getString("metric")), nights),
            (0 until skipped.length()).map { skipped.getLong(it) }.toSet(),
        )
    }
}
