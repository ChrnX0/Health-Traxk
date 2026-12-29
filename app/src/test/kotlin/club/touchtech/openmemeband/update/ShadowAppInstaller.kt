package club.touchtech.openmemeband.update

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.content.pm.PackageInstaller.SessionParams
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentSkipListMap
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowPackageInstaller

/** Android's installer in a test: it keeps what it is handed, and answers only when the test does. Robolectric's own says at once that all went well. */
@Implements(PackageInstaller::class)
class ShadowAppInstaller : ShadowPackageInstaller() {
    /** One session: what was asked for in it, the file as it came, and whom Android is to answer once it is committed. */
    class Handed(val asked: SessionParams) {
        @Volatile var file: ByteArray? = null
        @Volatile var answer: IntentSender? = null
    }

    /** Those that weren't given up, by their number. */
    val handed = ConcurrentSkipListMap<Int, Handed>()

    /** The phone has no room for another app. */
    @Volatile var full = false

    @Implementation
    public override fun createSession(params: SessionParams): Int {
        if (full) throw IOException("Failed to allocate 14419304 because only 1024 allocatable")
        return super.createSession(params).also { handed[it] = Handed(params) }
    }

    @Implementation
    public override fun abandonSession(sessionId: Int) {
        super.abandonSession(sessionId)
        handed.remove(sessionId)
    }

    @Implementation
    public override fun openSession(sessionId: Int): PackageInstaller.Session =
        super.openSession(sessionId).also { Shadow.extract<ShadowInstallSession>(it).handed = handed.getValue(sessionId) }

    /** What Android has to say of the last one that was committed. */
    fun says(status: Int, question: Intent? = null, unverified: Int? = null) {
        val (session, it) = handed.entries.last { it.value.answer != null }
        val said = Intent().putExtra(PackageInstaller.EXTRA_SESSION_ID, session).putExtra(PackageInstaller.EXTRA_STATUS, status)
        question?.let { said.putExtra(Intent.EXTRA_INTENT, it) }
        unverified?.let { said.putExtra(PackageInstaller.EXTRA_DEVELOPER_VERIFICATION_FAILURE_REASON, it) }
        it.answer!!.sendIntent(RuntimeEnvironment.getApplication(), 0, said, null, null)
    }

    companion object {
        fun of(context: Context): ShadowAppInstaller = Shadow.extract(context.packageManager.packageInstaller)

        /** How often the app handed a file over in this test, and went on to wait for what Android says of it. */
        val waits get() = ShadowLog.getLogs().count { it.msg.startsWith("Update: Android has it") }
    }
}

@Implements(PackageInstaller.Session::class)
class ShadowInstallSession : ShadowPackageInstaller.ShadowSession() {
    lateinit var handed: ShadowAppInstaller.Handed

    @Implementation
    public override fun openWrite(name: String, offsetBytes: Long, lengthBytes: Long): OutputStream = object : ByteArrayOutputStream() {
        override fun close() {
            handed.file = toByteArray()
        }
    }

    @Implementation
    public override fun commit(statusReceiver: IntentSender) {
        checkNotNull(handed.file) { "nothing was written, or not to its end" }
        handed.answer = statusReceiver
        // Android may answer before this is over. What counts on it being over fails each time, and not once in a hundred: see [ShadowAppInstaller.waits].
        Thread.sleep(OVER_AFTER_MS)
    }

    private companion object {
        const val OVER_AFTER_MS = 200L
    }
}
