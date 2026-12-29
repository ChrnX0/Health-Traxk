package club.touchtech.openmemeband.protocol.ask

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.fail

/** Asks all the questions of `resources/ask` of histories of every length, and holds the answers against what has to be true of any answer. */
class EveryAnswerTest {
    @Test
    fun `of two years`() = check { MadeHistory.life(today = it) }

    @Test
    fun `of nothing at all`() = check { MadeHistory(it) }

    @Test
    fun `of the first day`() = check { MadeHistory.life(1, today = it) }

    @Test
    fun `of three days`() = check { MadeHistory.life(3, today = it) }

    @Test
    fun `of ten days`() = check { MadeHistory.life(10, today = it) }

    @Test
    fun `of five weeks`() = check { MadeHistory.life(35, today = it) }

    @Test
    fun `of somebody who stopped long ago`() = check { MadeHistory.life(100, ago = 60, today = it) }

    private fun check(history: (LocalDate) -> MadeHistory) {
        val wrong = ArrayList<String>()
        for (today in DAYS) {
            val answers = Answers(history(today).known())
            // All of them on the first of the days, and some on those that months and years begin on.
            for ((text, question) in questions(today)) {
                val told = runCatching { wrong(answers.of(question), today.toEpochDay()) }.getOrElse { listOf("$it at ${it.stackTrace.take(4).joinToString()}") }
                if (told.isNotEmpty()) wrong += "$text, on $today: ${told.joinToString()}"
            }
        }
        if (wrong.isNotEmpty()) fail("${wrong.size} answers cannot be:\n${wrong.joinToString("\n")}")
    }

