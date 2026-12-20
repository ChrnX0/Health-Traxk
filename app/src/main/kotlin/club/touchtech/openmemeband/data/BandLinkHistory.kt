package club.touchtech.openmemeband.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** A short local diagnostic history. It only stores times, link phases and transport outcomes. */
internal class BandLinkHistory(context: Context) {
    enum class Phase { OPENING, SIGN_IN, CONNECTED }

    data class Attempt(val endedAt: Long, val durationMillis: Long, val phase: Phase, val error: LinkError)

    private val prefs = context.getSharedPreferences("band_link_history", Context.MODE_PRIVATE)
    private val recent = MutableStateFlow(read())
    val attempts = recent.asStateFlow()

    @Synchronized
    fun record(outcome: Outcome, totalMillis: Long) {
        val phase = when {
            outcome.reachedReady -> Phase.CONNECTED
            outcome.socketOpened -> Phase.SIGN_IN
            else -> Phase.OPENING
        }
        val attempt = Attempt(System.currentTimeMillis(), outcome.readyMillis ?: totalMillis, phase, outcome.error)
        val updated = (listOf(attempt) + recent.value).take(MAX_ENTRIES)
        val array = JSONArray()
        for (row in updated) {
            array.put(JSONObject().put("at", row.endedAt).put("duration", row.durationMillis)
                .put("phase", row.phase.name).put("error", row.error.name))
        }
        prefs.edit().putString("attempts", array.toString()).apply()
        recent.value = updated
    }

    @Synchronized
    fun clear() {
        prefs.edit().remove("attempts").apply()
        recent.value = emptyList()
    }

    private fun read(): List<Attempt> {
        val json = prefs.getString("attempts", null) ?: return emptyList()
        val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until minOf(array.length(), MAX_ENTRIES)) {
                val row = array.optJSONObject(i) ?: continue
                val phase = Phase.entries.firstOrNull { it.name == row.optString("phase") } ?: continue
                val error = LinkError.entries.firstOrNull { it.name == row.optString("error") } ?: continue
                add(Attempt(row.optLong("at"), row.optLong("duration"), phase, error))
            }
        }
    }

    private companion object {
        const val MAX_ENTRIES = 20
    }
}
