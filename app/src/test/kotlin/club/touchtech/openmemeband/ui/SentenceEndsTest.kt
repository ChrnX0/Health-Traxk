package club.touchtech.openmemeband.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Where a text ends in a period. A title, and the note under one, is read at a glance: one sentence has none there, and several have theirs.
 * What is read as a text, such as a hint beside its button or the lines of an empty page, always has it.
 * Checked on the sources, by the place that each text is handed to, so that a page which no test opens counts too.
 */
class SentenceEndsTest {
    private val res = listOf("src/main/res", "app/src/main/res").map(::File).first { it.isDirectory }
    private val sources = File(res.parentFile, "kotlin").walk().filter { it.extension == "kt" }.associate { it.path to it.readText() }
    private val folders = listOf("values", "values-pt-rBR")

    @Test
    fun `a note under a title ends in a period only where it has more than one sentence`() {
        val place = mapOf("StatusBanner" to 3, "BannerContent" to 3, "BandStateRow" to 2, "ConnectFirstStateRow" to 0, "NudgeCard" to 2, "PushedScreen" to 2)
        val notes = handedTo("[A-Z]\\w*(?:Row|Switch)|FoldGroup|StatusBanner|BannerContent|NudgeCard|PushedScreen", "subtitle", followed = true) { place[it] ?: 1 }
        assertTrue("only ${notes.size} notes", notes.size > 550)
        assertEquals("", wronglyEnded(notes))
    }

    @Test
    fun `a title ends in a period only where it has more than one sentence`() {
        val place = mapOf("StatusBanner" to 2, "BannerContent" to 2, "BandStateRow" to 1, "NudgeCard" to 1)
        // What a hint says is a text, with its button beside it, and the row that asks to connect the band brings its own title.
        val titles = handedTo("(?!HintRow|ConnectFirstStateRow)[A-Z]\\w*(?:Row|Switch|Card|Banner|Head|Title|Header|Screen)|FoldGroup|OmbTopBar|BannerContent", "title") { place[it] ?: 0 }
        assertTrue("only ${titles.size} titles", titles.size > 500)
        assertEquals("", wronglyEnded(titles))
    }

    /** The words of a rule can be pressed, so it isn't handed over as a title, but it is one, and what it has done is its note. */
    @Test
    fun `a rule and what it has done end as a title and its note do`() {
        val rule = setOf("when", "meeting", "heart").map { "rules_sentence_$it" } + setOf("off", "never", "waiting", "until", "since", "untested", "testing").map { "rules_proof_$it" }
        assertEquals("in both languages", rule.size * 2, texts { it in rule }.size)
        assertEquals("", wronglyEnded(rule.toSet()))
    }

    /** The search tells why a setting isn't there under the name of the setting. */
    @Test
    fun `why the search finds a setting that isn't there ends as a note does`() {
        val catalogue = sources.entries.single { it.key.endsWith("ControlCatalog.kt") }.value
        val why = Regex("missing(?:: Int)? = R\\.string\\.(\\w+)").findAll(catalogue).map { it.groupValues[1] }.toSet() + "only_band_refused"
        assertTrue("only $why", why.size > 9)
        assertEquals("", wronglyEnded(why))
    }

    @Test
    fun `a hint and an empty page speak in whole sentences`() {
        val hints = handedTo("HintRow", "text") { 0 }
        val lines = handedTo("EmptyCard", "first") { 1 } + handedTo("EmptyCard", "second") { 2 }
        assertTrue("only ${hints.size} hints and ${lines.size} lines", hints.size > 15 && lines.size > 10)
        assertEquals("", texts { it in hints + lines }.filterNot { (_, text) -> Regex("[.!?…]”?$|%\\d\\\$s$").containsMatchIn(text) }.joinToString("\n") { (name, text) -> "$name: $text" })
    }

    /** "A pulseira não respondeu. Pode não ter tocado" looks cut. A question may be followed by its answer: "Foram vários dias? Marcar todos". */
    @Test
    fun `the last of several sentences ends too`() {
        val open = texts { true }.filter { (_, text) -> Regex("(?<!^\\d)[.!…](?: |\\\\n)+[“(]?\\p{Lu}").containsMatchIn(text) && !Regex("[.!?…:]”?\\)?$|%\\d\\\$[sd]$").containsMatchIn(text) }
        assertEquals("", open.joinToString("\n") { (name, text) -> "$name: $text" })
    }

