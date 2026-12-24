package club.touchtech.openmemeband.features

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.diagnostics.LogBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** How a change sent to the band ended. */
enum class SettingOutcome {
    /** Sent; the band has not said anything yet. */
    WAITING,

    /** Read back, and it is what was sent. For a setting with no read-back: the band acknowledged it. */
    CONFIRMED,

    /** Read back, and the band has something else. */
    KEPT_OTHER,

    /** The band said no. */
    REFUSED,

    /** Sent, and the band never answered. */
    NO_REPLY,

    /** Kept by the phone; there is nobody to ask. */
    ON_PHONE,
}

/** The last value the band sent for a setting, as text (see [SettingMemory]), and when. */
data class RememberedValue(val value: String, val readAt: Long)

/** One change made in the app. [before] is null when the value it replaced wasn't known. */
data class SettingChange(
    val id: Long,
    val key: String,
    val before: String?,
    val after: String,
    val at: Long,
    val outcome: SettingOutcome,
    val endedAt: Long? = null,
)

/** The last time something the band has no read for was sent. */
data class Delivery(val sentAt: Long, val outcome: SettingOutcome, val endedAt: Long? = null)

/** How the band settled what was sent for [key]. */
data class SettingAnswer(val key: String, val outcome: SettingOutcome)

/** What is known about the saved band's settings, and the changes made to them and to the phone's own. */
data class SettingRecords(
    val values: Map<String, RememberedValue> = emptyMap(),
    val deliveries: Map<String, Delivery> = emptyMap(),
    /** Settings this band has confirmed at least once. */
    val proven: Set<String> = emptySet(),
    /** Newest first. */
    val changes: List<SettingChange> = emptyList(),
) {
    fun lastChange(key: String): SettingChange? = changes.firstOrNull { it.key == key }
}

/**
 * Remembers, per band, the last value read for each setting and how each change ended, so the
 * Control tab can show both without a connection. Values are text: hex for the band's bytes.
 * Everything stays in the app's private preferences. The band's PIN never gets here: it is
 * dropped when the reply is parsed (DeviceSettings.parse).
 */
