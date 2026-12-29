package club.touchtech.openmemeband.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageInstaller.SessionParams
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.updater
import java.io.File

/** What Android's installer says of one [session]. [question] is a window of its own to be opened: what it asks, or why it refuses. */
internal data class InstallerWord(val session: Int, val status: Int, val question: Intent? = null, val unverified: Int? = null)

/** Android's installer, for a new version of this very app. */
internal class Installer(private val context: Context) {
    private val sessions get() = context.packageManager.packageInstaller

    /** Hands [file] over to a session, which then waits for [commit]. Throws an [java.io.IOException] when there is no room for it. */
    fun write(file: File): Int {
        // What a try cut in the middle left there. Android keeps each of them for days, with the whole file in it.
        sessions.mySessions.forEach { sessions.abandonSession(it.sessionId) }
        val params = SessionParams(SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            // The tap on "Update" is the yes. Android asks once more where that isn't enough for it, as it may at any time.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = sessions.createSession(params)
        sessions.openSession(id).use { session ->
            session.openWrite("base.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
        }
        return id
    }

    /** From here on Android may close the app at any moment. What it has to say before that comes to [InstallerReceiver]. */
    fun commit(session: Int) {
        // Android writes its answer into the intent, so it has to be one that can be changed. It names its receiver: nobody else gets it.
        val changed = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val answer = PendingIntent.getBroadcast(context, session, Intent(context, InstallerReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or changed)
        sessions.openSession(session).use { it.commit(answer.intentSender) }
    }
}

class InstallerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val word = InstallerWord(
            session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1),
            status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE),
            question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java),
            unverified = intent.getIntExtra(PackageInstaller.EXTRA_DEVELOPER_VERIFICATION_FAILURE_REASON, -1).takeIf { it >= 0 },
        )
        LogBook.i("Installer: session ${word.session}, status ${word.status}, verification ${word.unverified}, ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        context.updater.onInstallerSays(word)
    }
}
