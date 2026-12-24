package club.touchtech.openmemeband.ui.bandsettings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.PhoneLocation
import club.touchtech.openmemeband.features.WeatherPlace
import club.touchtech.openmemeband.features.withCity
import club.touchtech.openmemeband.features.withMainCity
import club.touchtech.openmemeband.features.withOrder
import club.touchtech.openmemeband.ui.band.BandMessage
import club.touchtech.openmemeband.ui.band.undoable
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** Where "Use my location" is. */
enum class Locate { IDLE, LOCATING, DONE, NO_FIX, NO_PERMISSION }

/**
 * The weather's cities: the main one and the others, picked by hand or, for the main one, from the phone's rough location, once or
 * following the phone. That one is saved with coordinates rounded to about a kilometre; logs say what happened, never where.
 */
class WeatherPlaceViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features

    private val _state = MutableStateFlow(Locate.IDLE)
    val state: StateFlow<Locate> = _state.asStateFlow()

    private val _messages = Channel<BandMessage>(Channel.BUFFERED)
    internal val messages: Flow<BandMessage> = _messages.receiveAsFlow()

    private var job: Job? = null

    /** The city picked by hand is the main one from now on, and stays put. */
    fun setMain(place: WeatherPlace) {
        LogBook.i("Weather place chosen")
        hub.update { it.withMainCity(place) }
    }

    fun add(place: WeatherPlace) {
        LogBook.i("Weather city added")
        hub.update { it.withCity(place) }
    }

    fun putInOrder(cities: List<WeatherPlace>) = hub.update { it.withOrder(cities) }

    /** Takes [place] off the list, where the screen calls it [name], and offers to put it back where it was. */
    fun remove(place: WeatherPlace, name: String) {
        val at = hub.state.value.weatherCities.indexOf(place)
        if (at < 0) return
        LogBook.i("Weather city removed")
        hub.update { it.copy(weatherCities = it.weatherCities - place) }
        _messages.trySend(undoable(R.string.weather_cities_removed, listOf(name)) { hub.update { it.withCity(place, at) } })
    }

    fun locate(follow: Boolean) {
        if (job?.isActive == true) return
        val app = getApplication<Application>()
        if (!PhoneLocation.allowed(app)) {
            _state.value = Locate.NO_PERMISSION
            return
        }
        _state.value = Locate.LOCATING
        job = viewModelScope.launch {
            val fix = PhoneLocation.roughFix(app, maxAgeMs = FRESH_MS, wait = true)
            if (fix == null) {
                LogBook.i("Weather location: no fix")
                _state.value = Locate.NO_FIX
                return@launch
            }
            val place = PhoneLocation.placeFor(app, fix)
            LogBook.i("Weather place from the phone's location, follow $follow")
            hub.update { if (follow) it.copy(weatherPlace = place, weatherFollow = true, weatherOn = true) else it.withMainCity(place) }
            _state.value = Locate.DONE
        }
    }

    /** In follow mode, checks whether the phone has moved (cheap: last-known fix only, fetches only when stale). */
    fun refreshFollowed() {
        if (!hub.state.value.weatherFollow) return
        viewModelScope.launch { hub.weather.pushFresh() }
    }

    /** While the page is open it has the weather of now, with the band in reach or not. */
    fun keepFresh() {
        viewModelScope.launch { hub.weather.keepFresh() }
    }

    fun reset() {
        if (_state.value != Locate.LOCATING) _state.value = Locate.IDLE
    }

    private companion object {
        const val FRESH_MS = 10 * 60_000L
    }
}
