package club.touchtech.openmemeband.features

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Installing a file on the band: its answer may come before the upload is over for us. */
class FirstDuringTest {
    private val replies = MutableSharedFlow<Any>(extraBufferCapacity = 8)

    @Test
    fun `an answer that comes during the upload counts`() = runTest {
        assertEquals("installed", replies.firstDuring(1_000, { it as? String }) {
            replies.emit(1)
            replies.emit("installed")
            delay(5_000)
        })
    }

    @Test
    fun `one that comes later counts until the time is over`() = runTest {
        backgroundScope.launch {
            delay(5_500)
            replies.emit("installed")
        }
        assertEquals("installed", replies.firstDuring(1_000, { it as? String }) { delay(5_000) })
        assertNull(replies.firstDuring(1_000, { it as? String }) {})
    }
}
