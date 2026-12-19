package club.touchtech.openmemeband.protocol.activity

/** Selects the recent export interval. Epoch seconds in UTC. */
public object HealthExportWindow {
    private const val DAY_SECONDS = 86_400L

    public fun from(
        now: Long,
        lastSuccess: Long,
        allowedWrites: Set<String>,
        previousWrites: Set<String>,
        includeRecentHistory: Boolean = false,
    ): Long = when {
        includeRecentHistory || lastSuccess <= 0L || lastSuccess > now ||
            allowedWrites.any { it !in previousWrites } -> now - 30 * DAY_SECONDS
        else -> lastSuccess - DAY_SECONDS
    }
}
