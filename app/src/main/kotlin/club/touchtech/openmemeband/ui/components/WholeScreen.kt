package club.touchtech.openmemeband.ui.components

import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * All of the screen for one thing, which [stays on][staysOn] meanwhile: without the bars of Android, and as bright as [brightness] says where it says anything.
 * Back goes to [onBack]. What stands in it keeps clear of the camera by `safeDrawingPadding()`.
 */
@Composable
internal fun WholeScreen(onBack: () -> Unit, brightness: Float? = null, staysOn: Boolean = true, content: @Composable () -> Unit) = OwnWindow(onBack) {
    Dialog(onBack, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.let { w ->
                if (brightness != null) w.attributes = w.attributes.apply { screenBrightness = brightness }
                if (staysOn) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.getInsetsController(w, w.decorView).run {
                    // By default an old Android would take the first touch for itself, to bring its bars back.
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
        content()
    }
}

/** A dark screen would end what the person does beside the phone. */
@Composable
internal fun ScreenStaysOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}
