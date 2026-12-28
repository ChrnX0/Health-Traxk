package club.touchtech.openmemeband.protocol.features

import java.time.LocalDateTime
import kotlin.math.abs

/**
 * A notice that changes in place: an order on its way, a ride, a download. A Band 10 puts it above the others and renews its card, where
 * an ordinary notice sent again under the same [id] is one more message in the card. See docs/protocol/spec-notifications-calls-find.md.
 */
public data class LiveNotice(
    val id: Int,
    val packageName: String,
    val appName: String,
    val words: LiveWords,
    val postedAt: LocalDateTime,
    /** Takes the place of the card without vibrating and without lighting the screen. */
    val quiet: Boolean,
)

/**
 * What such a notice says now. [extras] are the short things that the phone shows apart from the text, as the hour of arrival, and
 * [percent] is how far it has come, or null when nobody knows.
 */
public data class LiveWords(val title: String, val text: String, val extras: List<String> = emptyList(), val percent: Int? = null) {
    /** How it is laid out on the wrist. [note] stands over the bar: with one it is never empty, and without one it always is. */
    public data class Lines(val title: String, val text: String, val note: String)

    public val lines: Lines get() {
        val own = listOf(title, text).filter { it.isNotBlank() }
        val parts = own.toMutableList()
        extras.forEach { extra -> if (extra.isNotBlank() && parts.none { it.says(extra) }) parts += extra }
        // What the app wrote stays as it is.
        fun line(at: Int) = parts.getOrNull(at)?.let { if (at < own.size) it else it.begun() }.orEmpty()
        val first = line(0)
        val second = line(1)
        val rest = parts.drop(2)
        if (percent == null) return Lines(first, (listOf(second) + rest).filter { it.isNotEmpty() }.joinToString(BETWEEN), "")
        val share = "$percent%"
        val shares = Regex("(?<![\\p{L}\\p{N}.,])$percent([.,]\\d+)?\\s?%")
        val told = shares.containsMatchIn(first) || shares.containsMatchIn(second)
        return Lines(first, second, (if (told) rest else listOf(share) + rest).joinToString(BETWEEN).begun().ifEmpty { share })
    }

    private companion object {
        const val BETWEEN = "\u00A0· "
        val SPACES = Regex("[\\s\u00A0\u202F\u2009]+")

        /** As a line begins, with a capital. A name that has one inside, as "iFood", stays as it is. */
        fun String.begun(): String = if (takeWhile { !it.isWhitespace() }.any { it.isUpperCase() }) this else replaceFirstChar { it.titlecase() }

        /** Whether [part] stands here as words of their own: "3 min" doesn't in "13 minutos". */
        fun String.says(part: String): Boolean =
            Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(part.replace(SPACES, " ")) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
                .containsMatchIn(replace(SPACES, " "))
    }
}

/**
 * How often the wrist is told of what changed. The page that shows one such notice in full closes each time that it is renewed, so nobody
 * could read it if every second counted.
 */
public object LivePace {
    /** The least change of the bar that is worth a message of its own, in points of a hundred. */
    private const val STEP = 5
    private const val WORDS_MS = 30_000L
    private const val NUMBERS_MS = 60_000L
    private const val NAVIGATION_MS = 5_000L
    private const val BUZZ_MS = 180_000L
    private val NUMBER = Regex("\\d+([.,:/]\\d+)*")

    /** How long after the last message [now] may go, in milliseconds, or null when what is [shown] says as much. */
    public fun after(shown: LiveWords, now: LiveWords, navigation: Boolean): Long? {
        val otherWords = isNews(shown, now) || (shown.percent == null) != (now.percent == null)
        return when {
            !otherWords && shown.said() == now.said() && !isStep(shown.percent, now.percent) -> null
            navigation -> NAVIGATION_MS
            otherWords -> WORDS_MS
            else -> NUMBERS_MS
        }
    }

    /** Whether [now] says something else and not only another number. */
    public fun isNews(shown: LiveWords, now: LiveWords): Boolean = shown.said().replace(NUMBER, "#") != now.said().replace(NUMBER, "#")

    /**
     * Whether the wrist vibrates too for what the phone sounds for. [shown] is what the wrist says, or null when nobody knows, and [ago] is
     * how long ago this notice last made it vibrate, or null when it never did. A goal is only another number, and so is each minute of an
     * app that counts them down: a number has its turn when some time has passed.
     */
    public fun buzzes(shown: LiveWords?, now: LiveWords, ago: Long?): Boolean =
        shown == null || isNews(shown, now) || shown.said() != now.said() && (ago == null || ago >= BUZZ_MS)

    private fun LiveWords.said(): String = copy(percent = null).lines.run { "$title\n$text" }

    private fun isStep(from: Int?, to: Int?): Boolean = from != null && to != null && (abs(to - from) >= STEP || to >= 100 && from < 100)
}
