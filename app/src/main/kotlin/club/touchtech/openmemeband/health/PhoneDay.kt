package club.touchtech.openmemeband.health

import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Today's date as something a screen can watch: a page left open past midnight moves on by itself. */
object PhoneDay {
    private val _current = MutableStateFlow(LocalDate.now())
    val current: StateFlow<LocalDate> = _current.asStateFlow()

    fun follow() {
        _current.value = LocalDate.now()
    }
}
