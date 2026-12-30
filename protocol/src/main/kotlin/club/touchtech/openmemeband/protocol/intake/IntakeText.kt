package club.touchtech.openmemeband.protocol.intake

import java.text.Normalizer
import java.time.LocalDateTime

/** Something understood from a sentence, to be shown to the person before it is saved. */
public data class ReadIntake(val kind: IntakeKind, val at: LocalDateTime, val count: Int = 1, val name: String = "")

/**
 * Reads sentences such as "duas cervejas às 8 da noite", "tomei o losartana agora" or "2 coffees 30 min ago", in Portuguese or English, as typed or
 * dictated. It works on the phone, with no network. Whatever it can't tell the kind of is left out, so the screen can say it wasn't understood.
 */
public object IntakeText {
    private val MEALS = Regex("\\b(cafe da manha|almoco|almocei|jantar|jantei|janta|lanche|lanchei|refeicao|comi|comida|breakfast|lunch|dinner|supper|snack|meal|ate)\\b")
    private val COFFEES = Regex("\\b(cafes?|cafezinhos?|expressos?|espressos?|cappuccinos?|capuccinos?|lattes?|coffees?|energeticos?|energy drinks?)\\b")
    private val DRINKS = Regex("\\b(cervejas?|chopps?|chopes?|brejas?|vinhos?|doses?|drinks?|drinques?|caipirinhas?|whisky|uisques?|vodkas?|gin|cachacas?|beers?|wines?|shots?)\\b")
    private val MEDICINES = Regex("\\b(remedios?|comprimidos?|medicamentos?|medicines?|medications?|meds|pills?)\\b")

    /** "tomei X" with nothing known in it: X is taken to be a medicine. */
    private val TOOK = Regex("\\b(?:tomei|took)\\b\\s+(.+)")

    private val NUMBERS = mapOf(
        "um" to 1, "uma" to 1, "dois" to 2, "duas" to 2, "tres" to 3, "quatro" to 4, "cinco" to 5, "seis" to 6,
        "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
    )

    private val AGO = Regex("\\b(?:(?:ha|faz)\\s+(\\d+)\\s*(horas?|h|minutos?|min)|(\\d+)\\s*(hours?|h|minutes?|min)\\s+ago)\\b")
    private val CLOCK = Regex(
        "(?:\\b(?:as|at)\\s+|@\\s*)?\\b(\\d{1,2})(?:(?::|h)(\\d{2})|h\\b)?\\s*(da manha|da tarde|da noite|am\\b|pm\\b)?",
    )
    private val NOON = Regex("\\bmeio[- ]dia\\b|\\bnoon\\b")
    private val MIDNIGHT = Regex("\\bmeia[- ]noite\\b|\\bmidnight\\b")
    private val YESTERDAY = Regex("\\b(ontem|yesterday)\\b")
    private val NOW = Regex("\\b(agora|now)\\b")

    /** Words that say nothing of which medicine it was. */
    private val FILLER = Regex("\\b(o|a|os|as|um|uma|meu|minha|my|the|de|do|da|as|at)\\b")

