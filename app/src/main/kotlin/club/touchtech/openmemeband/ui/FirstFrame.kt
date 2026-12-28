package club.touchtech.openmemeband.ui

import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The first frame of the window, which a page may put off for a moment while it reads what it opens with. Android goes on showing its own
 * picture of an app that opens. Without this Today opened with "Reading your day…" and moved everything as the day came in.
 */
internal class FirstFrame {
    private var waits = false

    /** Holds the drawing of [window] back while a page [Awaits] something, but never for longer than [LONGEST_MS]. */
    fun hold(window: View) {
        var end = 0L
        window.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val now = SystemClock.uptimeMillis()
                if (end == 0L) end = now + LONGEST_MS
                if (waits && now < end) return false
                window.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    companion object {
        /** A reading that takes longer than this is one to be told of. */
        const val LONGEST_MS = 300L

        /** The frame waits as long as the page that says this is there and isn't [ready]. A page that says nothing is drawn at once. */
        @Composable
        fun Awaits(ready: Boolean) {
            val frame = LocalFirstFrame.current ?: return
            DisposableEffect(frame, ready) {
                frame.waits = !ready
                onDispose { frame.waits = false }
            }
        }
    }
}

/** Null where a page is drawn outside the app's own window. */
internal val LocalFirstFrame = staticCompositionLocalOf<FirstFrame?> { null }
