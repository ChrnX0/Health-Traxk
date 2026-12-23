package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt

/** How long the band reckons a race would take. How it gets there isn't known: the app only passes it on. */
public data class RacePrediction(val metres: Int, val seconds: Int) {
    public companion object {
        private val RACES = listOf(
            WorkoutField.PREDICTED_5K to 5_000,
            WorkoutField.PREDICTED_10K to 10_000,
            WorkoutField.PREDICTED_HALF to 21_097,
            WorkoutField.PREDICTED_MARATHON to 42_195,
        )

        /** Seconds per kilometre: from faster than any record to a slow walk. */
        private val PACES = 150.0..900.0

        /** The forecasts among a summary's [fields], shortest race first. When one can't be a time in seconds, none is given. */
        public fun of(fields: Map<WorkoutField, Double>): List<RacePrediction> {
            val sent = RACES.mapNotNull { (field, metres) -> fields[field]?.takeIf { it > 0 }?.let { RacePrediction(metres, it.roundToInt()) } }
            val times = sent.all { it.seconds * 1_000.0 / it.metres in PACES } && sent.zipWithNext().all { (short, long) -> short.seconds < long.seconds }
            return if (times) sent else emptyList()
        }
    }
}
