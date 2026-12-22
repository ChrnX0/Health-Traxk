package club.touchtech.openmemeband.protocol.data

import club.touchtech.openmemeband.protocol.data.AccessGrant.Scope
import club.touchtech.openmemeband.protocol.data.AccessGrants.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AccessGrantsTest {
    private val grant = AccessGrant("a", "Tasker", AccessGrants.hash("key"), setOf(Scope.STEPS), createdAt = 1_000, until = 2_000, oldest = 500)

    private fun outcome(key: String?, scope: Scope?, now: Long, g: AccessGrant = grant) = AccessGrants.decide(listOf(g), key, scope, now).outcome

    @Test
    fun refusesUnlessAnActiveGrantNamesTheScope() {
        assertEquals(Outcome.ALLOWED, outcome("key", Scope.STEPS, 1_500))
        assertEquals(Outcome.UNKNOWN_KEY, outcome(null, Scope.STEPS, 1_500))
        assertEquals(Outcome.UNKNOWN_KEY, outcome("Key", Scope.STEPS, 1_500))
        assertEquals(Outcome.UNKNOWN_KEY, outcome(grant.keyHash, Scope.STEPS, 1_500))
        assertEquals(Outcome.OUT_OF_SCOPE, outcome("key", Scope.SLEEP, 1_500))
        assertEquals(Outcome.OUT_OF_SCOPE, outcome("key", null, 1_500))
        assertEquals(Outcome.EXPIRED, outcome("key", Scope.STEPS, 2_000))
        assertEquals(Outcome.EXPIRED, outcome("key", Scope.STEPS, 999))
        assertEquals(Outcome.REVOKED, outcome("key", Scope.STEPS, 1_500, grant.copy(revokedAt = 1_400)))
        assertEquals(Outcome.UNKNOWN_KEY, AccessGrants.decide(emptyList(), "key", Scope.STEPS, 1_500).outcome)
    }

    @Test
    fun rangeStaysInsideTheGrant() {
        assertEquals(500L until 1_500L, AccessGrants.range(grant, null, null, 1_500, 10_000))
        assertEquals(600L until 700L, AccessGrants.range(grant, 600, 700, 1_500, 10_000))
        assertEquals(500L until 1_500L, AccessGrants.range(grant, 0, 9_999, 1_500, 10_000))
        assertEquals(1_400L until 1_500L, AccessGrants.range(grant, null, null, 1_500, 100))
        assertNull(AccessGrants.range(grant, 0, 400, 1_500, 100))
        assertNull(AccessGrants.range(grant, 1_600, null, 1_500, 100))
    }
}
