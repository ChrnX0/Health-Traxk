package club.touchtech.openmemeband.health

import android.content.Context
import java.util.TimeZone
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Each weight and height the user typed in the profile, with its moment (`files/typed_body.json`, in backups). The profile itself keeps only the last,
 * and this is what goes to Health Connect as written by hand. What a scale measured is never here.
 */
internal object TypedBodyStore {
    const val WEIGHT = "weight"
    const val HEIGHT = "height"

    /** Typed again so soon, it is a slip put right and not another weight. */
    private const val SLIP_S = 3_600L
    private const val BEGUN = "begun"
    private val KINDS = listOf(WEIGHT, HEIGHT)
    private val file = JsonFile("typed_body.json")
    val changes: StateFlow<Long> = file.changes

    private val all: (Context) -> Map<String, List<ExternalRow>> = file.kept { root -> KINDS.associateWith { rows(root, it) } }

    /** Of [WEIGHT] in kilograms or of [HEIGHT] in centimetres, the oldest first, in the form of the records of Health Connect and as this app's own. */
    fun rows(context: Context, kind: String): List<ExternalRow> = all(context)[kind].orEmpty().map { it.copy(app = context.packageName) }

    private fun rows(root: JSONObject, kind: String) = root.objects(kind) { o ->
        val at = o.getLong("at")
        ExternalRow("typed-$at", kind, at, at, o.intOrNull("tz"), o.getDouble("value"), app = "")
    }.sortedBy { it.start }

    /** Notes that at [at] the user typed [weightKg] or [heightCm], where not null. */
    fun typed(context: Context, weightKg: Float?, heightCm: Int?, at: Long) {
        if (weightKg == null && heightCm == null) return
        file.edit(context) { it.note(weightKg, heightCm, at) }
    }

    /**
     * Once, on the version that begins to keep them: the last weight typed before, which has its moment, and the height, which never had one and is as true today.
     */
    fun begin(context: Context, weight: Pair<Float, Long>?, heightCm: Int?, now: Long) {
        if (file.read(context).has(BEGUN)) return
        file.edit(context) { root ->
            root.put(BEGUN, true)
            if (rows(root, WEIGHT).isEmpty() && weight != null) root.note(weight.first, null, weight.second)
            if (rows(root, HEIGHT).isEmpty()) root.note(null, heightCm, now)
        }
    }

    private fun JSONObject.note(weightKg: Float?, heightCm: Int?, at: Long) {
        // As it is written: a float made a double has digits that nobody typed.
        fun put(kind: String, value: Double) {
            val kept = rows(this, kind).filter { it.start < at - SLIP_S || it.start > at }.map { entry(it.start, it.tz, it.value) }
            put(kind, JSONArray(kept + entry(at, TimeZone.getDefault().getOffset(at * 1000) / 1000, value)))
        }
        weightKg?.let { put(WEIGHT, it.toString().toDouble()) }
        heightCm?.let { put(HEIGHT, it.toDouble()) }
    }

    private fun entry(at: Long, tz: Int?, value: Double) = JSONObject().put("at", at).putOpt("tz", tz).put("value", value)

    fun countRange(context: Context, from: Long, to: Long): Int = KINDS.sumOf { kind -> rows(context, kind).count { it.start in from..to } }

    /** Returns how many went. The profile keeps its weight and its height, which the app needs. */
    fun deleteRange(context: Context, from: Long, to: Long): Int = countRange(context, from, to).also { gone ->
        if (gone > 0) file.edit(context) { root ->
            KINDS.forEach { kind -> root.put(kind, JSONArray(rows(root, kind).filter { it.start !in from..to }.map { entry(it.start, it.tz, it.value) })) }
        }
    }
}
