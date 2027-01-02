package club.touchtech.openmemeband.ui.theme

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.pager.PagerState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.FiniteAnimationSpec
import android.os.Build
import android.app.UiModeManager
import androidx.annotation.FontRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.ThemeMode

/**
 * The app's colours. Cards ([surfaceContainer]) stand out from the page ([surface]). Besides the usual roles there are
 * accent containers that the health tiles and quick actions use, each with its "on" colour. Sun is also "take care"
 * and rose "something is wrong", so neither goes behind good or neutral news.
 */
@Immutable
data class OmbColors(
    val surface: Color,
    val surfaceContainer: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val text: Color,
    val textSecondary: Color,
    val inverseSurface: Color,
    val inverseOnSurface: Color,
    /** The action colour on an inverse surface (snackbar actions). */
    val inversePrimary: Color,
    val sunContainer: Color,
    val onSunContainer: Color,
    val mintContainer: Color,
    val onMintContainer: Color,
    val roseContainer: Color,
    val onRoseContainer: Color,
    val error: Color,
    val isDark: Boolean,
    val sleepContainer: Color,
    val onSleepContainer: Color,
    val waterContainer: Color,
    val onWaterContainer: Color,
    /** One hue per subject, for its icon, ring and chart everywhere: a colour says what is being read, not how good it is. */
    val sleep: Color,
    val heart: Color,
    val move: Color,
    val energy: Color,
    val water: Color,
) {
    /** The ground of a button that isn't the main one: a veil of the accent, which shows on whatever it lies. Either of the two surfaces is lost on itself. */
    val tonal: Color get() = primary.copy(alpha = 0.1f)
}

val LightOmbColors = OmbColors(
    surface = Color(0xFFF4F6F9),
    surfaceContainer = Color(0xFFFFFFFF),
    primary = Color(0xFF1A49C4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE0E9FD),
    onPrimaryContainer = Color(0xFF0E2A78),
    text = Color(0xFF10151F),
    textSecondary = Color(0xFF4A5363),
    inverseSurface = Color(0xFF2E3036),
    inverseOnSurface = Color(0xFFEFF0F7),
    inversePrimary = Color(0xFFA9C3FF),
    sunContainer = Color(0xFFF4E7CF),
    onSunContainer = Color(0xFF231B00),
    mintContainer = Color(0xFFDCEBE4),
    onMintContainer = Color(0xFF002117),
    roseContainer = Color(0xFFF1E1E3),
    onRoseContainer = Color(0xFF3E0019),
    error = Color(0xFFBA1A1A),
    isDark = false,
    sleepContainer = Color(0xFFE2EAFE),
    onSleepContainer = Color(0xFF0E2A78),
    waterContainer = Color(0xFFD8EFF2),
    onWaterContainer = Color(0xFF05292F),
    sleep = Color(0xFF1F55E0),
    heart = Color(0xFFC0324E),
    move = Color(0xFF1F7A5C),
    energy = Color(0xFFB06A00),
    water = Color(0xFF0F7C8F),
)

val DarkOmbColors = OmbColors(
    surface = Color(0xFF0C0F15),
    surfaceContainer = Color(0xFF181D27),
    primary = Color(0xFFA8C4FF),
    onPrimary = Color(0xFF0A1B45),
    primaryContainer = Color(0xFF1E3263),
    onPrimaryContainer = Color(0xFFDCE6FF),
    text = Color(0xFFF1F4F9),
    textSecondary = Color(0xFFB9C1CE),
    inverseSurface = Color(0xFFE2E2E9),
    inverseOnSurface = Color(0xFF2E3036),
    inversePrimary = Color(0xFF1F55E0),
    sunContainer = Color(0xFF493D28),
    onSunContainer = Color(0xFFF1DBB0),
    mintContainer = Color(0xFF263D33),
    onMintContainer = Color(0xFFD3EBDE),
    roseContainer = Color(0xFF463236),
    onRoseContainer = Color(0xFFFFD9E2),
    error = Color(0xFFFFB4AB),
    isDark = true,
    sleepContainer = Color(0xFF1E3263),
    onSleepContainer = Color(0xFFDCE6FF),
    waterContainer = Color(0xFF163A42),
    onWaterContainer = Color(0xFFCDEFF5),
    sleep = Color(0xFF7FA8FF),
    heart = Color(0xFFFF8FA2),
    move = Color(0xFF7FD6AE),
    energy = Color(0xFFF0B65C),
    water = Color(0xFF6FCBDA),
)

