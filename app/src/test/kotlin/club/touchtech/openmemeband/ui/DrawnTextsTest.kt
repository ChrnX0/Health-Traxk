package club.touchtech.openmemeband.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The measure of [DrawnTexts] itself: it sees every kind of text there is on a page, and tells what hides one from what doesn't. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "pt-rBR-w384dp-h800dp-xhdpi")
class DrawnTextsTest {
    private fun unread(content: @Composable BoxScope.() -> Unit): List<String> {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().setContent {
            OpenMemeBandTheme(reduceMotion = true) { Box(Modifier.fillMaxSize().background(Omb.colors.surface).padding(16.dp), content = content) }
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        return DrawnTexts.unread(controller.get().window.decorView).also { controller.pause().stop().destroy() }
    }

    /** Android draws each of these in its own way. */
    private val kinds = mapOf<String, @Composable () -> Unit>(
        "one line" to { Text("Uma linha só") },
        "one line of a chart" to { Text("06:16", style = Omb.text.meta, maxLines = 1, softWrap = false) },
        "one line with no style" to { BasicText("Uma linha simples") },
        "more lines" to { Text("Um texto que não cabe em uma linha", Modifier.width(140.dp)) },
        "two styles" to { Text(buildAnnotatedString { append("Dormiu "); withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("7h 20m") } }) },
        "spaced letters" to { Text("Letras afastadas", letterSpacing = 2.sp) },
        "dimmed" to { Text("Uma linha apagada", Modifier.alpha(0.4f)) },
        "see-through letters that touch" to { Text("Letras juntas", color = Omb.colors.text.copy(alpha = 0.5f), letterSpacing = (-2).sp, fontWeight = FontWeight.Black) },
    )

    @Test
    fun `a text with nothing over it is whole`() = kinds.forEach { (kind, text) -> assertEquals(kind, emptyList<String>(), unread { text() }) }

    /** The "o" of the first word is halfway between two points of the page. Far down a long one it took the other point than in its copy. */
    @Test
    @Config(qualifiers = "+h7000dp")
    fun `a letter halfway between two points is whole`() =
        assertEquals(emptyList<String>(), unread { Text("Diário matinal", Modifier.offset(8.dp, 6200.dp), style = Omb.text.sheetTitle) })

    @Test
    fun `a text with something over its last letters is found`() = kinds.forEach { (kind, text) ->
        val found = unread {
            text()
            Box(Modifier.matchParentSize().padding(start = 20.dp).background(Omb.colors.primary))
        }
        assertTrue("$kind: $found", found.any { it.startsWith("hides part of") })
    }

    @Test
    fun `a round corner is found only where it cuts a letter`() {
        fun label(shape: RoundedCornerShape) = unread {
            Text("Definido em outro app", Modifier.clip(shape).background(Omb.colors.primaryContainer).padding(horizontal = 8.dp).width(150.dp), fontSize = 24.sp, lineHeight = 32.sp)
        }
        assertTrue("a circle's", label(CircleShape).any { it.startsWith("hides part of 'Definido") })
        assertEquals("a label's", emptyList<String>(), label(RoundedCornerShape(16.dp)))
    }

    @Test
    fun `two texts are found only where they lie in one place`() {
        fun hours(apart: Int) = unread {
            Text("23:28")
            Text("06:16", Modifier.offset(x = apart.dp))
        }
        assertEquals(listOf("draws '23:28' and '06:16' in one place"), hours(20).filter { "in one place" in it })
        assertEquals(emptyList<String>(), hours(60))
    }
}
