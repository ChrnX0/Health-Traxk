package club.touchtech.openmemeband.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * The colours of one subject of the Health tab. Everything is a pastel of one hue and only [strong] is a full colour: it says "look here", on the number that
 * the page is about, on the day being read and on what was outside the usual. The ground goes from [ground] to [foot], and nothing else has a gradient.
 */
@Immutable
data class SubjectLook(
    val ground: Color,
    /** A day like the others. */
    val piece: Color,
    /** What is usual, behind the days. */
    val band: Color,
    val ink: Color,
    val strong: Color,
    val foot: Color,
)

/** The look between two subjects, while a finger goes from one to the other. */
fun lerp(from: SubjectLook, to: SubjectLook, part: Float) = SubjectLook(
    lerp(from.ground, to.ground, part), lerp(from.piece, to.piece, part), lerp(from.band, to.band, part),
    lerp(from.ink, to.ink, part), lerp(from.strong, to.strong, part), lerp(from.foot, to.foot, part),
)

/** A subject in the light and in the dark, and the [hue] that stands for it where the phone asks for high contrast. */
enum class SubjectPalette(private val light: SubjectLook, private val dark: SubjectLook, private val hue: (OmbColors) -> Color) {
    MONTH(look(0xE9F7EA, 0x8FCFA4, 0xD3EFD9, 0x12392A, 0x0A7F49, 0xCDEEE6), look(0x13231B, 0x3F6B54, 0x1C3326, 0xE3F5EA, 0x5FE0A0, 0x0F2A2B), OmbColors::move),
    SLEEP(look(0xEAF0FF, 0x96B2F8, 0xD6E1FF, 0x14235C, 0x2B50E8, 0xD0E6FB), look(0x141B33, 0x43568F, 0x1F2947, 0xE6ECFF, 0x8FB0FF, 0x10263A), OmbColors::sleep),
    HEART(look(0xFFF1EA, 0xF59D85, 0xFFDCCF, 0x4D1A10, 0xD63412, 0xFFD8D3), look(0x2A1815, 0x864C40, 0x3D231E, 0xFFE9E3, 0xFF8A6B, 0x301522), OmbColors::heart),
    MOVEMENT(look(0xFFF8E0, 0xE9B84C, 0xFDEAB4, 0x43290A, 0xAD5800, 0xFFE2C4), look(0x261D10, 0x7D6230, 0x392C17, 0xFDF1DA, 0xFFC14D, 0x2F1A10), OmbColors::energy),
    PRESSURE(look(0xFDEFF4, 0xE797B5, 0xF9D8E3, 0x4B1029, 0xC2185B, 0xFCDCD6), look(0x2A151F, 0x85465F, 0x3C1E2C, 0xFFE6EE, 0xFF86B1, 0x2E1716), OmbColors::heart),
    WEIGHT(look(0xE7F7F6, 0x7FC3CC, 0xCDEBEE, 0x0B363D, 0x067282, 0xD0E5F7), look(0x11232A, 0x3A6A74, 0x1A343C, 0xE0F6F9, 0x58D3E2, 0x12203A), OmbColors::water);

    fun look(of: OmbColors): SubjectLook = when {
        // Who asks for high contrast has black on white, without a veil of colour between.
        of == LightContrastColors || of == DarkContrastColors ->
            SubjectLook(of.surface, lerp(of.surface, of.text, 0.45f), of.surfaceContainer, of.text, hue(of), of.surface)
        of.isDark -> dark
        else -> light
    }
}

private fun look(ground: Int, piece: Int, band: Int, ink: Int, strong: Int, foot: Int): SubjectLook {
    fun of(rgb: Int) = Color(0xFF000000L or rgb.toLong())
    return SubjectLook(of(ground), of(piece), of(band), of(ink), of(strong), of(foot))
}

/** The app's colours with those of a subject in their place, for the cards, rows and buttons that stand on its page. What warns keeps its own. */
fun OmbColors.on(look: SubjectLook): OmbColors {
    if (this == LightContrastColors || this == DarkContrastColors) return this
    // As a small text the full colour would be too light on its own pastel.
    val word = lerp(look.strong, look.ink, if (isDark) 0.15f else 0.45f)
    return copy(
        surface = look.ground,
        surfaceContainer = if (isDark) lerp(look.ground, look.band, 0.7f) else lerp(look.ground, Color.White, 0.62f),
        primary = word,
        onPrimary = look.ground,
        primaryContainer = look.band,
        onPrimaryContainer = look.ink,
        text = look.ink,
        textSecondary = lerp(look.ink, look.ground, 0.22f),
    )
}

/** What the page in sight asks of the bar under it, so that the ground of a subject goes on to the edge of the screen. */
@Stable
class BarLook {
    var colors by mutableStateOf<OmbColors?>(null)

    /** Read as it is drawn: it follows the finger. */
    var ground by mutableStateOf<(() -> Color)?>(null)
}

val LocalBarLook = staticCompositionLocalOf { BarLook() }
