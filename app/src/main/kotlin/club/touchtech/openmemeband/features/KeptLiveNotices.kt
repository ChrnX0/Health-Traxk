package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.health.objects
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which notices change in place, which of them have a card on the band and which were dismissed there, as [LiveNotices] writes it down when
 * that changes. Android may close the app at any time, an update always does, and the band goes on showing them. Nothing of what they say is
 * in here. Left out of the backup: on another phone it means nothing.
 */
internal object KeptLiveNotices {
    /**
     * [id] is what the band knows the card by, or 0 without one. [over]: dismissed on the wrist. [sounded]: when the phone sounded for what
     * the wrist wasn't told yet, in seconds since 1970, or 0.
     */
    data class Card(val key: String, val packageName: String, val id: Int, val over: Boolean, val sounded: Long)

    private const val KEY = "cards"

    private fun prefs(context: Context) = context.getSharedPreferences("band_live_notices", Context.MODE_PRIVATE)

    fun write(context: Context, cards: List<Card>) {
        val json = JSONArray(cards.map { JSONObject().put("key", it.key).put("app", it.packageName).put("id", it.id).put("over", it.over).put("sounded", it.sounded) })
        prefs(context).edit().putString(KEY, JSONObject().put(KEY, json).toString()).apply()
    }

    fun read(context: Context): List<Card> = runCatching {
        JSONObject(prefs(context).getString(KEY, null) ?: return emptyList())
            .objects(KEY) { Card(it.getString("key"), it.getString("app"), it.getInt("id"), it.getBoolean("over"), it.getLong("sounded")) }
    }.getOrDefault(emptyList())
}
