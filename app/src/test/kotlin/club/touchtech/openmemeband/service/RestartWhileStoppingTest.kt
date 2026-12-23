package club.touchtech.openmemeband.service

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Turning the connection off and right back on. */
class RestartWhileStoppingTest {
    @Test
    fun `a start that comes while the old run ends runs again`() = runTest {
        var runs = 0
        val answers = ArrayDeque(listOf(false, true))
        runUntilNoStartIsWaiting({ runs++ }, { answers.removeFirst() })
        assertEquals(2, runs)
    }

    @Test
    fun `without one it runs once`() = runTest {
        var runs = 0
        runUntilNoStartIsWaiting({ runs++ }, { true })
        assertEquals(1, runs)
    }
}
