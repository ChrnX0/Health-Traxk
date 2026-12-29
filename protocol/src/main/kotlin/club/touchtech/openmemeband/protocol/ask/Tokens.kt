package club.touchtech.openmemeband.protocol.ask

import java.text.Normalizer
import java.util.Locale

/** One word or number of a question. [word] is [raw] as all words are compared: small and without accents. With a [pause] a comma came before it, or the like. */
internal class Token(val raw: String, val word: String, val parts: Parts? = null, val pause: Boolean = false) {
    override fun toString(): String = word

    /** What a number was made of. */
    sealed interface Parts {
        data class Number(val value: Double) : Parts

        /** 7h30, 7h or 7:30. A time of the day or a length, which only what is around it can tell. */
        data class Hours(val hours: Int, val minutes: Int) : Parts

        /** 10/12, 25/12/2026 or 14/9: a date or a pressure. */
        data class Slashed(val first: Int, val second: Int, val third: Int?) : Parts

        /** 2026-12-25. */
        data class Date(val year: Int, val month: Int, val day: Int) : Parts
    }
}

internal object Tokens {
    private val MARKS = Regex("\\p{Mn}+")

    fun plain(text: String): String = MARKS.replace(Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD), "")

    /** What people write short, or join, and what it stands for. */
    private val SHORT = listOf(
        "\\bwhat's\\b" to "what is", "\\bhow's\\b" to "how is", "\\bwhen's\\b" to "when is", "\\bwho's\\b" to "who is", "\\bit's\\b" to "it is", "\\bthat's\\b" to "that is",
        "\\bcan't\\b" to "can not", "\\bwon't\\b" to "will not", "n't\\b" to " not", "'m\\b" to " am", "'ve\\b" to " have", "'re\\b" to " are", "'ll\\b" to " will",
        "'d\\b" to " would", "s'(?=\\s|$)" to "s", "'s\\b" to "", "\\bd'agua\\b" to "de agua",
    ).map { (short, whole) -> Regex(short) to whole }

    private val PAUSE = Regex("[,;:.?!\\n]")
    private const val NUMBER = "\\d+(?:[.,]\\d+)*"
    private val PIECE = Regex(
        "(?<date>\\d{4}-\\d{1,2}-\\d{1,2})(?!\\d)" +
            "|(?<slashed>\\d{1,3}\\s?/\\s?\\d{1,3}(?:/\\d{2,4})?)(?![\\d/])" +
            "|(?<dashed>\\d{1,2}-\\d{1,2}-\\d{4})(?!\\d)" +
            "|(?<clock>\\d{1,2}:\\d{2}(?!\\d)|\\d{1,2}\\s?h\\s?\\d{1,2}(?!\\d)(?:\\s?m(?:in)?\\b)?)" +
            "|(?<number>$NUMBER)" +
            "|(?<word>\\p{L}+)" +
            "|(?<sign>[<>≥≤%]=?|\\+)",
    )

    fun of(text: String): List<Token> {
        val plain = SHORT.fold(plain(text).replace('’', '\'').replace('`', '\'')) { all, (short, whole) -> short.replace(all, whole) }
        // Folding a text one letter at a time would keep its places, but "ﬁ" is two letters: the raw words are told by the plain ones instead.
        val raws = PIECE.findAll(text.lowercase(Locale.ROOT)).map { it.value }.groupBy(::plain)
        var end = 0
        return PIECE.findAll(plain).map { piece ->
            val word = piece.value
            val pause = end > 0 && PAUSE.containsMatchIn(plain.substring(end, piece.range.first))
            end = piece.range.last + 1
            fun named(name: String) = piece.groups[name] != null
            Token(raws[word]?.first() ?: word, word, when {
                named("date") -> word.split('-').map(String::toInt).let { (year, month, day) -> Token.Parts.Date(year, month, day) }
                named("dashed") -> word.split('-').map(String::toInt).let { (first, second, third) -> Token.Parts.Slashed(first, second, third) }
                named("slashed") -> word.split('/').map { it.trim().toInt() }.let { Token.Parts.Slashed(it[0], it[1], it.getOrNull(2)) }
                named("clock") -> word.split(':', 'h').map { part -> part.filter(Char::isDigit).toInt() }.let { (hours, minutes) -> Token.Parts.Hours(hours, minutes) }
                named("number") -> number(word)?.let(Token.Parts::Number)
                else -> null
            }, pause)
        }.toList()
    }

    /** 10.000 and 10,000 are ten thousand in either language; 7,5 and 7.5 are seven and a half. */
    fun number(text: String): Double? {
        val groups = text.split('.', ',')
        val separators = text.filterNot(Char::isDigit)
        return when {
            groups.size == 1 -> text.toDoubleOrNull()
            groups.drop(1).all { it.length == 3 } && groups.first().length in 1..3 && groups.first() != "0" && separators.toSet().size == 1 -> groups.joinToString("").toDoubleOrNull()
            groups.size == 2 -> "${groups[0]}.${groups[1]}".toDoubleOrNull()
            // 1.234,5
            separators.dropLast(1).toSet().size == 1 && separators.last() != separators.first() -> "${groups.dropLast(1).joinToString("")}.${groups.last()}".toDoubleOrNull()
            else -> null
        }
    }
}
