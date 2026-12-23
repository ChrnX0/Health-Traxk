package club.touchtech.openmemeband.features

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** Why the band didn't take a change. */
enum class BandRefusal { REFUSED, FULL }

/** How the band says no about one of the lists it keeps: to reading it, and to changing it. */
class ListAnswers {
    private val _readRefused = MutableStateFlow(false)

    /** The last request for the list was refused, so what the band holds is unknown. */
    val readRefused: StateFlow<Boolean> = _readRefused.asStateFlow()

    private val _refusals = MutableSharedFlow<BandRefusal>(extraBufferCapacity = 4)

    /** Emits each time the band turns down a change. */
    val refusals: SharedFlow<BandRefusal> = _refusals.asSharedFlow()

    /** The list was asked for, or it came. */
    fun clear() {
        _readRefused.value = false
    }

    fun readRefused() {
        _readRefused.value = true
    }

    fun refused(why: BandRefusal = BandRefusal.REFUSED) {
        _refusals.tryEmit(why)
    }
}
