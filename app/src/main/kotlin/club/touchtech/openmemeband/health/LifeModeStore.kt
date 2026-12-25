package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Days lived sick, travelling or on shifts, and what each changed (`files/life_modes.json`, in backups). */
internal object LifeModeStore {
    private const val PERIODS = "periods"
    private val file = JsonFile("life_modes.json")
    val changes: StateFlow<Long> = file.changes

    /** Oldest first. */
    fun periods(context: Context): List<LifeModes.Period> = file.read(context).objects(PERIODS, ::period)

    private fun period(o: JSONObject): LifeModes.Period {
        val alarms = o.optJSONArray("alarms") ?: JSONArray()
        return LifeModes.Period(
            o.getString("id"), LifeMode.valueOf(o.getString("mode")), o.getLong("from"), o.getLong("to"), o.optBoolean("silence"),
            (0 until alarms.length()).map { off(alarms.get(it)) }, o.optBoolean("sensors"), o.optBoolean("reminded"),
            o.optString("since").takeIf { it.isNotEmpty() }?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() },
            o.optString("band").takeIf { it.isNotEmpty() },
        )
    }

    /** Up to December 2026 only the alarm's number was kept. */
    private fun off(entry: Any) = if (entry is JSONObject) {
        LifeModes.Off(entry.getInt("id"), entry.objects("was", ::was), entry.optBoolean("settled"))
    } else {
        LifeModes.Off((entry as Number).toInt())
    }

    private fun was(o: JSONObject) = LifeModes.Was(
        BandAlarm(
            null, o.getInt("hour"), o.getInt("minute"), AlarmRepeat.valueOf(o.getString("repeat")), o.getInt("days"), enabled = true, smart = o.getBoolean("smart"),
            rawRepeat = o.getInt("raw"),
        ),
        LocalDateTime.parse(o.getString("since")),
    )

    private fun json(w: LifeModes.Was) = JSONObject().put("hour", w.alarm.hour).put("minute", w.alarm.minute).put("repeat", w.alarm.repeat.name)
        .put("days", w.alarm.days).put("smart", w.alarm.smart).put("raw", w.alarm.rawRepeat).put("since", w.since.toString())

    fun save(context: Context, p: LifeModes.Period) = file.edit(context) { put(it, p) }

    /** Changes the one with [id] as it is by now: the band is asked for seconds, and meanwhile the reminder can be given or an alarm changed. */
    fun update(context: Context, id: String, change: (LifeModes.Period) -> LifeModes.Period) = file.edit(context) { root ->
        root.objects(PERIODS, ::period).firstOrNull { it.id == id }?.let { put(root, change(it)) }
    }

    fun delete(context: Context, id: String) = file.edit(context) { root ->
        root.put(PERIODS, JSONArray(root.objects(PERIODS) { it }.filter { it.optString("id") != id }))
    }

    private fun put(root: JSONObject, p: LifeModes.Period) {
        val alarms = p.alarms.map { off -> JSONObject().put("id", off.id).put("was", JSONArray(off.was.map(::json))).put("settled", off.settled) }
        val entry = JSONObject().put("id", p.id).put("mode", p.mode.name).put("from", p.from).put("to", p.to).put("silence", p.silence)
            .put("alarms", JSONArray(alarms)).put("sensors", p.sensors).put("reminded", p.reminded).put("since", p.since?.toString()).put("band", p.band)
        val all = root.objects(PERIODS) { it }
        val at = all.indexOfFirst { it.optString("id") == p.id }
        root.put(PERIODS, JSONArray(if (at < 0) all + entry else all.toMutableList().apply { set(at, entry) }))
    }

    /** Whether a mode holds app notifications back now. */
    fun silences(context: Context): Boolean = LifeModes.active(periods(context), LocalDate.now().toEpochDay())?.silence == true

    /** Each day's modes as the diary's own words, so the discoveries know those days without the user writing them down. */
    fun factors(context: Context): Map<Long, Set<String>> = LifeModes.days(periods(context), LocalDate.now().toEpochDay())
        .mapValues { (_, modes) -> modes.map { factor(it).key }.toSet() }

    /** The mode that the diary's [factors] of a morning speak of, if any does. */
    fun modeOf(factors: Set<String>): LifeMode? = LifeMode.entries.firstOrNull { factor(it).key in factors }

    private fun factor(mode: LifeMode) = when (mode) {
        LifeMode.SICK -> SleepDiaryStore.Factor.ILLNESS
        LifeMode.TRAVEL -> SleepDiaryStore.Factor.TRAVEL
        LifeMode.SHIFT -> SleepDiaryStore.Factor.SHIFT_WORK
    }
}
