package club.touchtech.openmemeband.ui.hometest

import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.protocol.hometest.StandTest
import club.touchtech.openmemeband.protocol.hometest.StandTest.Pressure
import club.touchtech.openmemeband.protocol.hometest.StandTry
import java.time.ZoneId
import kotlin.math.roundToInt

/** Everything that the page of lying and standing is told by. [tries] has the newest first, and [cuff] what the monitor measured around them. */
internal data class StandPage(val tries: List<StandTry>, val cuff: List<Cuff>, val zone: ZoneId) {
    data class Cuff(val at: Long, val systolic: Int, val diastolic: Int)

    /** The three pressures of a test, as typed or else as the cuff sent them. */
    data class Pressures(val lying: Pressure?, val one: Pressure?, val three: Pressure?) {
        /** Null unless lying and one of the two standing are there. */
        val dropped: Boolean? get() {
            val from = lying ?: return null
            val standing = listOfNotNull(one, three)
            return if (standing.isEmpty()) null else standing.any { StandTest.dropped(from, it) }
        }
    }

    fun pressures(tried: StandTry): Pressures {
        // The last of a stretch: a second measure is taken where the first one failed.
        fun sent(from: Long, to: Long) = cuff.filter { it.at >= tried.at + from && it.at < tried.at + to }.maxByOrNull { it.at }
            ?.let { Pressure(it.systolic, it.diastolic) }
        return Pressures(tried.lying ?: sent(-BEFORE_S, 0), tried.one ?: sent(30, 150), tried.three ?: sent(150, AFTER_S))
    }

    companion object {
        /** A measure lying is taken at most so long before one gets up, and the last one standing by so long after: a measure taken later is one sitting again. In seconds. */
        const val BEFORE_S = 3 * 60L
        const val AFTER_S = 4 * 60L + 30

        /** The measures that may tell of a fall: one that the monitor says was badly taken may be off by more than the fall itself. */
        fun cuffs(rows: List<ExternalRow>): List<Cuff> =
            rows.filterNot { it.badlyTaken }.map { Cuff(it.start, it.value.roundToInt(), it.value2?.roundToInt() ?: 0) }
    }
}
