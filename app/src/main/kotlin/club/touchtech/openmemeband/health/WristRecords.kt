package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.RecordMark
import club.touchtech.openmemeband.protocol.activity.WorkoutRecords
import club.touchtech.openmemeband.protocol.activity.WorkoutRecords.Kind
import club.touchtech.openmemeband.protocol.features.SportBests

/** The record of a [kind] for the band, which goes to it at [goesAt], in epoch seconds; null when nothing keeps it from going now. */
internal data class WristRecord(val sport: Sports.Sport, val kind: Kind, val mark: RecordMark, val goesAt: Long?)

/**
 * The records of the page Recordes that the band is told of at [now]. It can't be told later that one was wrong, so a workout waits a day before it
 * goes, the time there is to leave it out. Where the last record still waits, the one that stood before it goes.
 */
internal fun List<HealthStore.Workout>.wristRecords(leftOut: Set<Long>, now: Long): List<WristRecord> {
    val goesAt = associate { it.start to it.end + WAIT_S }
    val waited = filter { goesAt.getValue(it.start) <= now }.records(leftOut, emptyMap()).associate { it.sport.code to it.of }
    return records(leftOut, emptyMap()).filter { it.sport.code in SportBests.SPORTS }.flatMap { s ->
        TOLD.flatMap { kind ->
            val goes = waited[s.sport.code]?.standing(kind)
            val waits = s.of.standing(kind)?.takeIf { it != goes }
            listOfNotNull(goes?.let { WristRecord(s.sport, kind, it, null) }, waits?.let { WristRecord(s.sport, kind, it, goesAt.getValue(it.start)) })
        }
    }
}

/** The message with those of them that may go now; null with none. */
internal fun List<WristRecord>.toSend(): SportBests? = filter { it.goesAt == null }.groupBy { it.sport.code }.toSortedMap().map { (code, of) ->
    fun value(kind: Kind) = of.firstOrNull { it.kind == kind }?.mark?.value ?: 0
    SportBests.Best(code, value(Kind.DURATION), value(Kind.DISTANCE))
}.takeIf { it.isNotEmpty() }?.let(::SportBests)

private fun WorkoutRecords.Sport.standing(kind: Kind): RecordMark? = records.firstOrNull { it.kind == kind }?.standing

private val TOLD = listOf(Kind.DISTANCE, Kind.DURATION)
private const val WAIT_S = 86_400L
