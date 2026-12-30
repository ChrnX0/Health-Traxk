package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.WristQuestions
import club.touchtech.openmemeband.protocol.intake.Intake
import club.touchtech.openmemeband.protocol.intake.IntakeKind
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** The user's daily yes-or-no questions and what was answered (`files/wrist_questions.json`, in backups). */
internal object WristQuestionStore {
    private const val QUESTIONS = "questions"
    private const val ANSWERS = "answers"
    private const val ASKED = "asked"
    private const val KEEP_DAYS = 400
    private val file = JsonFile("wrist_questions.json")
    val changes: StateFlow<Long> = file.changes

    fun questions(context: Context): List<WristQuestions.Question> = file.read(context).objects(QUESTIONS) { o ->
        WristQuestions.Question(o.getString("id"), o.getString("text"), o.getInt("minute").coerceIn(0, 1439), o.optBoolean("on", true), o.optString("medicine"))
    }

    fun answers(context: Context): List<WristQuestions.Answer> = file.read(context).objects(ANSWERS) { o ->
        WristQuestions.Answer(o.getString("question"), o.getLong("day"), o.getBoolean("yes"), o.getLong("at"))
    }

    fun asked(context: Context): Map<String, Long> {
        val o = file.read(context).optJSONObject(ASKED) ?: return emptyMap()
        return o.keys().asSequence().associateWith { o.optLong(it) }
    }

    /** A question made, moved or turned on after its hour waits for the next day, also when the app starts again in between. */
    fun save(context: Context, q: WristQuestions.Question, now: ZonedDateTime = ZonedDateTime.now()) = file.edit(context) { root ->
        WristQuestions.due(listOf(q), emptyMap(), now).singleOrNull()?.let { late ->
            val asked = root.optJSONObject(ASKED) ?: JSONObject().also { root.put(ASKED, it) }
            asked.put(q.id, maxOf(late.day, asked.optLong(q.id, Long.MIN_VALUE)))
        }
        val entry = JSONObject().put("id", q.id).put("text", q.text).put("minute", q.minute).put("on", q.on).put("medicine", q.medicine)
        val all = root.objects(QUESTIONS) { it }
        val at = all.indexOfFirst { it.optString("id") == q.id }
        root.put(QUESTIONS, JSONArray(if (at < 0) all + entry else all.toMutableList().apply { set(at, entry) }))
    }

    /** The question goes with everything that was answered to it. */
    fun delete(context: Context, id: String) = file.edit(context) { root ->
        root.put(QUESTIONS, JSONArray(root.objects(QUESTIONS) { it }.filter { it.optString("id") != id }))
        root.put(ANSWERS, JSONArray(root.objects(ANSWERS) { it }.filter { it.optString("question") != id }))
        root.optJSONObject(ASKED)?.remove(id)
    }

    fun setAsked(context: Context, id: String, day: Long) = file.edit(context) { root ->
        (root.optJSONObject(ASKED) ?: JSONObject().also { root.put(ASKED, it) }).put(id, day)
    }

    /** One answer a day: a later one replaces it, null takes it back. */
    fun answer(context: Context, id: String, day: Long, yes: Boolean?) = file.edit(context) { root ->
        val question = root.objects(QUESTIONS) { it }.firstOrNull { it.optString("id") == id } ?: return@edit
        noteMedicine(context, question.optString("medicine"), "medicine $id $day".hashCode().toLong(), yes)
        val others = root.objects(ANSWERS) { it }.filter { it.optLong("day") > day - KEEP_DAYS && !(it.optString("question") == id && it.optLong("day") == day) }
        val entry = yes?.let { JSONObject().put("question", id).put("day", day).put("yes", it).put("at", System.currentTimeMillis() / 1000) }
        root.put(ANSWERS, JSONArray(others + listOfNotNull(entry)))
    }

    /** "I took it" is also a note of the medicine; anything else takes that note back. The same answer twice keeps the first time. */
    private fun noteMedicine(context: Context, name: String, note: Long, yes: Boolean?) {
        if (name.isEmpty()) return
        if (yes != true) {
            IntakeStore.remove(context, setOf(note))
        } else if (IntakeStore.all(context).none { it.id == note }) {
            IntakeStore.put(context, Intake(note, IntakeKind.MEDICINE, System.currentTimeMillis() / 1000, name = name))
        }
    }
}
