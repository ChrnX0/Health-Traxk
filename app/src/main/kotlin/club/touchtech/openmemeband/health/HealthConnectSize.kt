package club.touchtech.openmemeband.health

import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import kotlin.reflect.KClass

/**
 * How much goes to Health Connect at once, and how much comes back. Android takes no record of over 1 MB and no call of over 5 MB, and says so with
 * the same failure as when it is busy: sent anyway, a workout too long would stop everything after it, in every export to come. What it hands over
 * has no such limit but the app's memory.
 */
internal object HealthConnectSize {
    /** Each place takes 48 bytes there. These are the seconds of five hours, in 864 KB. */
    const val PLACES = 18_000

    private const val CALL_RECORDS = 1_000
    private const val CALL_BYTES = 4_000_000

    /** The places of a route that go: all of them, or [PLACES] spread evenly from the first to the last. */
    fun <T> places(route: List<T>): List<T> =
        if (route.size <= PLACES) route else List(PLACES) { route[(it.toLong() * route.lastIndex / (PLACES - 1)).toInt()] }

    /** [records], in their order, divided into the calls they go in. */
    fun calls(records: List<Record>): List<List<Record>> {
        val calls = ArrayList<ArrayList<Record>>()
        var room = 0
        records.forEach { record ->
            val bytes = bytes(record)
            if (bytes > room || calls.last().size == CALL_RECORDS) {
                calls += ArrayList<Record>()
                room = CALL_BYTES
            }
            calls.last() += record
            room -= bytes
        }
        return calls
    }

    /**
     * How many records of [type] to ask for at once. This app's own workouts come back too, each with every place of its route: in one answer, those
     * of a year of daily walks take more memory than an app may have.
     */
    fun page(type: KClass<out Record>): Int = when (type) {
        ExerciseSessionRecord::class -> 10
        // A value every second, in some apps, for as long as the workout lasts.
        SpeedRecord::class, StepsCadenceRecord::class, CyclingPedalingCadenceRecord::class, PowerRecord::class -> 100
        else -> 1_000
    }

    /** No less than what [record] takes there. What it says of itself is short, and only its lists grow. */
    fun bytes(record: Record): Int = 400 + when (record) {
        is ExerciseSessionRecord ->
            48 * ((record.exerciseRouteResult as? ExerciseRouteResult.Data)?.exerciseRoute?.route?.size ?: 0) + 32 * (record.segments.size + record.laps.size)
        is HeartRateRecord -> 16 * record.samples.size
        is SpeedRecord -> 16 * record.samples.size
        is StepsCadenceRecord -> 16 * record.samples.size
        is CyclingPedalingCadenceRecord -> 16 * record.samples.size
        is SleepSessionRecord -> 24 * record.stages.size
        else -> 0
    }
}
