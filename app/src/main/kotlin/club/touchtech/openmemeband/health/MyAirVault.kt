package club.touchtech.openmemeband.health

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.data.KeyVault
import org.json.JSONObject

/**
 * The person's myAir account on this phone, sealed whole by [KeyVault] (Android Keystore): myAir has no lasting key to give in place of the
 * password. Deliberately excluded from `AppBackup.PATHS`, so that it never leaves the device.
 */
internal object MyAirVault {
    private const val PREFS = "myair_vault"
    private const val ACCOUNT = "account"

    /** [device] is myAir's mark for this phone, which spares the person a code at each sign-in. Not a data class: nothing may print it. */
    class Account(val email: String, val password: String, val device: String?)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun holds(context: Context): Boolean = prefs(context).contains(ACCOUNT)

    /** Null when there is none, and when the phone lost the key it was sealed with. */
    fun open(context: Context): Account? = prefs(context).getString(ACCOUNT, null)?.let(KeyVault::open)?.let { text ->
        runCatching { JSONObject(text) }.getOrNull()?.let { Account(it.getString("email"), it.getString("password"), it.optString("device").ifEmpty { null }) }
    }

    /** Throws when the phone can't seal it: then nothing of it is kept. */
    fun keep(context: Context, account: Account) {
        val sealed = KeyVault.seal(JSONObject().put("email", account.email).put("password", account.password).put("device", account.device).toString())
        prefs(context).edit { putString(ACCOUNT, sealed) }
    }

    fun clear(context: Context) = prefs(context).edit { clear() }
}
