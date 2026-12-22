package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Duration

/**
 * Draws [content] to `build/renders/<name>.png`, with made-up data, so a screen can be looked at without a
 * phone. The continuous build keeps the pictures.
 */
internal fun render(name: String, dark: Boolean = false, content: @Composable () -> Unit): Bitmap {
    val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    val activity = controller.get()
    activity.setContent {
        OpenMemeBandTheme(darkTheme = dark, reduceMotion = true) {
            Box(Modifier.background(Omb.colors.surface).padding(16.dp)) { content() }
        }
    }
    val looper = shadowOf(Looper.getMainLooper())
    repeat(5) { looper.idleFor(Duration.ofMillis(100)) }
    val view = activity.window.decorView
    val density = activity.resources.displayMetrics.density
    val width = (411 * density).toInt()
    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((2_000 * density).toInt(), View.MeasureSpec.EXACTLY))
    view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    looper.idleFor(Duration.ofMillis(100))
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    File("build/renders").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    controller.pause().stop().destroy()
    return bitmap
}

/** How many different colours a picture has: a screen that drew nothing has one or two. */
internal fun Bitmap.colours(): Int {
    val pixels = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
    return pixels.toSet().size
}
