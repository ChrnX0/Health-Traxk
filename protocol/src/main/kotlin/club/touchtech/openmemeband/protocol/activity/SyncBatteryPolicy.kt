package club.touchtech.openmemeband.protocol.activity

/**
 * Pure policy for battery-adaptive activity sync (roadmap item 006).
 *
 * When enabled and either the band or the phone is at or below [thresholdPercent], older
 * non-sleep historical files are deferred (left unacknowledged on the band for the next
 * normal-battery sync), while sleep files and today's/current files are prioritized.
 */
public object SyncBatteryPolicy {
    public const val DEFAULT_LOW_BATTERY_PERCENT: Int = 20

    public enum class Reason {
        NONE,
        BAND_LOW_BATTERY,
        PHONE_LOW_BATTERY,
        BOTH_LOW_BATTERY,
    }

    public data class Decision(
        public val active: Boolean,
        public val reason: Reason,
        public val bandBatteryPercent: Int?,
        public val phoneBatteryPercent: Int?,
        public val selected: List<ActivityFileId>,
        public val deferred: List<ActivityFileId>,
    )

    /** Oldest first; for one workout the summary, then details, then GPS. */
    public val DEFAULT_FETCH_ORDER: Comparator<ActivityFileId> = compareBy(
        { it.timestamp },
        { it.zoneQuarterHours },
        { it.type },
        { it.subtype },
        {
            when (it.detailType) {
                1 -> 0
                0 -> 1
                else -> it.detailType
            }
        },
        { it.version },
    )

    public fun isSleepKind(kind: ActivityKind): Boolean =
        kind == ActivityKind.SLEEP_STAGES || kind == ActivityKind.SLEEP_DETAILS

    public fun plan(
        enabled: Boolean,
        bandBatteryPercent: Int?,
        phoneBatteryPercent: Int?,
        currentIds: Set<ActivityFileId>,
        earlierIds: Set<ActivityFileId>,
        reusableEarlierIds: Set<ActivityFileId> = emptySet(),
        thresholdPercent: Int = DEFAULT_LOW_BATTERY_PERCENT,
        defaultOrder: Comparator<ActivityFileId> = DEFAULT_FETCH_ORDER,
    ): Decision {
        val validBand = bandBatteryPercent?.takeIf { it in 0..100 }
        val validPhone = phoneBatteryPercent?.takeIf { it in 0..100 }
        val threshold = thresholdPercent.coerceIn(5, 50)
        val bandLow = validBand != null && validBand <= threshold
        val phoneLow = validPhone != null && validPhone <= threshold
        val pendingEarlier = earlierIds - reusableEarlierIds - currentIds

        if (!enabled || (!bandLow && !phoneLow)) {
            return Decision(
                active = false,
                reason = Reason.NONE,
                bandBatteryPercent = validBand,
                phoneBatteryPercent = validPhone,
                selected = (pendingEarlier + currentIds).sortedWith(defaultOrder),
                deferred = emptyList(),
            )
        }

        val reason = when {
            bandLow && phoneLow -> Reason.BOTH_LOW_BATTERY
            bandLow -> Reason.BAND_LOW_BATTERY
            else -> Reason.PHONE_LOW_BATTERY
        }

        val (earlierSleep, deferred) = pendingEarlier.partition { isSleepKind(it.kind) }
        val priorityOrder = compareBy<ActivityFileId>(
            { if (isSleepKind(it.kind)) 0 else 1 },
            { if (it in currentIds) 0 else 1 },
            { -it.timestamp },
            {
                when (it.detailType) {
                    1 -> 0
                    0 -> 1
                    else -> it.detailType
                }
            },
            { it.type },
            { it.subtype },
            { it.version },
        )

        return Decision(
            active = true,
            reason = reason,
            bandBatteryPercent = validBand,
            phoneBatteryPercent = validPhone,
            selected = (earlierSleep + currentIds).sortedWith(priorityOrder),
            deferred = deferred.sortedWith(defaultOrder),
        )
    }
}
