package club.touchtech.openmemeband.airsense

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.data.KeyVault
import club.touchtech.openmemeband.protocol.airsense.AirSenseKey
import org.json.JSONObject

/**
 * What opens the person's AirSense 11 to this phone, sealed whole by [KeyVault] (Android Keystore), and which machine it is. Deliberately excluded
 * from `AppBackup.PATHS`: another phone has to pair with it by itself.
 */
internal object AirSenseVault {
    private const val PREFS = "airsense_vault"
    private const val MACHINE = "machine"

    /**
     * [name] is what the machine calls itself to whoever is near, and [serial] the number written under it, which only comes once it is open. Not
     * a data class: nothing may print it.
     */
    class Paired(val address: String, val name: String?, val serial: String?, val key: AirSenseKey)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Null when there is none, and when the phone lost the key it was sealed with. */
    fun open(context: Context): Paired? = prefs(context).getString(MACHINE, null)?.let(KeyVault::open)?.let { text ->
        runCatching {
            JSONObject(text).run {
                Paired(getString("address"), optString("name").ifEmpty { null }, optString("serial").ifEmpty { null }, AirSenseKey(getString("client"), getString("key").hexToByteArray()))
            }
        }.getOrNull()
    }

    /** Throws when the phone can't seal, to know that before the machine gives its place to a phone that couldn't keep the key. */
    fun check() {
        KeyVault.seal("")
    }

    /** In place of the one that was there. Throws when the phone can't seal it: then the one that was there stays. */
    fun keep(context: Context, paired: Paired) {
        val text = JSONObject().put("address", paired.address).put("name", paired.name).put("serial", paired.serial).put("client", paired.key.client).put("key", paired.key.key.toHexString())
        val sealed = KeyVault.seal(text.toString())
        prefs(context).edit { putString(MACHINE, sealed) }
    }

    fun clear(context: Context) = prefs(context).edit { clear() }
}