class SettingMemory(
    context: Context,
    private val scope: CoroutineScope,
    address: Flow<String?>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _records = MutableStateFlow(SettingRecords())
    val records: StateFlow<SettingRecords> = _records.asStateFlow()

    private val _answers = MutableSharedFlow<SettingAnswer>(extraBufferCapacity = 16)

    /** Emits once for each change as it ends, for whoever made it. */
    val answers: SharedFlow<SettingAnswer> = _answers.asSharedFlow()

    private var band: String? = null
    private val timers = mutableMapOf<String, Job>()

    /** How many of one thing went out and have no answer yet, and the last answer that came while others were still on their way. */
    private class InAir(var left: Int = 0, var heard: Int? = null)

    private val inAir = mutableMapOf<String, InAir>()

    init {
        scope.launch { address.distinctUntilChanged().collect(::open) }
    }

    @Synchronized
    private fun open(address: String?) {
        timers.values.forEach { it.cancel() }
        timers.clear()
        inAir.clear()
        band = address?.uppercase()
        val own = band?.let { load(it) } ?: SettingRecords()
        // The app closed with a change in the air: nobody heard the answer.
        val changes = (own.changes + load(PHONE).changes).sortedByDescending { it.id }.map(::unheard)
        val deliveries = own.deliveries.mapValues { (_, d) -> if (d.outcome == SettingOutcome.WAITING) d.copy(outcome = SettingOutcome.NO_REPLY) else d }
        _records.value = own.copy(changes = changes, deliveries = deliveries)
    }

    private fun unheard(change: SettingChange) =
        if (change.outcome == SettingOutcome.WAITING) change.copy(outcome = SettingOutcome.NO_REPLY, endedAt = clock()) else change

    /**
     * The band said [key] is [value]. With [settles], this also decides how the last change to it
     * ended: a change with no answer yet can still turn out confirmed on a later connection.
     * [same] compares by meaning; [proves] names what a confirmed change proved to work.
     */
    @Synchronized
    fun read(
        key: String,
        value: String,
        settles: Boolean = true,
        same: (String, String) -> Boolean = String::equals,
        proves: (before: String?, after: String) -> Set<String> = { _, _ -> setOf(key) },
    ) = change { r ->
        val now = clock()
        val last = r.lastChange(key)
        val open = last != null && settles && (last.outcome == SettingOutcome.WAITING || last.outcome == SettingOutcome.NO_REPLY)
        val settled = when {
            !open -> null
            same(last!!.after, value) -> last.copy(outcome = SettingOutcome.CONFIRMED, endedAt = now)
            // No answer back then and a third value now: it was changed since, on the band. That says nothing about this change.
            last.outcome == SettingOutcome.NO_REPLY && last.before?.let { !same(it, value) } == true -> null
            else -> last.copy(outcome = SettingOutcome.KEPT_OTHER, endedAt = now)
        }
        // An open page reads its settings every few seconds, and each time here is a write to the disk.
        if (settled == null && r.values[key]?.let { it.value == value && now - it.readAt in 0 until SAME_READ_MS } == true) return@change r
        r.copy(
            values = r.values + (key to RememberedValue(value, now)),
            changes = if (settled == null) r.changes else r.changes.map { if (it.id == settled.id) settled else it },
            // Setting a value to what it already was proves nothing.
            proven = if (settled?.outcome == SettingOutcome.CONFIRMED && settled.before?.let { same(it, settled.after) } != true) {
                r.proven + proves(settled.before, settled.after)
            } else {
                r.proven
            },
        )
    }

    /** The user changed [key] and it went out. Changes in quick succession become one, back to the first value. */
    @Synchronized
    fun sent(key: String, before: String?, after: String) = change { r -> r.copy(changes = r.with(key, before, after, SettingOutcome.WAITING)) }

    /** The band had something else by the time the open change to [key] went out: what it replaced is [before], and [after] is what was sent. */
    @Synchronized
    fun moved(key: String, before: String, after: String) = change { r ->
        val last = r.lastChange(key)?.takeIf { it.outcome == SettingOutcome.WAITING } ?: return@change r
        r.copy(changes = r.changes.map { if (it.id == last.id) it.copy(before = before, after = after) else it })
    }

    /** The user changed a setting the phone keeps. */
    @Synchronized
    fun changedOnPhone(key: String, before: String, after: String) = change { r -> r.copy(changes = r.with(key, before, after, SettingOutcome.ON_PHONE)) }

    /**
     * An entry of one of the band's lists ([BandListKeys]) was changed, and how that ended. Only what
     * was done is kept, never what the entry says.
     */
    @Synchronized
    fun noted(key: String, edit: ListEdit, outcome: SettingOutcome) = change { r ->
        val now = clock()
        val id = maxOf(now, (r.changes.firstOrNull()?.id ?: 0) + 1)
        r.copy(
            changes = (listOf(SettingChange(id, key, null, edit.name, now, outcome, now)) + r.changes).take(MAX_CHANGES),
            proven = if (outcome == SettingOutcome.CONFIRMED) r.proven + key else r.proven,
        )
    }

    /** The band did what [key] is for, and that showed. */
    @Synchronized
    fun proved(key: String) = change { r -> r.copy(proven = r.proven + key) }

    private fun SettingRecords.with(key: String, before: String?, after: String, outcome: SettingOutcome): List<SettingChange> {
        val now = clock()
        // A change still in the air is overtaken by this one: the band only answers for the newest.
        val last = lastChange(key)?.takeIf { it.outcome == outcome && (outcome == SettingOutcome.WAITING || now - it.at in 0..MERGE_MS) }
        val rest = if (last != null) changes - last else changes
        val start = if (last != null) last.before else before
        // Ids are times, kept unique and growing so both stores can be put in order.
        val id = maxOf(now, (changes.firstOrNull()?.id ?: 0) + 1)
        return (listOf(SettingChange(id, key, start, after, now, outcome)) + rest).take(MAX_CHANGES)
    }

    /** The last change to [key], still open, ended with [outcome]. */
    @Synchronized
    fun ended(key: String, outcome: SettingOutcome) = change { r ->
        val last = r.lastChange(key)?.takeIf { it.outcome == SettingOutcome.WAITING } ?: return@change r
        r.copy(changes = r.changes.map { if (it.id == last.id) it.copy(outcome = outcome, endedAt = clock()) else it })
    }

    /** Something the band has no read for went out; waits a while for its acknowledgement. */
    @Synchronized
    fun delivered(key: String) {
        change { r -> r.copy(deliveries = r.deliveries + (key to Delivery(clock(), SettingOutcome.WAITING))) }
        inAir.getOrPut(key, ::InAir).left++
        timers.remove(key)?.cancel()
        timers[key] = scope.launch {
            delay(ACK_MS)
            acknowledged(key, null)
        }
    }

    /**
     * The answer to [delivered]: [status] 0 is a yes, null is silence. An answer doesn't say which one it is for, and they
     * come in order: with two in the air the first is for the older one, and counts only if no other comes.
     */
    @Synchronized
    fun acknowledged(key: String, status: Int?) {
        val air = inAir[key]
        if (status != null && air != null && --air.left > 0) {
            air.heard = status
            return
        }
        inAir.remove(key)
        val outcome = when (status ?: air?.heard) {
            null -> SettingOutcome.NO_REPLY
            0 -> SettingOutcome.CONFIRMED
            else -> SettingOutcome.REFUSED
        }
        change { r ->
            val d = r.deliveries[key]?.takeIf { it.outcome == SettingOutcome.WAITING } ?: return@change r
            r.copy(deliveries = r.deliveries + (key to d.copy(outcome = outcome, endedAt = clock())))
        }
    }

    /** The link dropped: whatever was in the air has no answer. */
    @Synchronized
    fun onDisconnected() {
        timers.values.forEach { it.cancel() }
        timers.clear()
        inAir.clear()
        change { r ->
            r.copy(
                changes = r.changes.map(::unheard),
                deliveries = r.deliveries.mapValues { (_, d) -> if (d.outcome == SettingOutcome.WAITING) d.copy(outcome = SettingOutcome.NO_REPLY) else d },
            )
        }
    }

    @Synchronized
    fun clearChanges() = change { it.copy(changes = emptyList()) }

    private fun change(edit: (SettingRecords) -> SettingRecords) {
        val old = _records.value
        val new = edit(old)
        if (new == old) return
        _records.value = new
        save(new)
        old.waiting().forEach { key ->
            new.outcomeOf(key)?.takeIf { it != SettingOutcome.WAITING }?.let { _answers.tryEmit(SettingAnswer(key, it)) }
        }
    }

    private fun SettingRecords.waiting(): Set<String> =
        changes.filter { it.outcome == SettingOutcome.WAITING }.map { it.key }.toSet() + deliveries.filterValues { it.outcome == SettingOutcome.WAITING }.keys

    private fun SettingRecords.outcomeOf(key: String): SettingOutcome? = deliveries[key]?.outcome ?: lastChange(key)?.outcome

    private fun save(r: SettingRecords) = prefs.edit {
        val (phone, own) = r.changes.partition { it.outcome == SettingOutcome.ON_PHONE }
        putString(PHONE, encode(SettingRecords(changes = phone)))
        band?.let { putString(it, encode(r.copy(changes = own))) }
    }

    private fun load(name: String): SettingRecords =
        prefs.getString(name, null)?.let { raw ->
            runCatching { decode(raw).withoutGesture() }.onFailure { LogBook.w("Couldn't read the remembered settings", it) }.getOrNull()
        } ?: SettingRecords()

    private fun encode(r: SettingRecords): String = JSONObject()
        .put("values", JSONObject().apply { r.values.forEach { (k, v) -> put(k, JSONObject().put("value", v.value).put("at", v.readAt)) } })
        .put(
            "deliveries",
            JSONObject().apply { r.deliveries.forEach { (k, d) -> put(k, JSONObject().put("at", d.sentAt).put("outcome", d.outcome.name).put("ended", d.endedAt)) } },
        )
        .put("proven", JSONArray(r.proven.toList()))
        .put(
            "changes",
            JSONArray().apply {
                r.changes.forEach { c ->
                    // A null leaves the name out.
                    put(
                        JSONObject().put("id", c.id).put("key", c.key).put("before", c.before).put("after", c.after)
                            .put("at", c.at).put("outcome", c.outcome.name).put("ended", c.endedAt),
                    )
                }
            },
        )
        .toString()

    private fun decode(raw: String): SettingRecords {
        val o = JSONObject(raw)
        val values = o.getJSONObject("values")
        val deliveries = o.getJSONObject("deliveries")
        val proven = o.getJSONArray("proven")
        val changes = o.getJSONArray("changes")
        return SettingRecords(
            values = values.keys().asSequence().associateWith { k -> values.getJSONObject(k).let { RememberedValue(it.getString("value"), it.getLong("at")) } },
            deliveries = deliveries.keys().asSequence().associateWith { k ->
                deliveries.getJSONObject(k).let { Delivery(it.getLong("at"), SettingOutcome.valueOf(it.getString("outcome")), it.time("ended")) }
            },
            proven = (0 until proven.length()).map(proven::getString).toSet(),
            changes = (0 until changes.length()).map { i ->
                val c = changes.getJSONObject(i)
                SettingChange(
                    id = c.getLong("id"),
                    key = c.getString("key"),
                    before = if (c.isNull("before")) null else c.getString("before"),
                    after = c.getString("after"),
                    at = c.getLong("at"),
                    outcome = SettingOutcome.valueOf(c.getString("outcome")),
                    endedAt = c.time("ended"),
                )
            },
        )
    }

    /**
     * Until December 2026 the app took the switch for alerts with the wrist down for a gesture, and kept
     * the band's own numbers for it: 1 for yes, 2 for no.
     */
    private fun SettingRecords.withoutGesture(): SettingRecords {
        fun String.asSwitch() = (this == "1").toString()
        return copy(
            values = values.entries.associate { (key, v) -> if (key == GESTURE) MiscSettingsFeed.WRIST_DOWN to v.copy(value = v.value.asSwitch()) else key to v },
            proven = proven.map { if (it == GESTURE) MiscSettingsFeed.WRIST_DOWN else it }.toSet(),
            changes = changes.map { c ->
                if (c.key == GESTURE) c.copy(key = MiscSettingsFeed.WRIST_DOWN, before = c.before?.asSwitch(), after = c.after.asSwitch()) else c
            },
        )
    }

    private fun JSONObject.time(name: String): Long? = if (isNull(name)) null else getLong(name)

    companion object {
        const val PREFS = "setting_memory"
        private const val PHONE = "phone"
        private const val GESTURE = "misc_wrist_gesture"
        private const val MAX_CHANGES = 100
        private const val MERGE_MS = 3_000L

        /** Read times are shown to the minute. */
        private const val SAME_READ_MS = 30_000L
        private const val ACK_MS = 8_000L
    }
}