    /** The same place on the page takes the same text in both languages, so one sentence that is a paragraph in one isn't a note in the other. */
    @Test
    fun `one sentence ends alike in both languages`() {
        // What ends in a short weekday has the period of the weekday.
        val ends = texts { it != "band_mon_fri" }.groupBy({ (where) -> where.substringAfterLast(' ') }, { (where, text) -> where.substringBefore('/') to text })
            .filterValues { all -> all.none { (_, text) -> hasSeveral(text) } }
            .mapValues { (_, all) -> all.groupBy({ it.first }, { (_, text) -> Regex("[.!?…:]?(?=”?$)").find(text)!!.value }).values.map { it.toSet() } }
            .filterValues { it.size == folders.size }
        assertTrue("only ${ends.size} texts", ends.size > 4000)
        assertEquals("", ends.filterValues { it.toSet().size > 1 }.keys.sorted().joinToString("\n") { name -> texts { it == name }.joinToString(" | ") { it.second } + " ($name)" })
    }

    /** One sentence has no period at its end, and several have one. */
    private fun wronglyEnded(names: Set<String>) = texts { it in names }
        .filter { (_, text) -> if (hasSeveral(text)) !Regex("[.!?…]$").containsMatchIn(text) else text.endsWith(".") }
        .joinToString("\n") { (name, text) -> "$name: $text" }

    /** What is filled in at the very beginning may be a sentence too. */
    private fun hasSeveral(text: String) = Regex("(?:(?<!^\\d)[.!?]|^%1\\\$s\\.?)(?: |\\\\n)+[“(]?\\p{Lu}").containsMatchIn(text)

