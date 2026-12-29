package club.touchtech.openmemeband.health

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.startOver

/**
 * Whoever reads the history as a damaged page of it turns up gets an error for an answer, and that closes the app. It is mended as soon as
 * it is opened again ([DamagedHistory]), so for who has the app in front of them it opens by itself.
 */
internal object BackAfterDamage {
    /** A second time so soon it isn't the damage that closes the app, or mending it doesn't help. */
    private const val ONCE_IN = 10 * 60_000L

    fun install(context: Context, inFront: () -> Boolean = ::isInFront, startOver: () -> Unit = context::startOver) {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Often several fall over the same damage. The next one waits: it would end the app before the first has opened it again.
            synchronized(this) {
                runCatching { if (DamagedHistory.wasJustFound() && inFront() && isFirst(context)) startOver() }
                before?.uncaughtException(thread, error)
            }
        }
    }

    private fun isInFront(): Boolean = RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance == RunningAppProcessInfo.IMPORTANCE_FOREGROUND

    private fun isFirst(context: Context): Boolean {
        val prefs = context.getSharedPreferences("damaged_history", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("started_over", 0) in 0..ONCE_IN) return false
        prefs.edit(commit = true) { putLong("started_over", now) }
        return true
    }
}
