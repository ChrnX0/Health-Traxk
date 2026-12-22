package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.ReadinessFeedback
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * How the recovery score matched what the user felt, and the weights they agreed to
 * (`files/readiness_feedback.json`, in backups).
 */
internal object ReadinessFeedbackStore {
    private val file = JsonFile("readiness_feedback.json")
    val changes: StateFlow<Long> = file.changes

    fun weights(context: Context): Map<Readiness.Factor, Int> = weightsOf(file.read(context).optJSONObject("weights")) ?: Readiness.DEFAULT_WEIGHTS

    fun answer(context: Context, day: Long): ReadinessFeedback.Felt? = answers(context).lastOrNull { it.day == day }?.felt

    /** Saves how [day] felt; null takes the answer back. */
    fun setAnswer(context: Context, day: Long, score: Readiness.Score, felt: ReadinessFeedback.Felt?) = file.edit(context) { root ->
        val kept = root.objects("answers") { it }.filter { it.optLong("day") != day }.takeLast(KEPT - 1)
        val added = felt?.let {
            JSONObject().put("day", day).put("felt", it.name).put("parts", JSONObject().apply { score.parts.forEach { p -> put(p.factor.name, p.score) } })
        }
        root.put("answers", JSONArray(kept + listOfNotNull(added)))
    }

    /** A change worth offering, from the answers given since the weights last changed or an offer was turned down. */
    fun proposal(context: Context): ReadinessFeedback.Proposal? {
        val since = file.read(context).longOrNull("since") ?: Long.MIN_VALUE
        return ReadinessFeedback.propose(answers(context).filter { it.day > since }, weights(context))
    }

    /** Sets the weights, or goes back to the standard ones with null. The answers so far were about the old ones. */
    fun setWeights(context: Context, weights: Map<Readiness.Factor, Int>?, today: Long) = file.edit(context) { root ->
        if (weights == null) root.remove("weights") else root.put("weights", JSONObject().apply { weights.forEach { (f, w) -> put(f.name, w) } })
        root.put("since", today)
    }

    /** "Not now": the same mornings aren't brought up again. */
    fun turnDown(context: Context, today: Long) = file.edit(context) { it.put("since", today) }

    private fun answers(context: Context): List<ReadinessFeedback.Answer> = file.read(context).objects("answers") { o ->
        val parts = o.getJSONObject("parts")
        ReadinessFeedback.Answer(
            o.getLong("day"),
            Readiness.Factor.entries.mapNotNull { f -> parts.intOrNull(f.name)?.let { f to it } }.toMap(),
            ReadinessFeedback.Felt.valueOf(o.getString("felt")),
        )
    }

    /** Null unless every input has a sensible weight: a half-read file must not bend the score. */
    private fun weightsOf(o: JSONObject?): Map<Readiness.Factor, Int>? {
        o ?: return null
        val weights = Readiness.Factor.entries.associateWith { o.intOrNull(it.name) ?: return null }
        return weights.takeIf { w -> w.values.all { it in 1..100 } }
    }

    private const val KEPT = 60
}
