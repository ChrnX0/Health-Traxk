package club.touchtech.openmemeband.ui.hometest

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HomeTestStore
import club.touchtech.openmemeband.health.HomeWalk
import club.touchtech.openmemeband.health.PhoneGps
import club.touchtech.openmemeband.health.measured
import club.touchtech.openmemeband.health.measuredUntil
import club.touchtech.openmemeband.health.weighings
import club.touchtech.openmemeband.protocol.hometest.ChairTry
import club.touchtech.openmemeband.protocol.hometest.OneLegTry
import club.touchtech.openmemeband.protocol.hometest.StandTry
import club.touchtech.openmemeband.service.HomeWalkService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.ZoneId
import kotlin.math.roundToInt

/** What the pages of the tests done at home are told by. */
class HomeTestsViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val health = hub.health
    private val profile = hub.store.state.map { it.profile }.distinctUntilChanged()

    /** What the page of the balance on one leg is told by, and again as any of it changes. */
    internal fun balance(zone: ZoneId): Flow<BalancePage> =
        combine(HomeTestStore.changes, profile) { _, profile ->
            BalancePage(HomeTestStore.tries(getApplication()), profile, zone, HomeTestStore.tapped(getApplication()))
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

    internal fun keepTry(tried: OneLegTry) {
        viewModelScope.launch(Dispatchers.IO) { HomeTestStore.save(getApplication(), tried) }
    }

    /** Whether somebody else taps the time, for the next test too. */
    internal fun setTapped(tapped: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { HomeTestStore.setTapped(getApplication(), tapped) }
    }

    /** Deletes the tries on one leg that were begun at one of these seconds. */
    internal fun deleteTries(begun: Set<Long>) {
        viewModelScope.launch(Dispatchers.IO) { HomeTestStore.deleteTries(getApplication(), begun) }
    }

    /** What the page of the five rises from a chair is told by. */
    internal fun chair(zone: ZoneId): Flow<ChairPage> =
        combine(HomeTestStore.changes, profile) { _, profile -> ChairPage(HomeTestStore.chairs(getApplication()), profile, zone) }
            .distinctUntilChanged().flowOn(Dispatchers.IO)

    internal fun keepChair(tried: ChairTry) {
        viewModelScope.launch(Dispatchers.IO) { HomeTestStore.save(getApplication(), tried) }
    }

    internal fun deleteChair(at: Long) {
        viewModelScope.launch(Dispatchers.IO) { HomeTestStore.deleteChair(getApplication(), at) }
    }

    /** What the page of lying and standing is told by. A pressure of the cuff that comes later fills its place. */
    internal fun stand(zone: ZoneId): Flow<StandPage> =
        combine(HomeTestStore.changes, health.store.changes, health.others.state.map { it.version }.distinctUntilChanged()) { _, _, _ ->
            val tries = HomeTestStore.stands(getApplication()).sortedByDescending { it.at }
            val cuff = if (tries.isEmpty()) emptyList()
            else health.store.measured("pressure", tries.last().at - StandPage.BEFORE_S, tries.first().at + StandPage.AFTER_S)
            StandPage(tries, StandPage.cuffs(cuff), zone)
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

    internal fun keepStand(stood: StandTry) {
        viewModelScope.launch(Dispatchers.IO) { HomeTestStore.save(getApplication(), stood) }
    }

    internal fun deleteStand(at: Long) {
        viewModelScope.launch(Dispatchers.IO) { HomeTestStore.deleteStand(getApplication(), at) }
    }

    /** The pulse the band tells of, while [watchPulse] is on. */
    internal val pulse get() = health.live.value?.heartRate

    /** Each pulse as it arrives, unlike [pulse], which stays for a while after the band stops telling. */
    internal val pulses = health.liveUpdates

    /** The test of lying and standing that is under way: it outlives the screen, which Android may make anew. */
    internal var standRun: StandRun? = null

    internal fun watchPulse(on: Boolean) = health.watchLive(on)

    /** The walk of six minutes that somebody prepares, that is under way, or whose result nobody has seen yet. */
    internal val walking: StateFlow<HomeWalk.State?> get() = health.walk.state

    /** The walk itself, which goes on without the page on which it is taken. */
    internal val homeWalk: HomeWalk get() = health.walk

    /** Of a workout, whoever began it: nobody rests in the middle of one. */
    internal val workout: StateFlow<PhoneGps.State> get() = health.workout

    /** What is known before a walk, and again as any of it changes. */
    internal fun before(): Flow<BeforeWalk> =
        combine(HomeTestStore.changes, health.store.changes, health.others.state.map { it.version }.distinctUntilChanged()) { _, _, _ ->
            BeforeWalk(HomeTestStore.walks(getApplication()), health.store.measured("pressure", 0, measuredUntil(), limit = 1).firstOrNull())
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** What the page of the walk of six minutes is told by, and again as any of it changes. */
    internal fun walk(zone: ZoneId): Flow<WalkPage> {
        val person = hub.store.state.map { it.profile to it.weights }.distinctUntilChanged()
        val others = health.others.state.map { it.version }.distinctUntilChanged()
        return combine(person, others, health.store.changes, HomeTestStore.changes) { (profile, weights), _, _, _ ->
            val walks = HomeTestStore.walks(getApplication())
            val measured = if (walks.isEmpty()) emptyList() else health.store.weighings()
            val weighed = walks.mapNotNull { walk ->
                val dayAfter = zone.dayOf(walk.at).plusDays(1).atStartOfDay(zone).toEpochSecond()
                weights.by(dayAfter, measured)?.let { walk.at to it.kg.toDouble() }
            }
            WalkPage(walks, profile, weighed.toMap(), zone)
        }.distinctUntilChanged().flowOn(Dispatchers.IO)
    }

    /** What came of the walk is in sight: it is over for good, and its notification says nothing new. */
    internal fun walkSeen() {
        health.walk.close()
        if (walking.value == null) HomeWalkService.clear(getApplication())
    }

    /** How hard the walk begun [at] this second was to the user. Null takes the number back. */
    internal fun rateWalk(at: Long, effort: Int?) {
        viewModelScope.launch(Dispatchers.IO) { HomeTestStore.change(getApplication(), at) { it.copy(effort = effort) } }
    }

    internal fun deleteWalk(at: Long) {
        viewModelScope.launch(Dispatchers.IO) { HomeTestStore.deleteWalk(getApplication(), at) }
    }
}
