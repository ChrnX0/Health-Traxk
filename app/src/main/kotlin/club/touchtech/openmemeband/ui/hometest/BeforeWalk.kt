package club.touchtech.openmemeband.ui.hometest

import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.hometest.SixMinuteWalk
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import kotlin.math.roundToInt

/** What is known before a walk of six minutes: the [walks] so far, oldest first, and the newest blood [pressure] measured. */
internal data class BeforeWalk(val walks: List<WalkDone>, val pressure: ExternalRow?) {
    /** The next one is measured as the last one was, or the two could not be compared. */
    val byCourse: Boolean get() = walks.lastOrNull()?.course != null

    /** Of the course that was walked last. The test is made for thirty metres. */
    val lengthM: Double get() = walks.lastOrNull { it.course != null }?.course?.lengthM ?: 30.0

    /** Whether the satellites have measured one on this phone. */
    val proven: Boolean get() = walks.any { it.course == null }

    /** The [pressure], when it speaks against a walk begun [now], in seconds since 1970: that of the last day does, until a lower one is measured. */
    fun tooHigh(now: Long): ExternalRow? = pressure?.takeIf { it.start > now - DAY_S && it.high }

    private val ExternalRow.high: Boolean
        get() {
            val diastolic = value2 ?: return false
            return SixMinuteWalk.tooHigh(value.roundToInt(), diastolic.roundToInt()) || HomePressure.alarming(value, diastolic)
        }

    private companion object {
        const val DAY_S = 86_400L
    }
}
