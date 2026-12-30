package club.touchtech.openmemeband.features

import android.content.Context
import android.content.res.Resources
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.WristText
import java.util.Locale

/** Texts as the band can show them, in which the emojis it can't draw go by their names in the language of the app. */
val Context.wristText: WristText get() = EmojiNames.said(resources)

/** The app's label, or the package name if it's gone. */
fun Context.appLabel(packageName: String): String = appLabelOrNull(packageName) ?: packageName

/** Null where the phone has no such app any more, or none that anybody could open. */
fun Context.appLabelOrNull(packageName: String): String? = runCatching {
    packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
}.getOrNull()

private object EmojiNames {
    private var last: Pair<Locale, WristText>? = null

    @Synchronized
    fun said(resources: Resources): WristText {
        val language = resources.configuration.locales[0]
        last?.let { (spoken, text) -> if (spoken == language) return text }
        // Most texts need none of them.
        val names by lazy { read(resources) }
        return WristText(language) { names[it] }.also { last = language to it }
    }

    private fun read(resources: Resources): Map<String, String> = buildMap {
        resources.openRawResource(R.raw.emoji_names).bufferedReader().forEachLine { line ->
            if (line.startsWith('#')) return@forEachLine
            val (name, emojis) = line.split('\t')
            emojis.split(' ').forEach { put(it, name) }
        }
    }
}
