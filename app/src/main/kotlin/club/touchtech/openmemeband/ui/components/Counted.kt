package club.touchtech.openmemeband.ui.components

import android.content.Context
import android.content.res.Resources
import android.icu.text.PluralRules
import android.text.format.Formatter
import androidx.annotation.PluralsRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.text.NumberFormat
import kotlin.math.roundToInt

/** "1 night" or "5 nights": the piece a sentence with more than one count puts in its place. [more] fills what comes after the count. */
@Composable
internal fun counted(@PluralsRes noun: Int, n: Int, vararg more: Any): String = pluralStringResource(noun, countForm(n), n, *more).holding(n)

/** With the number [n] on the line of the word it counts, wherever it stands: "Mais 3 treinos". */
internal fun String.holding(n: Int): String = replaceFirst("$n ", "$n\u00A0")

/** "1,5 dia" and "1.5 days": a count to the tenth. Whether one and a half is singular is up to the language, and Android's own plurals only take whole numbers. */
@Composable
internal fun countedInTenths(@PluralsRes noun: Int, n: Double): String {
    val locale = uiLocale()
    val tenths = (n * 10).roundToInt() / 10.0
    val one = tenths != 0.0 && PluralRules.forLocale(locale).select(tenths) == PluralRules.KEYWORD_ONE
    return pluralStringResource(noun, if (one) 1 else 2, NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }.format(tenths))
}

internal fun Resources.counted(@PluralsRes noun: Int, n: Int, vararg more: Any): String = getQuantityString(noun, countForm(n), n, *more)

internal fun Context.counted(@PluralsRes noun: Int, n: Int): String = resources.counted(noun, n)

/** "43 MB", with the number on the line of its unit. */
internal fun Context.fileSize(bytes: Long): String = Formatter.formatShortFileSize(this, bytes).replace(' ', '\u00A0')

/** Android's Portuguese puts zero in the singular ("0 noite"); people say "0 noites". */
internal fun countForm(n: Int): Int = if (n == 0) 2 else n
