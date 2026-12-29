package club.touchtech.openmemeband.ui.hometest

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HomeTestStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.ZoneId

/** What the pages of the tests done at home are told by. */
class HomeTestsViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val profile = hub.store.state.map { it.profile }.distinctUntilChanged()

    /** What the page of the balance on one leg is told by, and again as any of it changes. */
    internal fun balance(zone: ZoneId): Flow<BalancePage> =
        combine(HomeTestStore.changes, profile) { _, profile -> BalancePage(HomeTestStore.tries(getApplication()), profile, zone) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** Deletes the tries on one leg that were begun at one of these seconds. */
    internal fun deleteTries(begun: Set<Long>) {
        viewModelScope.launch(Dispatchers.IO) { HomeTestStore.deleteTries(getApplication(), begun) }
    }
}
