package club.touchtech.openmemeband.ui.sounds

import android.app.Application
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.health.ListenedNight
import club.touchtech.openmemeband.health.SoundsWithSleep
import club.touchtech.openmemeband.health.listenings
import club.touchtech.openmemeband.health.nights
import club.touchtech.openmemeband.health.pauses
import club.touchtech.openmemeband.health.soundNight
import club.touchtech.openmemeband.health.stretches
import club.touchtech.openmemeband.protocol.activity.PauseNight
import club.touchtech.openmemeband.sounds.Hearing
import club.touchtech.openmemeband.sounds.ListeningService
import club.touchtech.openmemeband.sounds.NIGHT_HEARD
import club.touchtech.openmemeband.ui.band.BandScreenViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** One listened night as its page shows it, with the pauses in the breathing of the sleep beside it. */
internal class SoundPage(val both: SoundsWithSleep, val pauses: PauseNight?)

/** The nights that the phone listened to, and the one that it is listening to now. */
class SoundsViewModel(application: Application) : BandScreenViewModel(application) {
    private val store = hub.health.store

    internal val now: StateFlow<Hearing?> get() = hub.nightSounds.now

    /** How loud each of the last moments was, 0 to 1; null where the microphone gave nothing. */
    internal val loudness: StateFlow<List<Float?>> get() = hub.nightSounds.loudness

    /** Newest first. Null until they were read. */
    internal val nights: StateFlow<List<ListenedNight>?> = store.changes
        .map { store.listenings().nights() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Until a night was heard on this phone the pages are in testing. */
    val proven: StateFlow<Boolean> = hub.settingMemory.records.map { NIGHT_HEARD in it.proven }
        .stateIn(viewModelScope, SharingStarted.Eagerly, NIGHT_HEARD in hub.settingMemory.records.value.proven)

    /** Moves when a night comes or goes; one that is open is read again when it does. */
    val changes: StateFlow<Long> get() = store.changes

    /** The night that began at [start]. Null when it isn't on the phone. */
    internal suspend fun night(start: Long, zone: ZoneId): SoundPage? = withContext(Dispatchers.IO) {
        store.soundNight(start, zone)?.let { both -> SoundPage(both, both.day?.let { store.pauses(it.stretches) }) }
    }

    fun listen() = ListeningService.start(getApplication<Application>())

    fun stop() = ListeningService.stop(getApplication<Application>())
}
