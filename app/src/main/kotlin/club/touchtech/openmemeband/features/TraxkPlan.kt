package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.StrengthPlan
import org.json.JSONArray
import org.json.JSONObject

/**
 * A strength plan as the Traxk band app gets it. The band keeps it and asks for it again only when its [version] is another. A long message may never get
 * there, so it goes in [size] pieces, each of whole items: first the sessions in their turn, and then the exercises. bandapp/README.md tells the fields.
 */
internal class TraxkPlan private constructor(private val pieces: List<JSONObject>) {
    val version: String = pieces.joinToString("").hashCode().toString(36)
    val size: Int get() = pieces.size

    /** The message with one [piece], the first being 0. Null when there is no such one. */
    fun message(piece: Int): JSONObject? =
        pieces.getOrNull(piece)?.let { JSONObject(it.toString()).put("t", "iron").put("v", version).put("k", piece) }

    companion object {
        /** Bytes of the items of a message. With what else it tells, it stays within the 600 that were seen to arrive on a Band 10. */
        private const val ROOM = 520

        fun of(plan: StrengthPlan.Plan): TraxkPlan {
            val items = plan.routines.map { "q" to runs(it) } + plan.exercises.map { "x" to exercise(it, plan) }
            val pieces = mutableListOf(mutableListOf<Pair<String, Any>>())
            var room = ROOM
            for (item in items) {
                val size = item.second.toString().toByteArray().size + 1
                if (size > room && pieces.last().isNotEmpty()) {
                    pieces += mutableListOf<Pair<String, Any>>()
                    room = ROOM
                }
                pieces.last() += item
                room -= size
            }
            val messages = pieces.map { piece ->
                piece.groupBy({ it.first }, { it.second }).entries.fold(JSONObject()) { message, (list, some) -> message.put(list, JSONArray(some)) }
            }
            messages.first().put("p", plan.rest).putOpt("pu", plan.warmRest.takeIf { it != plan.rest })
            return TraxkPlan(messages)
        }

        private fun runs(routine: List<StrengthPlan.Run>) = JSONArray(routine.map { JSONArray(listOf(it.exercise, it.sets)) })

        /** The rests are told only when they aren't those of the plan. */
        private fun exercise(e: StrengthPlan.Exercise, plan: StrengthPlan.Plan) = JSONObject().put("n", e.name)
            .putOpt("s", sets(e.sets)).putOpt("u", sets(e.warmUps))
            .putOpt("p", e.rest.takeIf { it != plan.rest }).putOpt("pu", e.warmRest.takeIf { it != plan.warmRest })

        private fun sets(sets: List<StrengthLog.Entry>): JSONArray? =
            sets.ifEmpty { null }?.let { all -> JSONArray(all.map { JSONArray(listOfNotNull(it.reps, it.kg)) }) }
    }
}
