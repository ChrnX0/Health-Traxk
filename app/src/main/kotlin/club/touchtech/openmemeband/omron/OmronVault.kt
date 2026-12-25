package club.touchtech.openmemeband.omron

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.data.KeyVault
import club.touchtech.openmemeband.protocol.omron.OmronModel
import org.json.JSONObject

/**
 * What opens the person's scale and blood pressure monitor to this phone, sealed whole by [KeyVault] (Android Keystore). Deliberately excluded
 * from `AppBackup.PATHS`: another phone has to pair with them by itself.
 */
internal object OmronVault {
    private const val PREFS = "omron_vault"

    /** Not a data class: nothing may print it. */
    class Paired(val address: String, val key: ByteArray)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Null when there is none, and when the phone lost the key it was sealed with. */
    fun open(context: Context, model: OmronModel): Paired? = sealed(context, model)?.let(KeyVault::open)?.let { text ->
        runCatching { JSONObject(text).let { Paired(it.getString("address"), it.getString("key").hexToByteArray()) } }.getOrNull()
    }

    /** Throws when the phone can't seal it. Apart from [keep], to know that before a device is given a key that nobody could keep. */
    fun seal(paired: Paired): String = KeyVault.seal(JSONObject().put("address", paired.address).put("key", paired.key.toHexString()).toString())

    /** What [seal] made of it, as it was kept. */
    fun sealed(context: Context, model: OmronModel): String? = prefs(context).getString(model.name, null)

    /** In place of the one that was there. Null takes it out. */
    fun keep(context: Context, model: OmronModel, sealed: String?) = prefs(context).edit { putString(model.name, sealed) }
}