/** High contrast (idea 078): every text pair at 7:1 or more, black or white behind it, nothing in mid-grey. */
val LightContrastColors = LightOmbColors.copy(
    surface = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFECEFF4),
    primary = Color(0xFF0B2F8A),
    onPrimaryContainer = Color(0xFF071E5C),
    text = Color(0xFF000000),
    textSecondary = Color(0xFF262E3D),
    inverseSurface = Color(0xFF000000),
    inverseOnSurface = Color(0xFFFFFFFF),
    inversePrimary = Color(0xFFC3D4FF),
    onSunContainer = Color(0xFF1A1400),
    onMintContainer = Color(0xFF001A12),
    onRoseContainer = Color(0xFF2E0012),
    onSleepContainer = Color(0xFF071E5C),
    error = Color(0xFF8C0009),
    sleep = Color(0xFF0B2F8A),
    heart = Color(0xFF8F1530),
    move = Color(0xFF0B4A38),
    energy = Color(0xFF6B3F00),
    water = Color(0xFF064B57),
)

val DarkContrastColors = DarkOmbColors.copy(
    surface = Color(0xFF000000),
    surfaceContainer = Color(0xFF161B25),
    primary = Color(0xFFD6E3FF),
    onPrimary = Color(0xFF05102E),
    primaryContainer = Color(0xFF1B2F66),
    onPrimaryContainer = Color(0xFFEEF3FF),
    text = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFDDE3EE),
    inverseSurface = Color(0xFFFFFFFF),
    inverseOnSurface = Color(0xFF000000),
    inversePrimary = Color(0xFF0B2F8A),
    sunContainer = Color(0xFF3A3020),
    onSunContainer = Color(0xFFFFEFCF),
    mintContainer = Color(0xFF1C3028),
    onMintContainer = Color(0xFFE6FFF3),
    roseContainer = Color(0xFF3A272B),
    onRoseContainer = Color(0xFFFFECF0),
    error = Color(0xFFFFC9C3),
)

val LocalOmbColors = staticCompositionLocalOf { LightOmbColors }

/** The app's own "less motion" choice, apart from the phone's animation setting (which always counts). */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** To [page], sliding there unless motion is reduced ([still]). */
suspend fun PagerState.goTo(page: Int, still: Boolean) = if (still) scrollToPage(page) else animateScrollToPage(page)

/** Material's components jump to their end state. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private object StillMotion : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = snap()
}

/** The phone's own contrast setting (Android 14+) at medium or more also asks for high contrast. */
@Composable
private fun phoneWantsContrast(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
    val manager = LocalContext.current.getSystemService(UiModeManager::class.java) ?: return false
    return manager.contrast >= 0.5f
}

/** Shorthand: `Omb.colors.primary`, `Omb.text.title`. */
object Omb {
    val colors: OmbColors
        @Composable @ReadOnlyComposable
        get() = LocalOmbColors.current
    val text: OmbType get() = OmbType
}

private fun family(@FontRes file: Int, vararg weights: Int) = FontFamily(weights.map { OneWeight(file, FontWeight(it)) })

/** The letters of the whole app, those of the day's line. With Android's bold text each style asks for a weight 300 heavier. */
val Letters = family(R.font.instrument_sans, 400, 500, 600, 700, 800, 900, 1000)

/**
 * [tracking] is in sp at the normal font size, kept as a share of the text size: Android enlarges small sp values more
 * than big ones, so a tracking in sp glued the digits of the big figures together with enlarged text.
 */
private fun style(size: Int, weight: Int, lineHeight: TextUnit = TextUnit.Unspecified, tracking: Float = 0f, family: FontFamily = Letters) =
    TextStyle(
        fontFamily = family,
        fontSize = size.sp,
        fontWeight = FontWeight(weight),
        lineHeight = lineHeight,
        letterSpacing = if (tracking == 0f) TextUnit.Unspecified else (tracking / size).em,
        // Only for a word wider than its whole line, which else goes on in the next one as if it were two.
        hyphens = Hyphens.Auto,
    )

/** This style for a key, a code or an address: a hyphen of ours at the end of a line would be read as part of it. */
fun TextStyle.code(): TextStyle = copy(fontFamily = FontFamily.Monospace, hyphens = Hyphens.None)

/** This style on a line no taller than its letters, for digits in a mark or beside a chart. */
fun TextStyle.tight(): TextStyle = copy(lineHeight = 1.em, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))

