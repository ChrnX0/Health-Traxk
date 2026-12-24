package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.health.JsonFile
import club.touchtech.openmemeband.health.objects
import club.touchtech.openmemeband.protocol.features.VibrationSegment
import club.touchtech.openmemeband.protocol.features.VibrationStrength
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The rhythms made in the app, by name (`files/vibrations.json`, in backups). The band never sends a rhythm
 * back, only its name: without this copy it couldn't be played, restored or taken to another band.
 */
internal object RhythmLibrary {
    private val file = JsonFile("vibrations.json")
    val changes: StateFlow<Long> = file.changes

    fun all(context: Context): Map<String, List<VibrationSegment>> = all(file.read(context))

    private fun all(root: JSONObject): Map<String, List<VibrationSegment>> =
        root.objects(RHYTHMS) { entry -> entry.getString("name") to rhythm(entry.getJSONArray("segments")) }.toMap()

    fun keep(context: Context, name: String, rhythm: List<VibrationSegment>) = change(context) { it + (name to rhythm) }

    fun forget(context: Context, name: String) = change(context) { it - name }

    fun rename(context: Context, from: String, to: String) = change(context) { all -> all.entries.associate { (name, rhythm) -> (if (name == from) to else name) to rhythm } }

    /** The band answers on another thread than the one a rhythm is kept on, so what is there is read inside [JsonFile.edit]. */
    private fun change(context: Context, edit: (Map<String, List<VibrationSegment>>) -> Map<String, List<VibrationSegment>>) = file.edit(context) { root ->
        root.put(RHYTHMS, JSONArray(edit(all(root)).map { (name, rhythm) -> JSONObject().put("name", name).put("segments", JSONArray(rhythm.map(::entry))) }))
    }

    private fun entry(segment: VibrationSegment) = JSONObject().put("ms", segment.ms).apply { segment.strength?.let { put("strength", it.name) } }

    private fun rhythm(segments: JSONArray) = List(segments.length()) { i ->
        val o = segments.getJSONObject(i)
        VibrationSegment(o.getInt("ms"), if (o.has("strength")) VibrationStrength.valueOf(o.getString("strength")) else null)
    }

    private const val RHYTHMS = "rhythms"
}
