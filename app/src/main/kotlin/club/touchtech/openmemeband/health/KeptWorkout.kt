package club.touchtech.openmemeband.health

import android.content.Context
import android.provider.Settings
import club.touchtech.openmemeband.protocol.activity.LiveSession
import org.json.JSONArray
import org.json.JSONObject

/**
 * The workout going on, as [PhoneGps] writes it down every half minute. Android may close the app in the middle of one, an
 * update always does, and the band says only once that it began. Left out of the backup: on another phone it means nothing.
 *
 * Times are on the clock that starts with the phone, so what was written before a restart of the phone can't be read after it.
 */
internal data class KeptWorkout(
    val sport: Int?,
    val startedAt: Long?,
    val pausedAt: Long?,
    val kcal: Int?,
    val distanceM: Int?,
    /** In seconds since 1970, to find its file after a sync. */
    val startedOn: Long?,
    val startedOnClock: Long,
    /** Whether the band said that it began, and whether it has sent any 8/50. */
    val begun: Boolean,
    val heardStats: Boolean,
    /** While the phone lends its location: whether the band already had our yes. Null when it doesn't lend it. */
    val loan: Boolean?,
    /** Null before the first numbers. */
    val session: LiveSession.Saved?,
    /** The last moment the app knew that it was going on. */
    val seen: Long,
) {
    fun write(context: Context) {
        val json = JSONObject()
            .put("boot", boot(context))
            .put("sport", sport)
            .put("startedAt", startedAt)
            .put("pausedAt", pausedAt)
            .put("kcal", kcal)
            .put("distance", distanceM)
            .put("startedOn", startedOn)
            .put("startedOnClock", startedOnClock)
            .put("begun", begun)
            .put("heardStats", heardStats)
            .put("loan", loan)
            .put("seen", seen)
        session?.let { json.put("session", it.json()) }
        prefs(context).edit().putString(KEY, json.toString()).apply()
    }

    companion object {
        private const val KEY = "workout"

        private fun prefs(context: Context) = context.getSharedPreferences("live_workout", Context.MODE_PRIVATE)

        private fun boot(context: Context) = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

        /** Null without one, and when the phone has restarted since. */
        fun read(context: Context): KeptWorkout? = runCatching {
            val o = JSONObject(prefs(context).getString(KEY, null) ?: return null)
            if (o.getInt("boot") != boot(context)) return null
            KeptWorkout(
                sport = o.intOrNull("sport"),
                startedAt = o.longOrNull("startedAt"),
                pausedAt = o.longOrNull("pausedAt"),
                kcal = o.intOrNull("kcal"),
                distanceM = o.intOrNull("distance"),
                startedOn = o.longOrNull("startedOn"),
                startedOnClock = o.getLong("startedOnClock"),
                begun = o.getBoolean("begun"),
                heardStats = o.getBoolean("heardStats"),
                loan = if (o.has("loan")) o.getBoolean("loan") else null,
                session = o.optJSONObject("session")?.let(::session),
                seen = o.getLong("seen"),
            )
        }.getOrNull()

        fun forget(context: Context) = prefs(context).edit().clear().apply()

        private fun LiveSession.Saved.json() = JSONObject()
            .put("clock", clock)
            .put("pulseMillis", heartRateMillis)
            .put("pulseSum", heartRateSum)
            .put("pulseMax", maxHeartRate)
            .put("zones", JSONArray(zoneMillis))
            .put("distance", distance)
            .put("splits", JSONArray(splits.map { JSONObject().put("km", it.km).put("seconds", it.seconds) }))

        private fun session(o: JSONObject) = LiveSession.Saved(
            clock = o.getLong("clock"),
            heartRateMillis = o.getLong("pulseMillis"),
            heartRateSum = o.getDouble("pulseSum"),
            maxHeartRate = o.intOrNull("pulseMax"),
            zoneMillis = o.getJSONArray("zones").let { zones -> List(zones.length()) { zones.getLong(it) } },
            distance = o.intOrNull("distance"),
            splits = o.objects("splits") { LiveSession.Split(it.getInt("km"), it.intOrNull("seconds")) },
        )
    }
}
