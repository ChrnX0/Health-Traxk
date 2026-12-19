package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.KeyVault

/**
 * Optional on-device vault for AI assistant API keys, sealed by [KeyVault] (Android Keystore).
 * Deliberately excluded from `AppBackup.PATHS` so API keys never leave this device.
 */
internal object AssistantVault {
    private const val PREFS = "assistant_vault"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun hasKey(context: Context, provider: SleepAssistantProvider): Boolean =
        prefs(context).contains(keyName(provider))

    fun load(context: Context, provider: SleepAssistantProvider): String? =
        prefs(context).getString(keyName(provider), null)?.let(KeyVault::open)

    fun save(context: Context, provider: SleepAssistantProvider, apiKey: String) {
        val sealed = KeyVault.seal(apiKey.trim())
        prefs(context).edit().putString(keyName(provider), sealed).apply()
    }

    fun remove(context: Context, provider: SleepAssistantProvider) {
        prefs(context).edit().remove(keyName(provider)).apply()
    }

    private fun keyName(provider: SleepAssistantProvider) = "key_${provider.name.lowercase()}"
}
