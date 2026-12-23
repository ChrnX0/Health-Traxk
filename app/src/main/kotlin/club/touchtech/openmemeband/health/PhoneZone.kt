package club.touchtech.openmemeband.health

import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The phone's time zone as something a screen can watch: one that shows hours draws them again after a trip. */
object PhoneZone {
    private val _current = MutableStateFlow(ZoneId.systemDefault())
    val current: StateFlow<ZoneId> = _current.asStateFlow()

    fun follow() {
        _current.value = ZoneId.systemDefault()
    }
}