/** This style in letters of [size] at any text size of the phone, for what stands in a mark that keeps its own. */
@Composable
fun TextStyle.ofSize(size: Dp): TextStyle = copy(fontSize = with(LocalDensity.current) { size.toSp() })

/**
 * The text styles the designs use, by role. Sizes and weights come from the design file
 * (Instrument Sans for words and figures). Three steps only: 700 for titles and figures, 600 for small
 * labels, 500 for reading. With everything bold nothing leads. A text takes one of them as it is, and only its colour is
 * given besides: a size of its own made two texts of one role look unlike.
 */
object OmbType {
    /** Screen titles on tab roots ("Thursday", "Band"): 28 / 700. */
    val screenTitle = style(28, 700, 1.2.em, -0.5f)

    /** Titles in a top app bar with a back arrow ("Sleep", "Alerts & calls"): 22 / 700. */
    val barTitle = style(22, 700, 1.2.em, -0.3f)

    /** Hero sentences on primary cards: 21 / 700. */
    val hero = style(21, 700, 1.25.em, -0.25f)

    /** Sheet and permission titles: 24 / 700. */
    val sheetTitle = style(24, 700, 1.19.em, -0.65f)

    /** Card titles: 16 / 700. */
    val cardTitle = style(16, 700)

    /** Tile labels ("Steps", "Heart"): 15 / 700. */
    val tileLabel = style(15, 700)

    /** List row titles: 15 / 700. */
    val rowTitle = style(15, 700)

    /** List row subtitles: 13 / 500. */
    val rowSub = style(13, 500)

    /** What is said of a figure, under it or at the end of its title: 13 / 700. */
    val note = style(13, 700)

    /** The sentence under the number of a subject of the Health tab: 17 / 500. */
    val lead = style(17, 500, 1.38.em)

    /** Body copy: 15 / 500. */
    val body = style(15, 500, 1.47.em)

    /** Small meta lines under figures: 12 / 600. */
    val meta = style(12, 600)

    /** The days and hours under a chart and the numbers beside it: 12 / 600, on a line a third taller than its letters. */
    val axis = style(12, 600, (4 / 3f).em)

    /** The words of a small label, the name of a field, what a figure is counted in: 12 / 700. */
    val tag = style(12, 700)

    /** What a page says under its cards: 12 / 500. */
    val footnote = style(12, 500)

    /** Section eyebrows ("WHEN TO BUZZ"): 13 / 700, tracked, upper-case at the call site. */
    val eyebrow = style(13, 700, tracking = 1.2f)

    /** Button labels: 15 / 700. */
    val button = style(15, 700)

    /** Small button / chip labels: 14 / 700. */
    val chip = style(14, 700)

    /** Navigation bar labels: 12 / 600 (700 when selected). */
    val navLabel = style(12, 600)

    /** The one number that a page is about: 56 / 700. */
    val figureXXL = style(56, 700, 1.05.em, -2f)

    /** The number of a subject of the Health tab, which is read from across the room: 72 / 700. */
    val figurePage = style(72, 700, 1.0.em, -2.8f)

    /** Hero figure (steps on Today): 40 / 700. */
    val figureXL = style(40, 700, 1.05.em, -1f)

    /** Large figure (sleep duration hero): 48 / 700. */
    val figureHero = style(48, 700, 1.0.em, -1.4f)

    /** Tile figure ("72", "97%"): 30 / 700. */
    val figureL = style(30, 700, 1.07.em, -0.75f)

    /** Row figure ("6h 43m"): 20 / 700. */
    val figureM = style(20, 700, 1.1.em, -0.4f)

    /** Small figures in stat grids: 17 / 700. */
    val figureS = style(17, 700, 1.15.em, -0.2f)
}

/**
 * Material's sizes in the app's letters, for its own parts: fields, clocks, calendars, buttons. A text that names no style is written in
 * [Typography.bodyLarge], so that one is the app's body.
 */
