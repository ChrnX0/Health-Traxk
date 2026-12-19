package club.touchtech.openmemeband.protocol.session

/** Monitors a ready link using times from the same monotonic clock. */
public class LinkLiveness(
    private val idleMillis: Long,
    private val replyMillis: Long,
) {
    public enum class Action { WAIT, PROBE, RECONNECT }

    private var probeAt: Long? = null

    public fun check(now: Long, lastRead: Long): Action {
        val outstanding = probeAt
        if (outstanding != null && lastRead < outstanding) {
            return if (now - outstanding >= replyMillis) Action.RECONNECT else Action.WAIT
        }
        probeAt = null
        if (now - lastRead < idleMillis) return Action.WAIT
        probeAt = now
        return Action.PROBE
    }
}
