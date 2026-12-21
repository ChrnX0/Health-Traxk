package club.touchtech.openmemeband.protocol.data

import java.security.MessageDigest

/** Permission for another app to read some of the data, until a date or until it is withdrawn. */
public data class AccessGrant(
    val id: String,
    /** What the user calls the app they gave it to. */
    val label: String,
    /** SHA-256 of the key that was handed over; the key itself isn't kept. */
    val keyHash: String,
    val scopes: Set<Scope>,
    val createdAt: Long,
    val until: Long,
    /** Unix seconds of the oldest data it can read. */
    val oldest: Long,
    val revokedAt: Long? = null,
) {
    public enum class Scope { STEPS, HEART_RATE, SLEEP, WORKOUTS }

    public enum class State { ACTIVE, EXPIRED, REVOKED }

    public fun state(now: Long): State = when {
        revokedAt != null -> State.REVOKED
        // A clock set back to before it was made doesn't bring a grant back to life.
        now >= until || now < createdAt -> State.EXPIRED
        else -> State.ACTIVE
    }
}

public object AccessGrants {
    public enum class Outcome { ALLOWED, UNKNOWN_KEY, EXPIRED, REVOKED, OUT_OF_SCOPE }

    public data class Decision(val outcome: Outcome, val grant: AccessGrant?)

    /** One try at reading, allowed or not. */
    public data class Read(val at: Long, val grant: String?, val app: String, val scope: AccessGrant.Scope?, val outcome: Outcome, val rows: Int)

    public fun hash(key: String): String =
        MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** Everything is refused unless an active grant names [scope]. */
    public fun decide(grants: List<AccessGrant>, key: String?, scope: AccessGrant.Scope?, now: Long): Decision {
        val given = key?.let { hash(it).toByteArray() }
        val grant = given?.let { h -> grants.firstOrNull { MessageDigest.isEqual(it.keyHash.toByteArray(), h) } }
            ?: return Decision(Outcome.UNKNOWN_KEY, null)
        val outcome = when (grant.state(now)) {
            AccessGrant.State.REVOKED -> Outcome.REVOKED
            AccessGrant.State.EXPIRED -> Outcome.EXPIRED
            AccessGrant.State.ACTIVE -> if (scope != null && scope in grant.scopes) Outcome.ALLOWED else Outcome.OUT_OF_SCOPE
        }
        return Decision(outcome, grant)
    }

    /** The part of what was asked for (Unix seconds, [to] excluded) that [grant] covers; null when none of it. */
    public fun range(grant: AccessGrant, from: Long?, to: Long?, now: Long, longest: Long): LongRange? {
        val end = minOf(to ?: now, now)
        val start = maxOf(from ?: grant.oldest, grant.oldest)
        if (start >= end) return null
        // The newest part when more is asked for than one read may return.
        return maxOf(start, end - longest) until end
    }
}