private val AppTypography = Typography().let { t ->
    // Material puts up to half a point between the letters. A line is as high as a share of them, as in the app's styles: the label of a field goes from bodyLarge
    // to bodySmall, and Compose can't go from a share to a size.
    fun TextStyle.ours(weight: Int = 700, family: FontFamily = Letters) =
        copy(fontFamily = family, fontWeight = FontWeight(weight), letterSpacing = TextUnit.Unspecified, lineHeight = (lineHeight.value / fontSize.value).em)
    Typography(
        displayLarge = t.displayLarge.ours(family = Letters), displayMedium = t.displayMedium.ours(family = Letters), displaySmall = t.displaySmall.ours(family = Letters),
        headlineLarge = t.headlineLarge.ours(), headlineMedium = t.headlineMedium.ours(), headlineSmall = t.headlineSmall.ours(),
        titleLarge = t.titleLarge.ours(), titleMedium = t.titleMedium.ours(), titleSmall = t.titleSmall.ours(),
        bodyLarge = OmbType.body, bodyMedium = t.bodyMedium.ours(500), bodySmall = t.bodySmall.ours(600),
        labelLarge = t.labelLarge.ours(), labelMedium = t.labelMedium.ours(), labelSmall = t.labelSmall.ours(),
    ).run {
        // The chosen hour of a wheel is written in one of these. Without them it has the letters of the phone.
        copy(
            displayLargeEmphasized = displayLarge, displayMediumEmphasized = displayMedium, displaySmallEmphasized = displaySmall,
            headlineLargeEmphasized = headlineLarge, headlineMediumEmphasized = headlineMedium, headlineSmallEmphasized = headlineSmall,
            titleLargeEmphasized = titleLarge, titleMediumEmphasized = titleMedium, titleSmallEmphasized = titleSmall,
            bodyLargeEmphasized = bodyLarge, bodyMediumEmphasized = bodyMedium, bodySmallEmphasized = bodySmall,
            labelLargeEmphasized = labelLarge, labelMediumEmphasized = labelMedium, labelSmallEmphasized = labelSmall,
        )
    }
}

private fun OmbColors.toMaterial() = if (isDark) {
    darkColorScheme(
        primary = primary, onPrimary = onPrimary, primaryContainer = primaryContainer, onPrimaryContainer = onPrimaryContainer,
        secondary = primary, onSecondary = onPrimary, secondaryContainer = primaryContainer, onSecondaryContainer = onPrimaryContainer,
        tertiary = onSunContainer, tertiaryContainer = sunContainer, onTertiaryContainer = onSunContainer,
        background = surface, onBackground = text, surface = surface, onSurface = text,
        surfaceVariant = surfaceContainer, onSurfaceVariant = textSecondary,
        surfaceContainerLowest = surface, surfaceContainerLow = surfaceContainer, surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainer, surfaceContainerHighest = surfaceContainer,
        inverseSurface = inverseSurface, inverseOnSurface = inverseOnSurface, inversePrimary = inversePrimary,
        outline = textSecondary, outlineVariant = textSecondary.copy(alpha = 0.3f), error = error,
    )
} else {
    lightColorScheme(
        primary = primary, onPrimary = onPrimary, primaryContainer = primaryContainer, onPrimaryContainer = onPrimaryContainer,
        secondary = primary, onSecondary = onPrimary, secondaryContainer = primaryContainer, onSecondaryContainer = onPrimaryContainer,
        tertiary = onSunContainer, tertiaryContainer = sunContainer, onTertiaryContainer = onSunContainer,
        background = surface, onBackground = text, surface = surface, onSurface = text,
        surfaceVariant = surfaceContainer, onSurfaceVariant = textSecondary,
        surfaceContainerLowest = surface, surfaceContainerLow = surfaceContainer, surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainer, surfaceContainerHighest = surfaceContainer,
        inverseSurface = inverseSurface, inverseOnSurface = inverseOnSurface, inversePrimary = inversePrimary,
        outline = textSecondary, outlineVariant = textSecondary.copy(alpha = 0.3f), error = error,
    )
}

@Composable
fun isAppDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/** The OpenMemeBand look from the design file: fixed blue "story" palette, Instrument Sans. */
@Composable
fun OpenMemeBandTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    highContrast: Boolean = false,
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val strong = highContrast || phoneWantsContrast()
    val colors = when {
        strong -> if (darkTheme) DarkContrastColors else LightContrastColors
        darkTheme -> DarkOmbColors
        else -> LightOmbColors
    }
    CompositionLocalProvider(LocalOmbColors provides colors, LocalReduceMotion provides reduceMotion, LocalContentColor provides colors.text) {
        MaterialExpressiveTheme(
            colorScheme = colors.toMaterial(),
            typography = AppTypography,
            motionScheme = if (reduceMotion) StillMotion else MotionScheme.expressive(),
            content = content,
        )
    }
}
