package club.touchtech.openmemeband.airsense

import android.content.Context
import androidx.core.content.edit
import java.time.LocalDate
import org.json.JSONObject

/**
 * What this phone remembers of the machine that it is paired with, from one visit to the next. Nothing of it was measured, and nothing tells which
 * machine it is.
 */
internal data class AirSenseMemory(
    /** What it is, as in "AirSense 11 AutoSet". */
    val product: String? = null,
    /** Of what runs on it. */
    val version: String? = null,
    /** What stood in the way of the last reading. */
    val trouble: AirSenseTrouble? = null,
    /** How many times in a row it wasn't found. */
    val misses: Int = 0,
    /** When somebody last tried to read it, and when it was last read to the end. Unix seconds, as the others here. */
    val triedAt: Long? = null,
    val readAt: Long? = null,
    /** Whether that was so soon after the mask came off that the night, or the end of it, may not have been written down yet. */
    val early: Boolean = false,
    /** By how many seconds its clock was ahead of the phone's. */
    val clockAhead: Int? = null,
    /** Where its days are to be read from. Null for all of them. */
    val from: Long? = null,
    /** The day that the oldest night can have begun on, since 1970: from it on an evening without a night here is one without the CPAP. */
    val first: Long? = null,
    /** The day that the last night of use that it told of began on, since 1970 too. */
    val newest: Long? = null,
    /** How many nights it still has more to tell of. */
    val left: Int = 0,
    /** Whether it gave each log that a machine may not have, by its name. One that isn't here was never asked for. */
    val logs: Map<String, Boolean> = emptyMap(),
    /** What of the last reading couldn't be read, or didn't add up, for the diagnostic. */
    val doubts: String? = null,
) {
    /** [first], as an evening. */
    val toldFrom: LocalDate? get() = first?.let(LocalDate::ofEpochDay)

    fun keep(context: Context) {
        val kept = JSONObject().put("product", product).put("version", version).put("trouble", trouble?.name).put("misses", misses).put("tried_at", triedAt).put("read_at", readAt)
            .put("early", early).put("clock_ahead", clockAhead).put("from", from).put("first", first).put("newest", newest).put("left", left).put("logs", JSONObject(logs)).put("doubts", doubts)
        prefs(context).edit { putString(MACHINE, kept.toString()) }
    }

    companion object {
        private const val MACHINE = "machine"

        private fun prefs(context: Context) = context.getSharedPreferences("airsense", Context.MODE_PRIVATE)

        /** Null with no machine paired. */
        fun of(context: Context): AirSenseMemory? = prefs(context).getString(MACHINE, null)?.let { runCatching { JSONObject(it) }.getOrNull() }?.run {
            AirSenseMemory(
                product = text("product"), version = text("version"), trouble = AirSenseTrouble.entries.firstOrNull { it.name == text("trouble") }, misses = optInt("misses"),
                triedAt = long("tried_at"), readAt = long("read_at"), early = optBoolean("early"), clockAhead = long("clock_ahead")?.toInt(), from = long("from"), first = long("first"), newest = long("newest"), left = optInt("left"),
                logs = optJSONObject("logs")?.let { logs -> logs.keys().asSequence().associateWith(logs::getBoolean) }.orEmpty(), doubts = text("doubts"),
            )
        }

        fun clear(context: Context) = prefs(context).edit { clear() }

        private fun JSONObject.text(key: String): String? = optString(key).ifEmpty { null }

        private fun JSONObject.long(key: String): Long? = if (has(key)) getLong(key) else null
    }
}
