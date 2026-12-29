package club.touchtech.openmemeband.service

import android.content.Context
import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import androidx.annotation.ChecksSdkIntAtLeast
import club.touchtech.openmemeband.says

/** How much of a text Android shows of a notification that is closed, by its own layouts. */
internal class NoticeRoom(private val context: Context) {
    /** How large the letters of Android are, 1 for the usual size. */
    val letters: Float get() = context.resources.configuration.fontScale

    /** Of the screen, in dp. */
    private val across: Int get() = context.resources.configuration.smallestScreenWidthDp

    /** Whether three numbers side by side have room for their letters. Android 17 brought them. */
    @get:ChecksSdkIntAtLeast(api = 37)
    val sideBySide: Boolean get() = Build.VERSION.SDK_INT >= 37 && letters <= LARGE && across >= 360

    /** Android writes a button in one line, and two of them have little of it with the largest letters on the largest zoom of the screen. */
    val tightButtons: Boolean get() = letters > LARGE && across < 360

    /** What shares its line with the title: in a notification with numbers side by side the name of the app does. */
    enum class Beside { NOTHING, TIME, APP_NAME }

    /** The first of [titles] that is whole, or the last one. */
    fun title(titles: List<String>, beside: Beside): String = titles.firstOrNull { fitsTitle(it, beside) } ?: titles.last()

    fun fitsTitle(title: String, beside: Beside): Boolean = width(title, LARGE) <= roomForTitle(beside)

    /** The first of [lines] that is whole under the title, or the last one. */
    fun line(lines: List<String>): String = lines.firstOrNull { width(it) <= roomForLine } ?: lines.last()

    /**
     * How wide [text] is in a notification, in dp, with letters of at most [largest] times their usual size.
     * A title is measured with those of [LARGE]: larger ones may end in "…" while it is closed, and once it is opened the title has lines of its own.
     */
    private fun width(text: String, largest: Float = Float.MAX_VALUE): Float {
        val bolder = if (Build.VERSION.SDK_INT >= 31) context.resources.configuration.fontWeightAdjustment.takeIf { it != Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED } ?: 0 else 0
        val screen = context.resources.displayMetrics
        val letter = Paint().apply {
            textSize = minOf(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, screen), 14.4f * largest * screen.density)
            typeface = Typeface.create(Typeface.DEFAULT, (500 + bolder).coerceIn(1, 1000), false)
        }
        return letter.measureText(text) / screen.density
    }

    /** What Android's own layouts leave for the line of a closed notification, in dp. Before Android 17 the button that opens it stands beside this line too. */
    private val roomForLine: Int get() = across - if (Build.VERSION.SDK_INT >= 37) 120 else 140

    /** And for its title. What is [beside] it grows with the letters. Since Android 17 it starts further in. */
    private fun roomForTitle(beside: Beside): Float {
        val larger = minOf(letters, LARGE) - 1
        val taken = when (beside) {
            Beside.NOTHING -> if (Build.VERSION.SDK_INT >= 37) 166f else 147f
            Beside.TIME -> (if (Build.VERSION.SDK_INT >= 37) 224 else 204) + 40 * larger
            Beside.APP_NAME -> 250 + 20 * larger
        }
        return across - taken
    }

    private companion object {
        /** The largest letters with which all that is on a closed notification has to be whole, as for the other ones: see [says]. */
        const val LARGE = 1.3f
    }
}
