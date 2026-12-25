package club.touchtech.openmemeband.protocol.activity

import kotlin.math.abs

/**
 * How far the heart rate fell 1 and 2 minutes after the workout ended (idea 032). It counts from the last reading of the
 * workout, not from the peak: a peak in the middle of a run is followed by more running, which says nothing about recovery. Nor from
 * the end that the band wrote down: whoever pauses to press the button has been resting since.
 */
public data class HeartRateRecovery(val endBpm: Int, val oneMinute: Drop?, val twoMinutes: Drop?) {
    /**
     * [exact] when both heart rates were read within seconds of their moment. Otherwise nobody knows when one of them was: a minute's was made
     * somewhere in that minute, and the band may say an old number again. [bpm] is then only about right, good to show and not to hold
     * against another workout.
     */
    public data class Drop(val bpm: Int, val exact: Boolean)

    public companion object {
        /** How long before the end the last reading may be, and how far from its own moment one after it. */
        private const val BEFORE_END_S = 60L
        private const val WINDOW_S = 30L

        /** How near its moment a reading has to be to count as made in it: the heart rate falls some two or three beats in that time. */
        private const val CLOSE_S = 5L

        /** Where in its minute the reading of a minute is taken to be: from the middle it is never more than half a minute off. */
        private const val MIDDLE_S = 30L

        /**
         * From the workout's own readings and the ones that went on after it ([seconds]), and from the all-day ones, each told at the start
         * of the minute it was made in ([minutes]). Null without a reading at the [end] (Unix s), or without one after it that is no higher.
         */
        public fun of(seconds: HeartRates, minutes: HeartRates, end: Long): HeartRateRecovery? {
            val known = readings(seconds, end, timed = true) + readings(minutes, end, timed = false)
            val last = known.filter { it.at in end - BEFORE_END_S..end }.maxWithOrNull(compareBy({ it.timed }, { it.at })) ?: return null
            fun drop(after: Long): Drop? {
                val moment = last.at + after
                val near = known.filter { it.at > end && abs(it.at - moment) <= WINDOW_S }
                // What stood at the moment, had it just come. Otherwise what came nearest to it.
                val then = near.lastOrNull { it.at <= moment && it.madeAt(moment) }
                    ?: near.minWithOrNull(compareBy({ !it.madeAt(moment) }, { abs(it.at - moment) })) ?: return null
                return Drop(last.bpm - then.bpm, last.timed && then.madeAt(moment)).takeIf { it.bpm >= 0 }
            }
            val one = drop(60)
            val two = drop(120)
            return if (one == null && two == null) null else HeartRateRecovery(last.bpm, one, two)
        }

        private class Reading(val at: Long, val bpm: Int, val timed: Boolean) {
            fun madeAt(moment: Long) = timed && abs(at - moment) <= CLOSE_S
        }

        /**
         * After the [end] the seconds are what the band's live stream said, and until it has a new number that may be an old one again.
         * So there each number counts once, from the moment it came.
         */
        private fun readings(rates: HeartRates, end: Long, timed: Boolean): List<Reading> {
            val shift = if (timed) 0 else MIDDLE_S
            return (rates.placeOf(end - BEFORE_END_S - shift) until rates.placeOf(end + 120 + WINDOW_S + 1))
                .filter { !timed || rates.times[it] <= end || it == 0 || rates.bpm[it] != rates.bpm[it - 1] }
                .map { Reading(rates.times[it] + shift, rates.bpm[it], timed) }
        }
    }
}
