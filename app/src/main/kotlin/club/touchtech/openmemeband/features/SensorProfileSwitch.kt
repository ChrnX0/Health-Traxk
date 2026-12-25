package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.SensorProfileStore
import club.touchtech.openmemeband.protocol.features.SensorField
import club.touchtech.openmemeband.protocol.features.SensorProfile
import club.touchtech.openmemeband.protocol.features.SensorProfiles
import club.touchtech.openmemeband.protocol.features.SettingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Puts a [SensorProfile] on the band and takes it off again (idea 092). The values it replaces are
 * saved before the first write, so an interrupted change can still be undone. Changing from one profile to
 * another keeps the values from before the first one, and puts back those that only the first one had replaced.
 * How it ended is what the band has after it, never what went out.
 */
class SensorProfileSwitch(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: BandSettingsSync,
    private val memory: SettingMemory,
    private val band: () -> String?,
) {
    enum class End {
        /** The band has all of it. */
        DONE,

        /** It had all of it before: nothing went out, and there is nothing to go back from. */
        ALREADY,

        /** It took a part, or didn't say: there may be something to go back from. */
        PARTLY,

        /** It has what it had before. */
        NOTHING,
    }

    private val _writing = MutableStateFlow(false)
    val writing: StateFlow<Boolean> = _writing.asStateFlow()

    /** Null while another change is on its way. */
    fun apply(profile: SensorProfile): Deferred<End>? = run { key ->
        // Right after connecting only part of the settings is known, and only that part would be saved and changed.
        if (SensorProfiles.kinds.any { it in settings.unknown.value }) return@run End.NOTHING
        val saved = SensorProfileStore.read(context, key)
        val current = settings.values.value
        val start = SensorProfiles.snapshot(current)
        if (start.keys.none { it in profile.targets }) return@run End.NOTHING
        // Only what changes now is there to be put back: the rest stays the person's own, even where the profile asks for the same. What was
        // saved is never replaced.
        val before = SensorProfiles.changes(profile.targets, current).associate { it.field to it.from } + saved?.before.orEmpty()
        if (before.isEmpty()) return@run End.ALREADY
        val applied = SensorProfileStore.Applied(profile, before, System.currentTimeMillis())
        SensorProfileStore.save(context, key, applied)
        val wanted = SensorProfiles.wanted(profile, before)
        val answered = write(wanted)
        when {
            answered && has(wanted, start) -> {
                // What is again as the person had it needs no going back. What the band doesn't tell now may be otherwise.
                val now = SensorProfiles.snapshot(settings.values.value)
                val left = before.filterNot { (field, own) -> now[field] == own }
                SensorProfileStore.save(context, key, applied.copy(before = left).takeIf { left.isNotEmpty() })
                End.DONE
            }
            answered && has(start, start) -> {
                // Nothing to go back from, so what is saved is what was there before this.
                SensorProfileStore.save(context, key, saved)
                End.NOTHING
            }
            else -> End.PARTLY
        }
    }

    /** Puts back the values from before the profile, and forgets them only once the band has them all. Null while another change is on its way. */
    fun restore(): Deferred<End>? = run { key ->
        val saved = SensorProfileStore.read(context, key) ?: return@run End.DONE
        // Before every setting is read there is nothing to compare with, and "no change" would look like "done".
        if (SensorProfiles.unread(saved.before, settings.values.value).isNotEmpty()) return@run End.PARTLY
        if (!write(saved.before) || !has(saved.before, saved.before)) return@run End.PARTLY
        SensorProfileStore.save(context, key, null)
        End.DONE
    }

    /** Waits for the band to tell all that a profile changes, or to turn it down. For seconds after connecting it has told only some of it. */
    suspend fun awaitReadings() {
        withTimeoutOrNull(ANSWER_MS) { settings.unknown.first { unknown -> SensorProfiles.kinds.none { it in unknown } } }
    }

    private fun run(change: suspend (key: String) -> End): Deferred<End>? {
        if (!_writing.compareAndSet(expect = false, update = true)) return null
        return scope.async(Dispatchers.IO) {
            val end = runCatching { band()?.let { change(it) } ?: End.NOTHING }
                .onFailure { LogBook.w("Sensor profile failed", it) }.getOrDefault(End.PARTLY)
            _writing.value = false
            end
        }
    }

    /** Whether the band has [wanted] now. The link can drop midway and take the readings with it: every field of [told] has to be there still. */
    private fun has(wanted: Map<SensorField, Int>, told: Map<SensorField, Int>): Boolean {
        val now = settings.values.value
        return SensorProfiles.unread(told, now).isEmpty() && SensorProfiles.changes(wanted, now).isEmpty()
    }

    /** One setting at a time, each patched into the newest bytes the band sent. False when one didn't go out or had no answer; a no is an answer. */
    private suspend fun write(targets: Map<SensorField, Int>): Boolean {
        val kinds = SensorProfiles.changes(targets, settings.values.value).map { it.field.kind }.distinct()
        for (kind in kinds) {
            val current = settings.values.value
            val raw = SensorProfiles.writes(SensorProfiles.changes(targets, current).filter { it.field.kind == kind }, current)[kind] ?: continue
            if (!settings.write(kind, raw) || !answered(kind)) return false
        }
        return true
    }

    /** Waits until the band settles what was just written to [kind]. */
    private suspend fun answered(kind: SettingKind): Boolean {
        val ends = memory.records.map { it.lastChange(BandSupport.setting(kind))?.outcome }
        val end = withTimeoutOrNull(ANSWER_MS) { ends.first { it != SettingOutcome.WAITING } }
        return end != null && end != SettingOutcome.NO_REPLY
    }

    private companion object {
        /** More than it takes [BandSettingsSync] to give up on an answer. */
        const val ANSWER_MS = 20_000L
    }
}
