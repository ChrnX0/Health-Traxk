package club.touchtech.openmemeband.features

import android.annotation.SuppressLint
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList

/** Why Android keeps from the app what a notification says. [names] are those of what it writes in the place of the text, among its own texts. */
internal enum class Hidden(vararg val names: String) {
    /** Since Android 15: it has a verification code. An app with a band registered gets it whole, see [BandNotificationListener.bindAgain]. */
    CODE("redacted_notification_message"),

    /** Since Android 17: it is of an app that the user locked. No other app gets it, with a band registered or not. */
    LOCKED("app_locked_notification_message", "app_locked_new_notification"),

    /** It looks like one of these, but what is written there isn't any of Android's texts: a maker may have another. */
    UNTOLD,
}

/**
 * Knows what Android writes in the place of a text that it hides. Nothing else tells such a notification from any other: it comes
 * with the same key and the same time, and all of them say the same.
 */
internal class HiddenTexts(private val context: Context) {
    private var languages: LocaleList? = null
    private var known = emptyMap<String, Hidden>()

    /** Whether this Android hides texts at all. */
    val any: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

    /** Why a notification says only [text], or null if that is what the app wrote. */
    fun why(text: String): Hidden? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return null
        // Android writes in the language of the phone, and the user may have chosen another one for this app.
        val now = context.getSystemService(LocaleManager::class.java)?.systemLocales
        if (now != null && now != languages) {
            known = read(now)
            languages = now
        }
        return known[text]
    }

    @SuppressLint("DiscouragedApi") // Android gives no other way to them
    private fun read(languages: LocaleList): Map<String, Hidden> = buildMap {
        for (i in 0 until languages.size()) {
            val texts = context.createConfigurationContext(Configuration().apply { setLocale(languages[i]) }).resources
            for (why in Hidden.entries) for (name in why.names) {
                val id = texts.getIdentifier(name, "string", "android")
                if (id != 0) put(texts.getString(id), why)
            }
        }
    }
}
