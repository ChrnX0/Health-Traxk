package club.touchtech.openmemeband.ui.components

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.DayKind

/** What is usual, and on which days: "6h 40m a 7h 20m em dias de trabalho". What comes from every day stays as it is. */
@Composable
internal fun onDays(usual: String, of: DayKind?): String = of?.let { stringResource(it.words, usual) } ?: usual

internal fun Resources.onDays(usual: String, of: DayKind?): String = of?.let { getString(it.words, usual) } ?: usual

/** The same of a time to go to bed, which is of the night before: "23:00 antes de dias de trabalho". */
@Composable
internal fun beforeDays(time: String, of: DayKind?): String = when (of) {
    null -> time
    DayKind.WORK -> stringResource(R.string.day_before_work, time)
    DayKind.OFF -> stringResource(R.string.day_before_off, time)
}

@get:StringRes
private val DayKind.words: Int
    get() = when (this) {
        DayKind.WORK -> R.string.day_usual_work
        DayKind.OFF -> R.string.day_usual_off
    }