    /** Lower case without accents, keeping the length of each letter so that a name can be cut from the original. */
    private fun plain(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    public fun read(text: String, now: LocalDateTime): List<ReadIntake> {
        val parts = plain(text).split(Regex("[,;.]\\s+|\\s+(?:e|and|mais)\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
        val yesterday = YESTERDAY.containsMatchIn(plain(text))
        // A time said once goes for all that was said without one.
        val shared = parts.firstNotNullOfOrNull { timeOf(it) }
        return parts.mapNotNull { part ->
            val time = timeOf(part) ?: shared
            val rest = part.replace(AGO, " ").let { if (time?.ago == null) it.replace(CLOCK_WITH_MARK, " ") else it }
                .replace(NOON, " ").replace(MIDNIGHT, " ").replace(YESTERDAY, " ").replace(NOW, " ").trim()
            val (kind, match) = kindOf(rest) ?: return@mapNotNull null
            val name = if (kind == IntakeKind.MEDICINE) medicineName(rest, match) else ""
            ReadIntake(kind, momentOf(time, kind, now, yesterday), countOf(rest, match), name)
        }
    }

    /** A time of day with something that says it is one: "às 8", "8h30", "8:30", "8 da noite". A bare "2" is a count. */
    private val CLOCK_WITH_MARK = Regex(
        "(?:\\b(?:as|at)\\s+|@\\s*)\\d{1,2}(?:(?::|h)\\d{2}|h\\b)?\\s*(?:da manha|da tarde|da noite|am\\b|pm\\b)?" +
            "|\\b\\d{1,2}(?:(?::|h)\\d{2}|h\\b)\\s*(?:da manha|da tarde|da noite|am\\b|pm\\b)?" +
            "|\\b\\d{1,2}\\s*(?:da manha|da tarde|da noite|am\\b|pm\\b)",
    )

    private class Time(val hour: Int = 0, val minute: Int = 0, val half: String? = null, val ago: Long? = null)

    private fun timeOf(part: String): Time? {
        AGO.find(part)?.let { m ->
            val (amount, unit) = if (m.groupValues[1].isNotEmpty()) m.groupValues[1] to m.groupValues[2] else m.groupValues[3] to m.groupValues[4]
            val minutes = amount.toLongOrNull()?.takeIf { it <= 48 * 60 } ?: return null
            return Time(ago = if (unit.startsWith("h")) minutes * 60 else minutes)
        }
        if (NOON.containsMatchIn(part)) return Time(12, half = "exact")
        if (MIDNIGHT.containsMatchIn(part)) return Time(0, half = "exact")
        val marked = CLOCK_WITH_MARK.find(part) ?: return null
        val m = CLOCK.find(marked.value) ?: return null
        val hour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].toIntOrNull() ?: 0
        if (hour > 23 || minute > 59) return null
        val half = when (m.groupValues[3]) {
            "da manha", "am" -> "am"
            "da tarde", "da noite", "pm" -> "pm"
            else -> null
        }
        return Time(hour, minute, half)
    }

    /** The moment meant: never one still to come. */
    private fun momentOf(time: Time?, kind: IntakeKind, now: LocalDateTime, yesterday: Boolean): LocalDateTime {
        val now0 = now.withSecond(0).withNano(0)
        if (time == null) return if (yesterday) now0.minusDays(1) else now0
        time.ago?.let { return now0.minusMinutes(it) }
        val day = if (yesterday) now0.toLocalDate().minusDays(1) else now0.toLocalDate()
        val hour = time.hour
        val hours = when {
            time.half == "am" -> listOf(hour % 12)
            time.half == "pm" -> listOf(hour % 12 + 12)
            time.half == "exact" || hour > 12 || hour == 0 -> listOf(hour)
            // Nobody has a coffee at 4 in the morning as a rule, nor a beer at 8: those are read as the later of the two.
            hour <= 6 || (kind == IntakeKind.DRINK && hour < 12) -> listOf(hour, hour + 12)
            else -> listOf(hour)
        }
        val moments = hours.map { day.atTime(it, time.minute) }
        return moments.filter { !it.isAfter(now0) }.maxOrNull() ?: moments.max().minusDays(1)
    }

    private fun kindOf(part: String): Pair<IntakeKind, MatchResult>? {
        MEALS.find(part)?.let { return IntakeKind.MEAL to it }
        MEDICINES.find(part)?.let { return IntakeKind.MEDICINE to it }
        // Before the drinks: the "drinks" of "energy drinks" are no alcohol.
        COFFEES.find(part)?.let { return IntakeKind.COFFEE to it }
        DRINKS.find(part)?.let { return IntakeKind.DRINK to it }
        return TOOK.find(part)?.let { IntakeKind.MEDICINE to it }
    }

    private fun countOf(part: String, match: MatchResult): Int {
        val word = part.substring(0, match.range.first).trim().split(' ').lastOrNull().orEmpty()
        val count = word.toIntOrNull() ?: NUMBERS[word] ?: return 1
        return count.coerceIn(1, MAX_COUNT)
    }

    /** "tomei o losartana" and "remédio losartana" name it "losartana". */
    private fun medicineName(part: String, match: MatchResult): String {
        val said = if (MEDICINES.matches(match.value)) part.substring(match.range.last + 1) else match.groupValues[1]
        return said.replace(MEDICINES, " ").replace(FILLER, " ").replace(Regex("\\b\\d+\\b"), " ").replace(Regex("\\s+"), " ").trim().take(MAX_NAME)
    }

    public const val MAX_COUNT: Int = 20
    public const val MAX_NAME: Int = 32
}
