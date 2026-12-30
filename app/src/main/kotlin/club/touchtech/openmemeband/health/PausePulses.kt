package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.NightRecording
import club.touchtech.openmemeband.protocol.activity.PulsePoint
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent

/** What is shown before a pause and after it, in ms: the pulse answers a pause mostly once it is over. */
private const val BEFORE_MS = 30_000L
private const val AFTER_MS = 45_000L

/** Fewer beats than this in all that time make no line to look at. */
private const val FEWEST = 20

/** A recording begun longer before a pause than this can't reach it. */
private const val LONGEST_S = 16 * 3_600L

/**
 * The pulse around one thing the CPAP noted: the [points] from [from] to [to], all Unix ms. [pauseFrom] and [pauseTo] are the same when the CPAP
 * didn't say how long it lasted. No [points]: the band was recording and saw no pulse to speak of.
 */
internal class PausePulse(val from: Long, val to: Long, val pauseFrom: Long, val pauseTo: Long, val points: List<PulsePoint>)

/**
 * The pulse around each of [events] that the CPAP counts, out of the night recordings that were running then. An event that none was running for has
 * no entry. The times are each device's own: neither clock is corrected against the other.
 */
internal fun pausePulses(context: Context, events: List<BreathingEvent>): Map<BreathingEvent, PausePulse> {
    val timed = events.filter { it.kind.counts && it.time != null }
    if (timed.isEmpty()) return emptyMap()
    val times = timed.map { it.time!! }
    val found = HashMap<BreathingEvent, PausePulse>()
    // One file at a time: each is over a megabyte.
    for (kept in RecordingStore.list(context).filter { it.id.timestamp in (times.min() - LONGEST_S)..times.max() }) {
        val night = RecordingStore.read(context, kept.key) ?: continue
        for (event in timed) {
            val pulse = night.around(event) ?: continue
            if (pulse.points.size > (found[event]?.points?.size ?: -1)) found[event] = pulse
        }
    }
    return found
}

private fun NightRecording.around(event: BreathingEvent): PausePulse? {
    val lasted = event.length?.times(1_000L) ?: 0
    val pauseFrom = (event.start ?: (event.end!! - lasted / 1_000)) * 1_000
    val pauseTo = pauseFrom + lasted
    // Only a recording that was running all through the pause says anything of it.
    val began = timeOf(0) ?: return null
    val ended = timeOf(readings) ?: return null
    if (pauseFrom < began || pauseTo > ended) return null
    val from = pauseFrom - BEFORE_MS
    val to = pauseTo + AFTER_MS
    val points = pulse(from, to)
    return PausePulse(from, to, pauseFrom, pauseTo, if (points.size < FEWEST) emptyList() else points)
}
