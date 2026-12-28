package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.protocol.omron.BodyReading
import java.time.ZoneId

/** The real app with weighings of made-up days: on the own scale, and on the one of a gym, which another app writes down. */
abstract class RealWeight : RealMeasures() {
    protected val gym = "com.gym"
    private var weighings = 0

    internal fun weighed(back: Long, kg: Double, fat: Double? = null, time: String = "07:10") =
        BodyReading(moment(back, time), kg, fat, muscle = null, visceral = null, bmr = null, bmi = null, number = ++weighings)

    /** One on each of these days, counted back from today, a hundred grams less from a day to the next until it is 80 kg: 80,9 kg by the trend, which was 83,5 kg 29 days ago. */
    internal fun losing(days: LongRange, fat: (Long) -> Double? = { null }) = days.map { weighed(it, 80 + it / 10.0, fat(it)) }

    /** The weights that the app of the gym wrote, each with its fat if it has one. */
    protected fun theirs(vararg weights: Triple<Long, Double, Double?>) = store.putExternal(
        weights.flatMap { (back, kg, fat) ->
            val second = moment(back, "06:20").atZone(ZoneId.systemDefault()).toEpochSecond()
            listOfNotNull("weight" to kg, fat?.let { "body_fat" to it }).map { (kind, value) -> ExternalRow("$kind$second", kind, second, second, null, value, app = gym) }
        },
        1,
    )
}
