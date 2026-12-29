package club.touchtech.openmemeband.service

import android.app.Application
import android.app.Notification
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import club.touchtech.openmemeband.ui.cutTexts
import club.touchtech.openmemeband.ui.shown
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/** One notification of the app in each of its states, laid out by the Android of the test. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class NoticeInEveryState {
    protected val context: Application get() = RuntimeEnvironment.getApplication()
    private val usual = TimeZone.getDefault()

    /** Eleven in the morning, wherever and whenever the tests run: no time of day is wider than one with two digits and AM. */
    @Before
    fun lateInTheMorning() {
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofHours(11 - Instant.now().atOffset(ZoneOffset.UTC).hour)))
        // The phone has been on for long enough for anything to have begun.
        ShadowSystemClock.advanceBy(Duration.ofHours(2))
    }

    @After
    fun home() = TimeZone.setDefault(usual)

    /** Each state by its name. They are made anew every time, for what is said depends on the language and on the room that there is. */
    protected abstract fun everyState(): Map<String, Notification>

    /** With any size of letters, in both languages. Closed, the title is what has to be whole. */
    @Test
    fun `nothing that it says ends in dots`() {
        val cut = listOf("pt-rBR", "en-rUS").flatMap { language ->
            RuntimeEnvironment.setQualifiers("+$language")
            cutTexts(context) { everyState() }.map { "$language, $it" }
        }
        assertEquals("", cut.joinToString("\n"))
    }

    /** With the screen's zoom the same phone has a window of 360 dp, and at most of 320. */
    @Test
    fun `nothing ends in dots with the zoom of the screen`() {
        val cut = listOf(360, 320).flatMap { width ->
            RuntimeEnvironment.setQualifiers("+sw${width}dp-w${width}dp")
            cutTexts(context, listOf(1f, 1.3f, 2f)) { everyState() }.map { "$width dp, $it" }
        }
        assertEquals("", cut.joinToString("\n"))
    }

    /**
     * Closed, it has one line under the title, and a number that ends in "…" would be read as another one.
     * Where the numbers are side by side Android writes that line by itself.
     */
    @Test
    fun `closed, its line is whole`() {
        val cut = listOf("pt-rBR", "en-rUS").flatMap { language ->
            listOf(384, 360, 320).flatMap { width ->
                RuntimeEnvironment.setQualifiers("+$language-sw${width}dp-w${width}dp")
                listOf(1f, 1.15f, 1.3f, 1.5f, 2f).flatMap { letters ->
                    RuntimeEnvironment.setFontScale(letters)
                    everyState().filterValues { !it.sideBySide && it.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) }.flatMap { (name, notification) ->
                        val line = notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
                        val twice = listOf("\"$line\" is the title again").filter { line == notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString() }
                        (twice + notification.cutTexts(context, opened = false).filter { it.startsWith("\"$line\"") }).map { "$language, $width dp, $name, letters ${letters}x: $it" }
                    }
                }
            }
        }
        assertEquals("", cut.joinToString("\n"))
    }

    protected val Notification.sideBySide: Boolean get() = extras.getString(Notification.EXTRA_TEMPLATE).orEmpty().endsWith("MetricStyle")

    /** With NOTIFICATION_PHOTOS set to a folder it leaves pictures there, drawn by Android's own layouts (not One UI's). */
    protected fun photograph() {
        val out = File(System.getenv("NOTIFICATION_PHOTOS") ?: return).apply { mkdirs() }
        for ((look, night, scale) in listOf(Triple("claro", false, 1f), Triple("escuro", true, 1f), Triple("letra-grande", false, 1.5f))) {
            RuntimeEnvironment.setQualifiers(if (night) "+night" else "+notnight")
            RuntimeEnvironment.setFontScale(scale)
            for ((name, notification) in everyState()) {
                draw(notification.shown(context, opened = true), night, File(out, "$name-$look-aberta.png"))
                draw(notification.shown(context, opened = false), night, File(out, "$name-$look-fechada.png"))
            }
        }
    }

    private fun draw(shown: View, night: Boolean, to: File) {
        shown.setBackgroundColor(if (night) Color.rgb(32, 33, 36) else Color.WHITE)
        val picture = Bitmap.createBitmap(shown.width, shown.height, Bitmap.Config.ARGB_8888)
        shown.draw(Canvas(picture))
        to.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
