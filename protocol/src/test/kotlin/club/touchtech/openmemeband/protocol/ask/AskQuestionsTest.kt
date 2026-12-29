package club.touchtech.openmemeband.protocol.ask

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * What people ask, and what each question means, from the files of `resources/ask`.
 *
 * A meaning is written as `subject want` and what else was said, in any order:
 * `top=3`, `by=day`, `limit>480`, `limit=360..420`, `limit<23:00`, `limit=high`, `check>=3`, `every`, `@12-16`, `@12-06..12-12`, `@12-01..` (up to today), `@11` (November), `@2025`, `@all`, `than@11`, `only=weekend`,
 * `when=tag:alcohol`, `with=steps`, and `~word` for what wasn't understood. Two questions in one breath are held together by ` & `, and one that goes on from
 * another is told after it: `quanto dormi ontem? > e anteontem?`. The names that only the app knows come from its lines with a `!`, and count for all questions.
 */
class AskQuestionsTest {
    private val today = LocalDate.of(2026, 12, 16)

    @Test
    fun `questions in Portuguese mean what they should`() = check("pt", AskNow(today, DayOfWeek.SUNDAY))

    @Test
    fun `questions in English mean what they should`() = check("en", AskNow(today, DayOfWeek.SUNDAY, monthFirst = true))

    private fun check(language: String, now: AskNow) {
        val lines = javaClass.getResource("/ask/$language.txt")!!.readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }
        val reader = QuestionReader(language).knowing(names(lines))
        val questions = lines.filterNot { it.startsWith("!") }.map { line -> line.split(" | ").also { assertEquals(2, it.size, line) } }
        val wrong = questions.mapNotNull { (question, meaning) ->
            val read = runCatching { told(reader.after(question, now)) }.getOrElse { "$it at ${it.stackTrace.firstOrNull()}" }
            if (meaning.split(" & ").map(::parts) == read.split(" & ").map(::parts)) null else "$question\n    is    $meaning\n    read  $read"
        }
        if (wrong.isNotEmpty()) fail("${wrong.size} of ${questions.size} questions were read wrong:\n${wrong.joinToString("\n")}")
    }

    private fun names(lines: List<String>): AskNames {
        fun all(what: String) = lines.filter { it.startsWith("! $what ") }.associate { line -> line.removePrefix("! $what ").split(" = ").let { (name, key) -> name to key } }
        return AskNames(all("sport"), all("tag"))
    }

    /** What the last of the questions means that were asked one after another. */
    internal fun QuestionReader.after(questions: String, now: AskNow): Understood =
        questions.split(" > ").fold(null as Understood?) { before, question -> read(question, now, before as? Understood.Asked) }!!

    private fun parts(meaning: String): Set<String> = meaning.split(' ').map { part -> if ('@' in part) part.substringBefore('@') + "@" + told(span(part.substringAfter('@'))) else part }.toSet()

    private fun span(text: String): Span = when {
        text == "all" -> Span(null, today)
        text.endsWith("..") -> Span(day(text.dropLast(2)), today)
        ".." in text -> Span(day(text.substringBefore("..")), day(text.substringAfter("..")))
        text.length == 2 -> YearMonth.of(today.year, text.toInt()).let { Span(it.atDay(1), it.atEndOfMonth()) }
        text.length == 4 -> Span(LocalDate.of(text.toInt(), 1, 1), LocalDate.of(text.toInt(), 12, 31))
        text.length == 7 -> YearMonth.parse(text).let { Span(it.atDay(1), it.atEndOfMonth()) }
        else -> day(text).let { Span(it, it) }
    }

    private fun day(text: String): LocalDate = LocalDate.parse(if (text.length == 5) "${today.year}-$text" else text)

    private fun told(span: Span): String = when {
        span.first == null && span.last == today -> "all"
        span.first == span.last -> "${span.last}"
        else -> "${span.first}..${span.last}"
    }

    internal fun told(understood: Understood): String = when (understood) {
        is Understood.Refused -> "no:${understood.why.name.lowercase()}"
        is Understood.Asked -> understood.questions.joinToString(" & ") { question ->
            buildList {
                add(told(question.about))
                add(question.want.name.lowercase())
                if (question.top != 1) add("top=${question.top}")
                question.by?.let { add("by=${it.name.lowercase()}") }
                question.limit?.let { add("limit" + told(it, question.about)) }
                question.check?.let { add("check" + told(it, question.about)) }
                if (question.every) add("every")
                question.span?.let { add("@" + told(it)) }
                question.than?.let { add("than@" + told(it)) }
                question.only.forEach { add("only=" + told(it)) }
                question.beside?.let { add("when=" + told(it)) }
                question.other?.let { add("with=" + told(it)) }
            }.joinToString(" ")
        } + (understood.unknown.map { "~" + Tokens.plain(it).replace(' ', '_') } + understood.fixed.map { (typed, read) -> "fixed:$typed>$read" }).joinToString("") { " $it" }
    }

    private fun told(about: About): String = when (about) {
        is About.Number -> about.key
        is About.Workouts -> "workouts" + (about.sport?.let { "/$it" } ?: "") + (about.figure?.let { ".${it.name.lowercase()}" } ?: "")
        is About.Tag -> "tag:" + (if (about.there) "" else "!") + about.key
        About.Goals -> "goals"
        About.Everything -> "all"
    }

    private fun told(which: Which): String = when (which) {
        is Which.Weekdays -> if (which.weekend) "weekend" else if (which.week) "weekdays" else which.days.sorted().joinToString("+") { it.name.take(3).lowercase() }
        is Which.Kind -> which.kind.name.lowercase()
        Which.Holiday -> "holiday"
        is Which.Tag -> told(About.Tag(which.key, which.there))
        is Which.Workouts -> (if (which.there) "" else "!") + told(About.Workouts(which.sport))
        is Which.Part -> which.part.name.lowercase()
        is Which.Number -> which.key + told(which.limit, About.Number(which.key))
    }

    private fun told(limit: Limit, about: About): String = when (limit) {
        is Limit.Word -> "=" + limit.name.lowercase().replace("_", "")
        is Limit.Value -> {
            val clock = about is About.Number && AskNumbers[about.key].clock
            fun number(value: Double): String = if (clock) "%d:%02d".format(value.toInt() / 60, value.toInt() % 60) else if (value % 1 == 0.0) "${value.toInt()}" else "$value"
            val unit = when (limit.figure) {
                null -> ""
                Figure.DISTANCE -> "m"
                Figure.TIME -> "min"
                Figure.ENERGY -> "kcal"
                Figure.HEART -> "bpm"
                else -> limit.figure!!.name.lowercase()
            }
            val sign = when (limit.than) {
                Limit.Than.MORE -> ">"
                Limit.Than.AT_LEAST -> ">="
                Limit.Than.LESS -> "<"
                Limit.Than.AT_MOST -> "<="
                Limit.Than.BETWEEN -> "="
            }
            sign + number(limit.value) + (limit.to?.let { "..${number(it)}" } ?: "") + (limit.lower?.let { "/${number(it)}" } ?: "") + (limit.lowerTo?.let { "..${number(it)}" } ?: "") + unit
        }
    }
}
