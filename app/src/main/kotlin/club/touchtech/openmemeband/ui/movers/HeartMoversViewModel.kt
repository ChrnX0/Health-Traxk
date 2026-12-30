package club.touchtech.openmemeband.ui.movers

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.MomentSource
import club.touchtech.openmemeband.features.appLabelOrNull
import club.touchtech.openmemeband.health.HeartLife
import club.touchtech.openmemeband.health.MomentLog
import club.touchtech.openmemeband.health.PhoneDay
import club.touchtech.openmemeband.health.UsualChanges
import club.touchtech.openmemeband.protocol.discovery.LifeThing
import club.touchtech.openmemeband.ui.alerts.Access
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the pulse of this person goes along with. It is worked out on this phone, and nothing of it leaves it. */
@OptIn(ExperimentalCoroutinesApi::class)
class HeartMoversViewModel(application: Application) : AndroidViewModel(application) {
    private val features = application.features
    private val log = MomentLog.get(application)

    /** What Android doesn't allow. Nothing tells of a change there, so it is what the page saw last, and null before it has looked. */
    private val denied = MutableStateFlow<Set<Access>?>(null)

    /** The sources that are on, as soon as one is turned. */
    internal val on: StateFlow<Set<MomentSource>> =
        features.state.map { it.moments }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), features.state.value.moments)

    internal val state: StateFlow<MoversState?> = combine(
        combine(features.state.map { it.moments }.distinctUntilChanged(), denied.filterNotNull()) { on, _ -> on },
        combine(features.health.store.changes, log.changes, UsualChanges.flow, PhoneDay.current) { _, _, _, _ -> },
    ) { on, _ -> on }
        .mapLatest { read(it) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private suspend fun read(on: Set<MomentSource>): MoversState {
        // The apps of today are only asked of Android now and then.
        features.moments.upToNow()
        val app = getApplication<Application>()
        val zone = ZoneId.systemDefault()
        return MoversState.of(HeartLife.of(app, features.health.store, log, on, zone), log, app::appLabelOrNull, zone)
    }

    /** The page is back in sight, with [now] what Android doesn't allow. */
    internal fun see(now: Set<Access>) {
        denied.value = now
        // Without a word from Android, the watch over places would only begin with the next start of the app.
        features.moments.check()
    }

    fun turn(source: MomentSource, on: Boolean) = features.update { it.copy(moments = if (on) it.moments + source else it.moments - source) }

    fun namePlace(id: Long, name: String?) = change { namePlace(id, name) }

    internal fun leaveOut(mover: Mover, name: String) = change { leaveOut(MomentLog.LeftOut(mover.thing.kind.group, mover.thing.key, name)) }

    internal fun takeBack(one: MomentLog.LeftOut) = change { takeBack(one) }

    /** All that was noted so far. What is in the calendar and in the calls of the phone stays there. */
    fun erase() {
        viewModelScope.launch { features.moments.erase() }
    }

    private fun change(what: MomentLog.() -> Unit) {
        viewModelScope.launch { features.moments.change(what) }
    }
}
