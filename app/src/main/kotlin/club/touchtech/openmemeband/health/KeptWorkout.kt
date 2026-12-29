package club.touchtech.openmemeband.health

import android.content.Context
import android.provider.Settings
import club.touchtech.openmemeband.protocol.activity.LiveSession
import club.touchtech.openmemeband.protocol.activity.PhoneFix
import club.touchtech.openmemeband.protocol.activity.PhoneRecord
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
    /** The last word of the band while it was going on. */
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
        private fun prefs(context: Context) = context.getSharedPreferences("live_workout", Context.MODE_PRIVATE)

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
    }
}

/**
 * The same for a workout the phone commands ([PhoneWorkout]). The band has no record of that one, so unlike [KeptWorkout] it is
 * worth something after a restart of the phone too: only as what is already over.
 */
internal object KeptRecord {
    /** [lostAt] is when the band was last heard, if it was out of reach by then. */
    class Found(val record: PhoneRecord.Saved, val lostAt: Long?, val sameBoot: Boolean)

    private fun prefs(context: Context) = context.getSharedPreferences("phone_workout", Context.MODE_PRIVATE)

    fun write(context: Context, r: PhoneRecord.Saved, lostAt: Long?) {
        val json = JSONObject()
            .put("boot", boot(context))
            .put("sport", r.sport)
            .put("start", r.start)
            .put("beganAt", r.beganAt)
            .put("startedAt", r.startedAt)
            .put("pausedAt", r.pausedAt)
            .put("seen", r.seen)
            .put("lostAt", lostAt)
            .put("metres", r.metres)
            .put("place", r.place?.let { JSONObject().put("time", it.time).put("lat", it.lat).put("lon", it.lon).put("accuracy", it.accuracyM?.toDouble()) })
            .put("calories", r.calories?.json())
            .put("steps", r.steps?.json())
            .put("walked", r.walked?.json())
            .put("pulseMin", r.minHeartRate)
            .put("session", r.session?.json())
        prefs(context).edit().putString(KEY, json.toString()).apply()
    }

    fun read(context: Context): Found? = runCatching {
        val o = JSONObject(prefs(context).getString(KEY, null) ?: return null)
        Found(
            PhoneRecord.Saved(
                sport = o.getInt("sport"),
                start = o.getLong("start"),
                beganAt = o.getLong("beganAt"),
                startedAt = o.getLong("startedAt"),
                pausedAt = o.longOrNull("pausedAt"),
                seen = o.getLong("seen"),
                metres = if (o.has("metres")) o.getDouble("metres") else null,
                place = o.optJSONObject("place")?.let {
                    val accuracy = if (it.has("accuracy")) it.getDouble("accuracy").toFloat() else null
                    PhoneFix(it.getLong("time"), it.getDouble("lat"), it.getDouble("lon"), null, null, null, accuracy, null)
                },
                calories = o.count("calories"),
                steps = o.count("steps"),
                walked = o.count("walked"),
                minHeartRate = o.intOrNull("pulseMin"),
                session = o.optJSONObject("session")?.let(::session),
            ),
            lostAt = o.longOrNull("lostAt"),
            sameBoot = o.getInt("boot") == boot(context),
        )
    }.getOrNull()

    /** Only the one that began at [start]. */
    fun forget(context: Context, start: Long) {
        if (read(context)?.record?.start == start) prefs(context).edit().remove(KEY).apply()
    }

    private fun PhoneRecord.Count.json() = JSONObject().put("total", total).put("last", last)

    private fun JSONObject.count(key: String) = optJSONObject(key)?.let { PhoneRecord.Count(it.getInt("total"), it.getInt("last")) }
}

private const val KEY = "workout"

/** How many times the phone has started: the clock of [android.os.SystemClock.elapsedRealtime] is another one after each. */
private fun boot(context: Context) = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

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
