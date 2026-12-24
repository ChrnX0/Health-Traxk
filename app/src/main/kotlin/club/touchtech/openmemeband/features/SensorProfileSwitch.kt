package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.SensorProfileStore
import club.touchtech.openmemeband.protocol.features.SensorField
import club.touchtech.openmemeband.protocol.features.SensorProfile
import club.touchtech.openmemeband.protocol.features.SensorProfiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Puts a [SensorProfile] on the band and takes it off again (idea 092). The values it replaces are
 * saved before the first write, so an interrupted change can still be undone. Changing from one profile to
 * another keeps the values from before the first one.
 */
class SensorProfileSwitch(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: BandSettingsSync,
    private val band: () -> String?,
) {
    enum class Status { IDLE, WRITING, FAILED }

    private val _status = MutableStateFlow(Status.IDLE)
    val status: StateFlow<Status> = _status.asStateFlow()
    private var job: Job? = null

    /** The failure was told: coming back to the screen doesn't tell it again. */
    fun shown() {
        _status.compareAndSet(Status.FAILED, Status.IDLE)
    }

    fun apply(profile: SensorProfile) = run { key ->
        // Right after connecting only part of the settings is known, and only that part would be saved and changed.
        if (SensorProfiles.kinds.any { it in settings.unknown.value }) return@run false
        val saved = SensorProfileStore.read(context, key)
        // A field the band only reported later is added to what was saved, never replaced.
        val before = SensorProfiles.snapshot(settings.values.value) + saved?.before.orEmpty()
        if (before.isEmpty()) return@run false
        SensorProfileStore.save(context, key, SensorProfileStore.Applied(profile, before, System.currentTimeMillis()))
        write(profile.targets)
    }

    /** Puts back the values from before the profile, and forgets them only once every write went out. */
    fun restore() = run { key ->
        val saved = SensorProfileStore.read(context, key) ?: return@run true
        // Before every setting is read there is nothing to compare with, and "no change" would look like "done".
        if (SensorProfiles.unread(saved.before, settings.values.value).isNotEmpty()) return@run false
        // Checked again after: a link that dropped midway takes the readings with it.
        val sent = write(saved.before) && SensorProfiles.unread(saved.before, settings.values.value).isEmpty()
        if (sent) SensorProfileStore.save(context, key, null)
        sent
    }

    private fun run(change: suspend (key: String) -> Boolean) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            _status.value = Status.WRITING
            val ok = runCatching { band()?.let { change(it) } ?: false }
                .onFailure { LogBook.w("Sensor profile failed", it) }.getOrDefault(false)
            _status.value = if (ok) Status.IDLE else Status.FAILED
        }
    }

    /** One setting at a time, each patched into the newest bytes the band sent. */
    private suspend fun write(targets: Map<SensorField, Int>): Boolean {
        val kinds = SensorProfiles.changes(targets, settings.values.value).map { it.field.kind }.distinct()
        for (kind in kinds) {
            val current = settings.values.value
            val raw = SensorProfiles.writes(SensorProfiles.changes(targets, current).filter { it.field.kind == kind }, current)[kind] ?: continue
            if (!settings.write(kind, raw)) return false
            delay(WRITE_SPACING_MS)
        }
        return true
    }

    private companion object {
        /** Each write is read back; the band drops requests sent in a burst. */
        const val WRITE_SPACING_MS = 1_200L
    }
}
