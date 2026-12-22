package club.touchtech.openmemeband.health

import android.content.Context
import android.net.Uri
import club.touchtech.openmemeband.data.SharedAccess
import club.touchtech.openmemeband.data.SharedDataProvider
import club.touchtech.openmemeband.protocol.data.AccessGrant
import club.touchtech.openmemeband.protocol.data.AccessGrants.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Nothing is readable without a good key, and every try is noted. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SharedAccessTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `a key opens only what it names, until it is taken back`() {
        val provider = Robolectric.setupContentProvider(SharedDataProvider::class.java, SharedAccess.authority(context))
        fun read(path: String, key: String?) =
            provider.query(Uri.parse("content://${SharedAccess.authority(context)}/$path"), null, null, key?.let { arrayOf(it) }, null).use { it.count }

        assertThrows(SecurityException::class.java) { read("steps", null) }
        val key = SharedAccess.create(context, "Tasker", setOf(AccessGrant.Scope.STEPS), validDays = 1, pastDays = 7)
        assertEquals(0, read("steps", key))
        assertThrows(SecurityException::class.java) { read("sleep", key) }
        assertThrows(SecurityException::class.java) { read("cycle", key) }

        assertFalse("the key itself is never stored", File(context.filesDir, "shared_access.json").readText().contains(key))
        SharedAccess.revoke(context, SharedAccess.grants(context).single().id)
        assertThrows(SecurityException::class.java) { read("steps", key) }

        val outcomes = SharedAccess.reads(context).map { it.outcome }
        assertEquals(listOf(Outcome.ALLOWED, Outcome.OUT_OF_SCOPE, Outcome.REVOKED, Outcome.UNKNOWN_KEY), outcomes.sortedBy { it.name })
        SharedAccess.forget(context, SharedAccess.grants(context).single().id)
        assertEquals(listOf(Outcome.UNKNOWN_KEY), SharedAccess.reads(context).map { it.outcome })
    }
}
