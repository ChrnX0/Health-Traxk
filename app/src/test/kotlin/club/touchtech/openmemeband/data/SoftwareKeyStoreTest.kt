package club.touchtech.openmemeband.data

import java.security.Provider
import java.security.ProviderException
import java.security.Security
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The key store that the other tests seal with. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SoftwareKeyStoreTest {
    @After
    fun mend() {
        SoftwareKeyStore.broken = false
    }

    /** The tests of two Androids can run in one process, each with its own copy of every class of the app, and the providers are the process's. */
    @Test
    fun `it takes the place of the one that the tests of another Android left`() {
        Security.removeProvider("AndroidKeyStore")
        Security.addProvider(object : Provider("AndroidKeyStore", 1.0, "the one of another Android") {})
        SoftwareKeyStore.install()
        assertEquals("secret", KeyVault.open(KeyVault.seal("secret")))
        SoftwareKeyStore.broken = true
        assertThrows(ProviderException::class.java) { KeyVault.seal("secret") }
    }
}
