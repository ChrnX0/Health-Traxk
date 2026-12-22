package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.LastSeen
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.protocol.data.BatteryDrain
import club.touchtech.openmemeband.protocol.features.SensorField
import club.touchtech.openmemeband.protocol.features.SensorProfile
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Tells two bands apart in these files without storing an address: the model and the serial's last four characters. */
internal val LastSeen.bandKey: String? get() = serialTail?.let { "${model.orEmpty()}|$it" }

/** The band's battery over time (idea 093), one list per band. Only changes are written. */
internal object BatteryLogStore {
    private val file = JsonFile("battery_log.json")
    val changes: StateFlow<Long> = file.changes

    fun list(context: Context, band: String): List<BatteryDrain.Sample> = file.read(context).objects(band) { o ->
        BatteryDrain.Sample(o.getLong("at"), o.getInt("level"), o.optBoolean("charging"), o.optString("profile").ifEmpty { null })
    }

    @Synchronized
    fun record(context: Context, band: String, level: Int, charging: Boolean, now: Long = System.currentTimeMillis()) {
        val profile = SensorProfileStore.read(context, band)?.profile?.name
        val updated = BatteryDrain.add(list(context, band), BatteryDrain.Sample(now, level, charging, profile)) ?: return
        file.edit(context) { root ->
            val array = JSONArray()
            updated.forEach { s ->
                array.put(JSONObject().put("at", s.at).put("level", s.level).put("charging", s.charging).apply { s.profile?.let { put("profile", it) } })
            }
            root.put(band, array)
        }
    }
}

/** The sensor profile in use on each band and the values it replaced (idea 092). */
internal object SensorProfileStore {
    data class Applied(val profile: SensorProfile, val before: Map<SensorField, Int>, val at: Long)

    private val file = JsonFile("sensor_profile.json")
    val changes: StateFlow<Long> = file.changes

    fun read(context: Context, band: String): Applied? {
        val o = file.read(context).optJSONObject(band) ?: return null
        val profile = SensorProfile.entries.firstOrNull { it.name == o.optString("profile") } ?: return null
        val before = o.optJSONObject("before") ?: return null
        return Applied(profile, SensorField.entries.mapNotNull { f -> before.intOrNull(f.name)?.let { f to it } }.toMap(), o.optLong("at"))
    }

    fun save(context: Context, band: String, applied: Applied?) = file.edit(context) { root ->
        if (applied == null) {
            root.remove(band)
        } else {
            val before = JSONObject()
            applied.before.forEach { (field, value) -> before.put(field.name, value) }
            root.put(band, JSONObject().put("profile", applied.profile.name).put("before", before).put("at", applied.at))
        }
    }
}

/** What each firmware answered or refused, and when (ideas 012 and 091). Keys are [club.touchtech.openmemeband.features.BandSupport]'s. */
internal object FirmwareAnswersStore {
    data class Answer(val key: String, val offered: Boolean, val at: Long)
    data class Firmware(val model: String, val version: String, val answers: List<Answer>)

    private val file = JsonFile("firmware_answers.json")
    private const val DAY_MS = 86_400_000L
    val changes: StateFlow<Long> = file.changes

    fun list(context: Context): List<Firmware> {
        val root = file.read(context)
        return root.keys().asSequence().mapNotNull { id ->
            val o = root.optJSONObject(id) ?: return@mapNotNull null
            val answers = o.keys().asSequence().mapNotNull { key ->
                o.optJSONObject(key)?.let { a -> Answer(key, a.optBoolean("offered"), a.optLong("at")) }
            }.sortedBy { it.key }.toList()
            Firmware(id.substringBefore('|'), id.substringAfter('|'), answers)
        }.sortedByDescending { f -> f.answers.maxOfOrNull { it.at } ?: 0L }.toList()
    }

    /** Stores [answers]; one that says the same as before is written again only once a day. */
    @Synchronized
    fun record(context: Context, model: String, version: String, answers: Map<String, Boolean>, now: Long = System.currentTimeMillis()) {
        val id = "$model|$version"
        val old = file.read(context).optJSONObject(id)
        val new = answers.filter { (key, offered) ->
            val was = old?.optJSONObject(key) ?: return@filter true
            was.optBoolean("offered") != offered || now - was.optLong("at") > DAY_MS
        }
        if (new.isEmpty()) return
        file.edit(context) { root ->
            val o = root.optJSONObject(id) ?: JSONObject().also { root.put(id, it) }
            new.forEach { (key, offered) -> o.put(key, JSONObject().put("offered", offered).put("at", now)) }
        }
    }
}

/** When the band came off the wrist and went back on (idea 026), one list per band. */
internal object WearLogStore : BandStateLog("wear_log.json") {
    /** Stretches off the wrist between two Unix times, for the band seen last. */
    fun offWrist(context: Context, from: Long, to: Long): List<WearLog.Span> {
        val band = context.lastSeen.value.value.bandKey ?: return emptyList()
        return WearLog.offSpans(list(context, band), from, to)
    }
}

/**
 * When the band said, live, that its wearer fell asleep (ON) and woke up (OFF), one list per band. Compared
 * with the recorded nights to learn whether rules can count on it (`TriggerTrial`).
 */
internal object SleepSignalStore : BandStateLog("sleep_signal_log.json")

/** The changes of one yes-or-no thing the band says about itself, one list per band. */
internal abstract class BandStateLog(name: String) {
    private val file = JsonFile(name)
    val changes: StateFlow<Long> = file.changes

    fun list(context: Context, band: String): List<WearLog.Entry> = file.read(context).objects(band) { o ->
        WearLog.Event.entries.firstOrNull { it.name == o.optString("event") }?.let { WearLog.Entry(o.getLong("at"), it) }
    }

    @Synchronized
    fun record(context: Context, band: String, event: WearLog.Event, now: Long = System.currentTimeMillis() / 1000) {
        val log = list(context, band)
        val entry = WearLog.next(log, event, now) ?: return
        save(context, band, log.filter { it.at >= now - KEEP_S } + entry)
    }

    /**
     * Called when the app starts. A log that still says on or off was cut by the app being closed at some
     * unknown time, so what followed its last entry is unknown.
     */
    @Synchronized
    fun closeOpen(context: Context) {
        file.read(context).keys().asSequence().toList().forEach { band ->
            val log = list(context, band)
            val last = log.maxByOrNull { it.at } ?: return@forEach
            WearLog.next(log, WearLog.Event.UNKNOWN, last.at + 1)?.let { save(context, band, log + it) }
        }
    }

    private fun save(context: Context, band: String, log: List<WearLog.Entry>) = file.edit(context) { root ->
        val array = JSONArray()
        log.forEach { array.put(JSONObject().put("at", it.at).put("event", it.event.name)) }
        root.put(band, array)
    }

    private companion object {
        const val KEEP_S = 90 * 86_400L
    }
}
