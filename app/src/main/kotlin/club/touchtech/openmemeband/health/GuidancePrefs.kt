package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.Guidance
import club.touchtech.openmemeband.protocol.activity.Readiness
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * How the user wants to be guided (043) and which AI provider each task uses (047), in
 * `files/guidance.json` (in backups). API keys are never here; they stay in [AssistantVault].
 */
internal object GuidancePrefs {
    /** What an AI provider is asked for. [SECOND_OPINION] is the other side of a comparison. */
    enum class Task { SLEEP, SECOND_OPINION }

    data class Choice(val provider: SleepAssistantProvider, val model: String)

    private val file = JsonFile("guidance.json")
    val changes: StateFlow<Long> = file.changes

    fun morning(context: Context): Guidance.Morning {
        val o = file.read(context).optJSONObject("morning") ?: return Guidance.Morning()
        val default = Guidance.Morning()
        val topics = o.optJSONArray("topics")?.let { a ->
            (0 until a.length()).mapNotNull { i -> named<Guidance.Topic>(a.optString(i)) }.toSet()
        }
        return Guidance.Morning(
            topics = topics?.ifEmpty { null } ?: default.topics,
            frequency = named<Guidance.Frequency>(o.optString("frequency")) ?: default.frequency,
            short = o.optBoolean("short", false),
        )
    }

    fun setMorning(context: Context, value: Guidance.Morning) = file.edit(context) { root ->
        root.put(
            "morning",
            JSONObject()
                .put("topics", JSONArray(value.topics.map { it.name }))
                .put("frequency", value.frequency.name)
                .put("short", value.short),
        )
    }

    fun tone(context: Context): Guidance.Tone =
        named<Guidance.Tone>(file.read(context).optString("assistantTone")) ?: Guidance.Tone.NEUTRAL

    fun setTone(context: Context, tone: Guidance.Tone) = file.edit(context) { it.put("assistantTone", tone.name) }

    fun choice(context: Context, task: Task): Choice? {
        val o = file.read(context).optJSONObject("providers")?.optJSONObject(task.name) ?: return null
        val provider = named<SleepAssistantProvider>(o.optString("provider")) ?: return null
        return Choice(provider, o.optString("model").ifBlank { provider.defaultModel })
    }

    fun setChoice(context: Context, task: Task, choice: Choice) {
        if (choice(context, task) == choice) return
        file.edit(context) { root ->
            val providers = root.optJSONObject("providers") ?: JSONObject().also { root.put("providers", it) }
            providers.put(task.name, JSONObject().put("provider", choice.provider.name).put("model", choice.model))
        }
    }

    /** The readiness inputs the user left out (035). HRV can't be: without it there is no score. */
    fun leftOut(context: Context): Set<Readiness.Factor> {
        val names = file.read(context).optJSONArray("readinessWithout") ?: return emptySet()
        return (0 until names.length()).mapNotNull { named<Readiness.Factor>(names.optString(it)) }.toSet() - Readiness.Factor.HRV
    }

    fun setLeftOut(context: Context, factors: Set<Readiness.Factor>) = file.edit(context) {
        it.put("readinessWithout", JSONArray((factors - Readiness.Factor.HRV).map(Readiness.Factor::name)))
    }

    fun forgetChoices(context: Context) = file.edit(context) { it.remove("providers") }

    /** Back to the defaults for the guidance itself; the providers stay. */
    fun resetGuidance(context: Context) = file.edit(context) {
        it.remove("morning")
        it.remove("assistantTone")
    }

    private inline fun <reified T : Enum<T>> named(name: String): T? = enumValues<T>().firstOrNull { it.name == name }
}
