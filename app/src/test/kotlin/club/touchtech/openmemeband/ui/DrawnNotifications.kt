package club.touchtech.openmemeband.ui

import android.app.Application
import android.app.Notification
import android.content.Context
import android.content.res.Resources
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import org.robolectric.RuntimeEnvironment

/** How much narrower than the screen a notification is, in dp: on the S25+ it is 352 wide. */
private const val SIDES = 32

/** How tall Android's list of notifications lets an opened one be, in dp. Like the height of a closed one, it grows with the letters. */
private const val OPENED_HEIGHT = 358
private val CLOSED_HEIGHT = Resources.getSystem().getIdentifier("notification_min_height", "dimen", "android")

private val LETTERS = listOf(1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f)

/**
 * A closed notification has its title whole with letters up to this size. The layouts here are Android's own, and those of an S25+ have less
 * room: in a photo of One UI 9 the letters of a title are a quarter wider, and beside the time there is room for some 22 of them.
 */
private const val CLOSED = 1.3f

/** The name of the app, which Android writes over an opened notification by itself. */
private val APP_NAME = Resources.getSystem().getIdentifier("app_name_text", "id", "android")

/** What Android's list of notifications shows of this one, as wide and as tall as it lets it be. */
internal fun Notification.shown(context: Context, opened: Boolean): View {
    val made = Notification.Builder.recoverBuilder(context, clone())
    // The Android of a test has a time of its own, the one that a new notification gets: one that counts would count from years ago.
    if (extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)) made.setWhen(`when` - System.currentTimeMillis() + Notification().`when`)
    // One that can't be opened has only its closed form.
    val open = made.createBigContentView().takeIf { opened }
    val frame = FrameLayout(context)
    frame.addView((open ?: made.createContentView()).apply(context, frame))
    val density = context.resources.displayMetrics.density
    val tallest = (if (open != null) OPENED_HEIGHT * density else context.resources.getDimension(CLOSED_HEIGHT)) * maxOf(1f, context.resources.configuration.fontScale)
    frame.measure(
        View.MeasureSpec.makeMeasureSpec(((context.resources.configuration.screenWidthDp - SIDES) * density).toInt(), View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(tallest.toInt(), View.MeasureSpec.AT_MOST),
    )
    frame.layout(0, 0, frame.measuredWidth, frame.measuredHeight)
    return frame
}

/** The texts of a notification that end in "…", or go on where there is no more room, and the title and the text that an opened one doesn't show at all. */
internal fun Notification.cutTexts(context: Context, opened: Boolean): List<String> {
    val views = textsIn(shown(context, opened))
    val cut = views.mapNotNull { view ->
        val layout = view.layout
        // The line under a closed title has a height of its own, a little less than the letters ask for: it takes away only the air under them.
        val line = (0 until layout.lineCount).firstOrNull { layout.getEllipsisCount(it) > 0 || (opened && layout.getLineBottom(it) > view.height) } ?: return@mapNotNull null
        "\"${view.text}\" ends at \"${view.text.take(layout.getLineStart(line) + layout.getEllipsisStart(line))}\""
    }
    val due = if (opened) listOf(Notification.EXTRA_TITLE, Notification.EXTRA_BIG_TEXT).mapNotNull { extras.getCharSequence(it)?.toString() } else emptyList()
    val seen = views.filter { it.width > 0 && it.height > 0 }.map { it.text.toString() }
    return cut + due.filter { it.isNotBlank() && it !in seen }.map { "\"$it\" isn't there" }
}

private fun textsIn(view: View): List<TextView> = when {
    view.visibility != View.VISIBLE -> emptyList()
    view is TextView -> if (view.id == APP_NAME || view.text.isNullOrBlank()) emptyList() else listOf(view)
    view is ViewGroup -> (0 until view.childCount).flatMap { textsIn(view.getChildAt(it)) }
    else -> emptyList()
}

/**
 * What can't be read to the end: of an opened notification anything, with any size of letters; of a closed one the title, see [CLOSED].
 * [made] is asked for the notifications again with each size, for what one says may depend on it.
 */
internal fun cutTexts(app: Application, letters: List<Float> = LETTERS, made: () -> Map<String, Notification>): List<String> = try {
    letters.flatMap { scale -> listOf(0 to "", 300 to " bold").map { Triple(scale, it.first, "${scale}x${it.second}") } }.flatMap { (scale, weight, size) ->
        RuntimeEnvironment.setFontScale(scale)
        app.resources.configuration.fontWeightAdjustment = weight
        made().flatMap { (name, notification) ->
            val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
            val closed = if (scale <= CLOSED) notification.cutTexts(app, opened = false).filter { it.startsWith("\"$title\"") } else emptyList()
            notification.cutTexts(app, opened = true).map { "$name, opened, letters $size: $it" } + closed.map { "$name, closed, letters $size: $it" }
        }
    }
} finally {
    RuntimeEnvironment.setFontScale(1f)
    app.resources.configuration.fontWeightAdjustment = 0
}

/** The same for notifications that are already there. */
internal fun Map<String, Notification>.cutTexts(app: Application): List<String> = cutTexts(app) { this }