    /** Every text whose name [wanted] takes, in both languages, with where it is. */
    private fun texts(wanted: (String) -> Boolean): List<Pair<String, String>> = folders.flatMap { folder ->
        File(res, folder).listFiles { f -> f.name.startsWith("strings") }!!.sorted().flatMap { file ->
            val all = file.readText()
            val single = Regex("<string name=\"(\\w+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(all).map { it.groupValues[1] to it.groupValues[2] }
            val counted = Regex("<plurals name=\"(\\w+)\"[^>]*>(.*?)</plurals>", RegexOption.DOT_MATCHES_ALL).findAll(all).flatMap { one ->
                Regex("<item quantity=\"\\w+\">(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(one.groupValues[2]).map { one.groupValues[1] to it.groupValues[1] }
            }
            (single + counted).filter { (name) -> wanted(name) }.map { (name, text) -> "$folder/${file.name} $name" to text.trim() }.toList()
        }
    }

    /**
     * The names of the texts that the main sources hand to [calls] as [name], or at the [place] of a call where it isn't named.
     * [followed]: also those of the value, the list, the function or the property that is handed over in their stead.
     */
    private fun handedTo(calls: String, name: String, followed: Boolean = false, place: (String) -> Int): Set<String> {
        val call = Regex("(?<![\\w.]|fun )($calls)\\(")
        return sources.flatMap { (file, code) ->
            call.findAll(code).flatMap { found ->
                val parts = code.handed(found.range.last + 1)
                val part = parts.firstOrNull { it.startsWith("$name = ") }?.removePrefix("$name = ") ?: parts.getOrNull(place(found.groupValues[1]))?.takeUnless { Regex("^\\w+ = ").containsMatchIn(it) }
                if (part == null) emptySet() else own(part) + if (followed) named(part, code.substring(maxOf(code.lastIndexOf(" fun ", found.range.first), 0), found.range.first), file) else emptySet()
            }.toList()
        }.toSet()
    }

    private fun own(code: String) = Regex("R\\.(?:string|plurals)\\.(\\w+)").findAll(code).map { it.groupValues[1] }.toSet()

    /** A function, a property, or what an enum gives each of its own. [after]: whether it may stand after a dot, and [alone], whether it may stand without one. */
    private class Named(val file: String, val function: Boolean, val hidden: Boolean, val after: Boolean, val alone: Boolean, val body: String)

    private val everyName: Map<String, List<Named>> by lazy {
        val declared = Regex("\\n( *)(?:@get:StringRes\\s+)?((?:(?:internal|private|public|override) )*)(fun|val) ([A-Z][\\w.]*\\??\\.)?(\\w+)(?=[(:]| =)")
        sources.flatMap { (file, code) ->
            declared.findAll(code).map { found ->
                val (margin, how, kind, of, name) = found.destructured
                name to Named(file, kind == "fun", "private" in how, after = of.isNotEmpty() || margin.isNotEmpty(), alone = of.isEmpty(), code.statement(found.range.last + 1))
            } + Regex("enum class \\w+\\(").findAll(code).flatMap { found ->
                val open = code.indexOf('{', found.range.last)
                Regex("val (\\w+): Int").findAll(code.substring(found.range.last, open)).map { it.groupValues[1] to Named(file, function = false, hidden = false, after = true, alone = false, code.statement(open)) }
            }
        }.groupBy({ it.first }, { it.second })
    }

    /** The texts of what [part] names: a value [above] it in its function, or a function or property of the sources, first those of its own [file]. */
    private fun named(part: String, above: String, file: String, steps: Int = 2): Set<String> {
        // Several facts on one line are no sentence, and asNote() ends what it puts together by itself.
        if (steps == 0 || '"' in part || "joinToString" in part || "asNote()" in part) return emptySet()
        // What is asked says nothing, only what comes of it.
        val said = part.replace(Regex("\\b(?:if|when) \\((?:[^()]|\\((?:[^()]|\\([^()]*\\))*\\))*\\)"), "").replace(Regex("(?m)^[^\\n{}]*? ->"), "")
        return Regex("(\\.)?\\b([a-z]\\w*)\\b(?=(\\(|\\??\\.\\w|\\[)?)").findAll(said).flatMap { found ->
            val (dot, name, after) = found.destructured
            when {
                name in setOf("if", "else", "when", "is", "null", "it", "let", "stringResource") || after.endsWith("[") || '.' in after -> emptySet()
                dot.isEmpty() && after.isEmpty() -> {
                    val value = Regex("\\bval (?:\\([^()\\n]*\\b$name\\b[^()\\n]*\\)|$name)(?:: [\\w.?]+)? = ").findAll(above).lastOrNull()
                    val each = Regex("\\{ \\([^()\\n]*\\b$name\\b[^()\\n]*\\) ->").findAll(above).lastOrNull()?.let { above.take(it.range.first) }
                    when {
                        value != null -> above.statement(value.range.last + 1).let { own(it) + named(it, above.take(value.range.first), file, steps - 1) }
                        each != null && "listOf(" in each -> own(each.substringAfterLast("listOf("))
                        else -> emptySet()
                    }
                }
                else -> {
                    val all = everyName[name].orEmpty().filter { it.function == (after == "(") && if (dot.isEmpty()) it.alone else it.after }
                    all.filter { it.file == file }.ifEmpty { all.filterNot { it.hidden } }.takeIf { it.size <= 3 }.orEmpty().flatMap { own(it.body) }
                }
            }
        }.toSet()
    }

    /** What a function is given, one after the other: [from] is after the bracket that opens the call. */
    private fun String.handed(from: Int): List<String> {
        val parts = mutableListOf(StringBuilder())
        var depth = 0
        for (at in from until length) {
            val char = this[at]
            if (char in "([{") depth++
            if (char in ")]}" && --depth < 0) break
            if (char == ',' && depth == 0) parts += StringBuilder() else parts.last().append(char)
        }
        return parts.map { it.trim().toString() }
    }

    /** What begins at [from], up to the end of the line on which nothing is open any more. */
    private fun String.statement(from: Int): String {
        var depth = 0
        for (at in from until length) {
            val char = this[at]
            if (char in "([{") depth++
            if (char in ")]}" && --depth < 0) return substring(from, at)
            if (char == '\n' && depth == 0 && !Regex("\\s*(?:\\?:|\\??\\.|else\\b|get\\()").matchesAt(this, at)) return substring(from, at)
        }
        return substring(from)
    }
}
