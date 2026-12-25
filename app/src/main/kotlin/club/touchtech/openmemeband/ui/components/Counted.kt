package club.touchtech.openmemeband.ui.components

import android.content.Context
import android.content.res.Resources
import android.text.format.Formatter
import androidx.annotation.PluralsRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource

/** "1 night" or "5 nights": the piece a sentence with more than one count puts in its place. [more] fills what comes after the count. */
@Composable
internal fun counted(@PluralsRes noun: Int, n: Int, vararg more: Any): String = pluralStringResource(noun, countForm(n), n, *more).holding(n)

/** With the number [n] on the line of the word it counts, wherever it stands: "Mais 3 treinos". */
internal fun String.holding(n: Int): String = replaceFirst("$n ", "$n\u00A0")

internal fun Resources.counted(@PluralsRes noun: Int, n: Int, vararg more: Any): String = getQuantityString(noun, countForm(n), n, *more)

internal fun Context.counted(@PluralsRes noun: Int, n: Int): String = resources.counted(noun, n)

/** "43 MB", with the number on the line of its unit. */
internal fun Context.fileSize(bytes: Long): String = Formatter.formatShortFileSize(this, bytes).replace(' ', '\u00A0')

/** Android's Portuguese puts zero in the singular ("0 noite"); people say "0 noites". */
internal fun countForm(n: Int): Int = if (n == 0) 2 else n