    private fun wrong(answer: Answer, today: Long): List<String> = buildList {
        fun must(so: Boolean, what: String) {
            if (!so) add(what)
        }
        val said = answer.said
        // A single night leaves the margin of its average open on both sides.
        "$answer".replace(Regex("Estimate\\([^)]*\\)"), "").let { must("NaN" !in it && "Infinity" !in it, "no number: $it") }
        fun check(basis: Basis?, of: String) {
            if (basis == null) return
            must(basis.first <= basis.last, "$of ends before it begins: $basis")
            must(basis.last <= today, "$of is of days to come: $basis")
            must(basis.known >= 0 && (answer.question.about is About.Workouts || basis.known <= basis.wanted), "$of knows more days than there are: $basis")
            must(!basis.open || basis.last == today, "$of is open without today: $basis")
        }
        fun check(row: Row?, of: String) {
            if (row == null) return
            must((row.first ?: 0) <= (row.last ?: Long.MAX_VALUE), "$of ends before it begins: $row")
            must((row.last ?: 0) <= today, "$of is to come: $row")
            must(row.known >= 0, "$of has less than nothing: $row")
        }
        check(answer.basis, "the basis")
        must(answer.points.zipWithNext().all { (a, b) -> a.from < b.from }, "the points are not in order: ${answer.points}")
        // Whether the weight went down is told from what it was before.
        val before = said is Said.Two && (answer.question.about as? About.Number)?.key?.let { AskNumbers[it].exact } == true
        answer.basis?.takeUnless { before }?.let { basis -> must(answer.points.all { it.to >= basis.first && it.from <= basis.last }, "points beside the basis $basis: ${answer.points.filterNot { it.to >= basis.first && it.from <= basis.last }}") }
        must(answer.workouts.zipWithNext().all { (a, b) -> a > b }, "the workouts are not the newest first: ${answer.workouts}")
        when (said) {
            is Said.One -> {
                must((said.day ?: 0) <= today, "of a day to come")
                must(said.share == null || said.share in 0.0..1.0, "a share of ${said.share}")
            }
            is Said.Two -> {
                check(said.one.basis, "one side")
                check(said.other.basis, "the other side")
                val (one, other) = if (said.sums) said.one.total to said.other.total else said.one.amount?.value to said.other.amount?.value
                // As the pages write the two, and past midnight is later than the evening.
                val key = (answer.question.about as? About.Number)?.key
                val by = said.by?.value
                if (by != null && one != null && other != null && key != null) {
                    val less = AskNumbers.written(key, one) - AskNumbers.written(key, other)
                    must(listOf(0, -1_440, 1_440).any { abs(by - less - it) < 1e-6 } || said.matched, "$by is not $one less $other")
                }
            }
            is Said.Rows -> {
                (said.rows + said.ends).forEach { check(it, "a row") }
                must(said.rows.isNotEmpty(), "no rows")
                must(said.of >= said.rows.size, "${said.rows.size} rows of ${said.of}")
                must((said.rows + said.ends).distinct().size == said.rows.size + said.ends.size, "a row is told twice: $said")
            }
            is Said.Count -> {
                must(said.days in 0..said.of, "${said.days} of ${said.of}")
                must(said.untold >= 0, "untold ${said.untold}")
                must(said.list.size <= said.days, "${said.list.size} rows for ${said.days}")
                must(said.lately?.let { (has, of) -> has in 0..of && has <= said.days } != false, "lately ${said.lately} of ${said.days}")
                must(said.closest == null || said.days == 0, "the closest one, though there are some")
                (said.list + said.missed).forEach { check(it, "a row") }
            }
            is Said.When -> {
                check(said.row, "the day")
                must((said.row == null) == (said.ago == null), "a day without how long ago it was, or the other way round")
                must((said.ago ?: 0) >= 0, "in ${said.ago} days")
            }
            is Said.Streak -> {
                listOf(said.now, said.longest, said.last, said.maybe).forEach { check(it, "a streak") }
                fun Row?.long() = this?.amount?.value ?: 0.0
                must(said.now.long() <= said.longest.long(), "the longest is shorter than the one now: $said")
                must(said.last.long() <= said.longest.long(), "the longest is shorter than the last one: $said")
                must(said.maybe == null || said.maybe.long() > said.longest.long(), "it makes no difference: $said")
            }
            is Said.Nothing -> check(said.newest, "the newest")
            is Said.Report -> said.numbers.forEach { addAll(wrong(it, today)) }
            is Said.Spread -> must(said.low <= said.high && said.least.amount.value <= said.low && said.most.amount.value >= said.high, "the ends lie inside: $said")
            is Said.Causes -> must((said.causes.map { it.which } + said.alike).let { it.distinct().size == it.size }, "something is told twice: $said")
            else -> Unit
        }
    }

    private companion object {
        val DAYS = listOf(LocalDate.of(2026, 12, 16), LocalDate.of(2027, 1, 1), LocalDate.of(2028, 2, 29), LocalDate.of(2026, 3, 1))
        val READ = HashMap<LocalDate, List<Pair<String, Question>>>()

        /** What everything that people ask means on the day it is asked on. */
        fun questions(today: LocalDate): List<Pair<String, Question>> = READ.getOrPut(today) {
            listOf("pt", "en").flatMap { language ->
                val lines = EveryAnswerTest::class.java.getResource("/ask/$language.txt")!!.readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }
                fun names(what: String) = lines.filter { it.startsWith("! $what ") }.associate { line -> line.removePrefix("! $what ").split(" = ").let { (name, key) -> name to key } }
                val reader = QuestionReader(language).knowing(AskNames(names("sport"), names("tag")))
                val now = AskNow(today, DayOfWeek.SUNDAY, monthFirst = language == "en")
                lines.filterNot { it.startsWith("!") }.filterIndexed { i, _ -> today == DAYS.first() || (i + today.dayOfYear) % 5 == 0 }.flatMap { line ->
                    val text = line.substringBefore(" | ")
                    val read = text.split(" > ").fold(null as Understood?) { before, question -> reader.read(question, now, before as? Understood.Asked) }
                    (read as? Understood.Asked)?.questions.orEmpty().map { text to it }
                }
            }.distinctBy { it.second }
        }
    }
}
