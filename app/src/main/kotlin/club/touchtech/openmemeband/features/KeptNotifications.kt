package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.health.intOrNull
import club.touchtech.openmemeband.health.longOrNull
import club.touchtech.openmemeband.health.objects
import club.touchtech.openmemeband.protocol.features.NotificationRef
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which of the phone's notifications the band shows, as [NotificationForwarder] writes it down at every change. Android may
 * close the app at any time, an update always does, and the band goes on showing them. Nothing of what they say is in here.
 * Left out of the backup: on another phone it means nothing.
 */
internal data class KeptNotifications(
    /** The oldest first. */
    val shown: List<Shown>,
    /** Cleared on the phone and still to leave the band. */
    val leaving: List<NotificationRef>,
    /** Keys of the ones still to go to the band. */
    val waiting: Set<String>,
    /** When the newest one that went through the user's rules came, on the phone's clock. Null before the first. */
    val judged: Long?,
) {
    /** [content] tells a repost from news, see [NotificationForwarder]. [day] is what one of the app's own questions asks about. */
    data class Shown(val ref: NotificationRef, val content: Int?, val day: Long?)

    fun write(context: Context) {
        val json = JSONObject()
            .put("shown", JSONArray(shown.map { it.ref.json().put("content", it.content).put("day", it.day) }))
            .put("leaving", JSONArray(leaving.map { it.json() }))
            .put("waiting", JSONArray(waiting))
            .put("judged", judged)
        prefs(context).edit().putString(KEY, json.toString()).apply()
    }

    companion object {
        private const val KEY = "notifications"

        val NONE = KeptNotifications(emptyList(), emptyList(), emptySet(), null)

        private fun prefs(context: Context) = context.getSharedPreferences("band_notifications", Context.MODE_PRIVATE)

        fun read(context: Context): KeptNotifications = runCatching {
            val o = JSONObject(prefs(context).getString(KEY, null) ?: return NONE)
            KeptNotifications(
                shown = o.objects("shown") { Shown(ref(it), it.intOrNull("content"), it.longOrNull("day")) },
                leaving = o.objects("leaving", ::ref),
                waiting = o.getJSONArray("waiting").let { keys -> List(keys.length()) { keys.getString(it) } }.toSet(),
                judged = o.longOrNull("judged"),
            )
        }.getOrDefault(NONE)

        private fun NotificationRef.json() = JSONObject().put("id", id).put("app", packageName).put("key", key)

        private fun ref(o: JSONObject) = NotificationRef(o.getInt("id"), o.getString("app"), o.getString("key"))
    }
}
