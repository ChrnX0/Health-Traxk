package club.touchtech.openmemeband.ui.band

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A change sent to the band, its answer and "Try again". */
class SendUntilChangedTest {
    private val list = MutableStateFlow<List<String>?>(listOf("07:00"))
    private var sent = 0

    @Test
    fun `trying again after a late answer doesn't add a second alarm`() = runTest {
        val before = list.value
        backgroundScope.launch {
            delay(6_000)
            list.value = listOf("07:00", "08:00")
        }
        val send = { sent++; true }
        assertEquals(Sent.NO_ANSWER, sendUntilChanged(list, before, 5_000, send))
        delay(2_000)
        assertEquals(Sent.CHANGED, sendUntilChanged(list, before, 5_000, send))
        assertEquals(1, sent)
    }

    @Test
    fun `out of reach nothing is waited for`() = runTest {
        assertEquals(Sent.OFFLINE, sendUntilChanged(list, list.value, 5_000) { false })
        assertEquals(0, testScheduler.currentTime)
    }

    @Test
    fun `an answer that comes while sending counts`() = runTest {
        assertEquals(Sent.CHANGED, sendUntilChanged(list, list.value, 5_000) { list.value = emptyList(); true })
    }
}
