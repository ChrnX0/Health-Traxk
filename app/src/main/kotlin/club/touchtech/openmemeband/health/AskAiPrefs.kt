package club.touchtech.openmemeband.health

import android.content.Context

/** Whether an AI may explain what "Perguntar" answered, and which model. Off until turned on. Kept out of backups, as the key is. */
internal object AskAiPrefs {
    private fun prefs(context: Context) = context.getSharedPreferences("ask_ai", Context.MODE_PRIVATE)

    fun on(context: Context): Boolean = prefs(context).getBoolean("on", false)

    fun setOn(context: Context, on: Boolean) = prefs(context).edit().putBoolean("on", on).apply()

    val MODELS = listOf("claude-sonnet-5-6" to "Sonnet 5.6", "claude-opus-5-6" to "Opus 5.6")

    fun model(context: Context): String = prefs(context).getString("model", null)?.takeIf { kept -> MODELS.any { it.first == kept } } ?: MODELS.first().first

    fun setModel(context: Context, model: String) = prefs(context).edit().putString("model", model).apply()
}
