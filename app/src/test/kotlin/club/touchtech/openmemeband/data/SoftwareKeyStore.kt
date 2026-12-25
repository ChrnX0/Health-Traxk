package club.touchtech.openmemeband.data

import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.ProviderException
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** Stands in for Android's key store, which Robolectric lacks and without which no band key can be saved. */
object SoftwareKeyStore {
    /** The one alias the app uses. */
    private const val ALIAS = "openmemeband.settings.v1"

    /** The phone's key store fails, as some do after a system update. */
    @Volatile var broken = false
    private val keys = HashMap<String, SecretKey>()

    /** In place of the one that is there, if the tests of another Android left it in this process: it would look at their [broken], not at this one. */
    fun install() {
        if (Security.getProvider("AndroidKeyStore") is Software) return
        Security.removeProvider("AndroidKeyStore")
        Security.addProvider(Software())
    }

    private class Software : Provider("AndroidKeyStore", 1.0, "keys in memory, for tests") {
        init {
            put("KeyStore.AndroidKeyStore", Store::class.java.name)
            put("KeyGenerator.AES", Generator::class.java.name)
        }
    }

    class Store : KeyStoreSpi() {
        override fun engineGetKey(alias: String?, password: CharArray?): Key? = if (broken) throw ProviderException("broken for a test") else keys[alias]
        override fun engineContainsAlias(alias: String?) = alias in keys
        override fun engineIsKeyEntry(alias: String?) = alias in keys
        override fun engineAliases() = Collections.enumeration(keys.keys)
        override fun engineSize() = keys.size
        override fun engineDeleteEntry(alias: String?) {
            keys.remove(alias)
        }

        override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String?): Certificate? = null
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineIsCertificateEntry(alias: String?) = false
        override fun engineGetCreationDate(alias: String?) = Date()
        override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
    }

    class Generator : KeyGeneratorSpi() {
        override fun engineInit(random: SecureRandom?) = Unit
        override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) = Unit
        override fun engineInit(keySize: Int, random: SecureRandom?) = Unit
        override fun engineGenerateKey(): SecretKey = SecretKeySpec(ByteArray(32).also(SecureRandom()::nextBytes), "AES").also { keys[ALIAS] = it }
    }
}
