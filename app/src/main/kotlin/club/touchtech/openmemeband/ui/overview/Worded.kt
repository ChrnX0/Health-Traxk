package club.touchtech.openmemeband.ui.overview

import android.content.Context
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import kotlin.coroutines.coroutineContext

/** Holds nothing: what is composed here only writes words. */
private object NoScreen : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) {}
    override fun insertBottomUp(index: Int, instance: Unit) {}
    override fun remove(index: Int, count: Int) {}
    override fun move(from: Int, to: Int, count: Int) {}
    override fun onClear() {}
}

/**
 * What [words] would write on a page, without a page: a job in the background says the same words that the user is shown, by the same
 * functions, rather than a second version of them that could come to say something else.
 */
internal suspend fun <T> worded(context: Context, words: @Composable () -> T): T {
    val recomposer = Recomposer(coroutineContext)
    val composition = Composition(NoScreen, recomposer)
    var said: Result<T>? = null
    try {
        composition.setContent {
            CompositionLocalProvider(
                LocalContext provides context,
                LocalResources provides context.resources,
                LocalConfiguration provides context.resources.configuration,
            ) { said = Result.success(words()) }
        }
    } finally {
        composition.dispose()
        recomposer.cancel()
    }
    return requireNotNull(said).getOrThrow()
}
