package club.touchtech.openmemeband.ui.components

import android.content.Context
import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource

/** "1 night" or "5 nights": the piece a sentence with more than one count puts in its place. The number stays on its noun's line. */
@Composable
internal fun counted(@PluralsRes noun: Int, n: Int): String = pluralStringResource(noun, n, n).replaceFirst(' ', '\u00A0')

internal fun Resources.counted(@PluralsRes noun: Int, n: Int): String = getQuantityString(noun, n, n)

internal fun Context.counted(@PluralsRes noun: Int, n: Int): String = resources.counted(noun, n)
