package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.ReadinessFeedback
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * How the recovery score matched what the user felt, and the weights they agreed to (`files/readiness_feedback.json`, in backups).
 * Every answer is kept: it is something the user said. Which of them tell of today's weights is [Read.answers].
 */
internal object ReadinessFeedbackStore {
    private val file = JsonFile("readiness_feedback.json")
    val changes: StateFlow<Long> = file.changes

    private class Read(root: JSONObject) {
        val weights = weightsOf(root.optJSONObject("weights")) ?: Readiness.DEFAULT_WEIGHTS
        val felt = root.objects("answers") { it.getLong("day") to feltOf(it) }.toMap()

        /** Those about a score worked out as it is now, given since the weights last changed or an offer was turned down. */
        val answers = (root.longOrNull("since") ?: Long.MIN_VALUE).let { since ->
            root.objects("answers") { o -> if (o.getLong("day") > since && o.getInt("account") == Readiness.ACCOUNT) answerOf(o) else null }
        }
    }

    private val read = file.kept(::Read)

    fun weights(context: Context): Map<Readiness.Factor, Int> = read(context).weights

    fun answer(context: Context, day: Long): ReadinessFeedback.Felt? = read(context).felt[day]

    /** What the answers bring so far, with the inputs that count today. It takes a thousand draws: call off the main thread. */
    fun outcome(context: Context): ReadinessFeedback.Outcome {
        val leftOut = GuidancePrefs.leftOut(context)
        return read(context).let { said -> ReadinessFeedback.look(said.answers.map { it.copy(parts = it.parts - leftOut) }, said.weights) }
    }

    /** Saves how [day] felt; null takes the answer back. */
    fun setAnswer(context: Context, day: Long, score: Readiness.Score, felt: ReadinessFeedback.Felt?) = file.edit(context) { root ->
        val others = root.objects("answers") { it }.filter { it.optLong("day") != day }
        val added = felt?.let {
            JSONObject().put("day", day).put("felt", it.name).put("account", Readiness.ACCOUNT)
                .put("parts", JSONObject().apply { score.parts.forEach { p -> put(p.factor.name, p.score) } })
        }
        root.put("answers", JSONArray(others + listOfNotNull(added)))
    }

    /** Sets the weights, or goes back to the standard ones with null. The answers so far were about the old ones. */
    fun setWeights(context: Context, weights: Map<Readiness.Factor, Int>?, today: Long) = file.edit(context) { root ->
        if (weights == null) root.remove("weights") else root.put("weights", JSONObject().apply { weights.forEach { (f, w) -> put(f.name, w) } })
        root.put("since", today)
    }

    /** "Not now": the same mornings aren't brought up again. */
    fun turnDown(context: Context, today: Long) = file.edit(context) { it.put("since", today) }

    private fun feltOf(o: JSONObject) = ReadinessFeedback.Felt.valueOf(o.getString("felt"))

    private fun answerOf(o: JSONObject): ReadinessFeedback.Answer {
        val parts = o.getJSONObject("parts")
        return ReadinessFeedback.Answer(o.getLong("day"), Readiness.Factor.entries.mapNotNull { f -> parts.intOrNull(f.name)?.let { f to it } }.toMap(), feltOf(o))
    }

    /** Null unless every input has a sensible weight: a half-read file must not bend the score. */
    private fun weightsOf(o: JSONObject?): Map<Readiness.Factor, Int>? {
        o ?: return null
        val weights = Readiness.Factor.entries.associateWith { o.intOrNull(it.name) ?: return null }
        return weights.takeIf { w -> w.values.all { it in 1..100 } }
    }
}
