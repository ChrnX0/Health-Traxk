package club.touchtech.openmemeband.protocol.activity

/**
 * What an assistant wrote, ready to be shown. Models answer with the marks of Markdown even when nobody asks for them, and a person would
 * read "## Resumo" and "**52 min**".
 */
public object AssistantAnswerText {
    /**
     * A heading, a paragraph or an item of a list. [bold] are the parts of [text] that stand out, [mark] is what comes before an item, and
     * [level] how far in it is: an item inside another, or a paragraph under one.
     */
    public data class Block(
        val text: String,
        val bold: List<IntRange> = emptyList(),
        val heading: Boolean = false,
        val mark: String? = null,
        val level: Int = 0,
    ) {
        /** Where the addresses of pages are in [text], without what only ends the sentence. */
        val pages: List<IntRange>
            get() = address.findAll(text).filter { it.value.startsWith("https://") }.map { found -> found.range.first..found.range.last - found.value.takeLastWhile { it in ".,;:!?'" }.length }.toList()
    }

    private val quote = Regex("^ {0,3}(> ?)+")
    private val fence = Regex("^ *(```|~~~).*")
    private val rule = Regex("^ {0,3}([-*_])( *\\1){2,} *$")
    private val heading = Regex("^ {0,3}#{1,6} +(.*?)(?: +#+)? *$")
    private val item = Regex("^( *)([-*+•]|\\d{1,3}[.)]) +(?:\\[[ xX]] +)?(.*)$")
    private val underHeader = Regex("^ *\\|? *:?-+:? *(\\| *:?-+:? *)*\\|? *$")
    private val lineBreak = Regex("<br */?>", RegexOption.IGNORE_CASE)
    // Brackets in an address come in pairs, as in ".../Sono_(biologia)". Marks at its end are the answer's.
    private val address = Regex("https?://(?:[^\\s<>\"\\]()]|\\([^\\s<>\"\\]()]*\\))*(?:[^\\s<>\"\\]()*_]|\\([^\\s<>\"\\]()]*\\))")
    private val insideFigure = Regex("(?<=\\d) (?=(?:h|min|s|ms|km|m|cm|kg|g|mg|ml|kcal|bpm|rpm|°C|%)(?![\\p{L}\\d]))|(?<=\\d ?h) (?=\\d{1,2} ?m)")

    public fun blocks(answer: String): List<Block> {
        val lines = answer.lines().map { it.replace("\t", "    ") }
        val blocks = mutableListOf<Block>()
        // The lines of the paragraph or item being read, and how far in each of the items around it starts.
        val open = mutableListOf<String>()
        var mark: String? = null
        var level = 0
        val items = mutableListOf<Int>()

        fun close() {
            // The lines of a paragraph stay apart, as in a list without marks. An item is one sentence.
            if (open.isNotEmpty()) inline(open.joinToString(if (mark == null) "\n" else " ")).let { blocks += Block(it.text, it.bold, mark = mark, level = level) }
            open.clear()
            mark = null
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i].replace(quote, "")
            val asHeading = heading.matchEntire(line)
            val asItem = item.matchEntire(line)
            val indent = line.indexOfFirst { it != ' ' }
            when {
                line.isBlank() || rule.matches(line) -> close()
                fence.matches(line) -> {
                    close()
                    val end = (i + 1 until lines.size).firstOrNull { fence.matches(lines[it]) } ?: lines.size
                    if (end > i + 1) blocks += Block(lines.subList(i + 1, end).joinToString("\n"))
                    i = end
                }
                asHeading != null -> {
                    close()
                    items.clear()
                    blocks += Block(inline(asHeading.groupValues[1]).text, heading = true)
                }
                '|' in line && i + 1 < lines.size && '|' in lines[i + 1] && underHeader.matches(lines[i + 1]) -> {
                    close()
                    items.clear()
                    val end = (i + 2 until lines.size).firstOrNull { '|' !in lines[it] } ?: lines.size
                    blocks += table(cells(line), lines.subList(i + 2, end).map(::cells))
                    i = end - 1
                }
                asItem != null -> {
                    close()
                    while (items.isNotEmpty() && indent < items.last() + 2) items.removeLast()
                    level = items.size
                    items += indent
                    mark = asItem.groupValues[2].let { if (it[0].isDigit()) it.dropLast(1) + "." else "•" }
                    open += asItem.groupValues[3].trimEnd()
                }
                else -> {
                    if (open.isEmpty()) {
                        items.removeAll { indent < it + 2 }
                        level = items.size
                    }
                    open += line.trim()
                }
            }
            i++
        }
        close()
        return blocks
    }

    /** The same words in plain text, for a note or a comparison. */
    public fun plain(answer: String): String = blocks(answer).joinToString("\n") { block ->
        val room = "  ".repeat(block.level)
        room + (block.mark?.let { "$it " } ?: "") + block.text.replace("\n", "\n$room")
    }

    /** A phone has no room for columns, so each row is an item that names what it is about and then each value. */
    private fun table(header: List<String>, rows: List<List<String>>): List<Block> = rows.map { row ->
        val name = row.firstOrNull().orEmpty()
        val values = row.drop(1).mapIndexedNotNull { i, value ->
            val of = header.getOrNull(i + 1).orEmpty()
            if (value.isEmpty()) null else if (of.isEmpty() || header.size == 2) value else "$of:\u00A0$value"
        }
        val text = if (header.size == 2) (listOf(name) + values).joinToString(": ") else (listOf(name) + values).filter { it.isNotEmpty() }.joinToString("\u00A0· ")
        Block(text, bold = if (name.isEmpty()) emptyList() else listOf(name.indices), mark = "•")
    }

    private fun cells(row: String): List<String> =
        row.trim().removePrefix("|").removeSuffix("|").split('|').map { inline(it.replace(lineBreak, " ").trim()).text }

    private class Inline(val text: String, val bold: List<IntRange>)

    private fun inline(raw: String): Inline {
        val text = StringBuilder()
        val bold = mutableListOf<IntRange>()

        /** Adds what [part] says, and what stands out in it. */
        fun add(part: String, standsOut: Boolean = false) {
            val inner = inline(part)
            val from = text.length
            text.append(inner.text)
            if (standsOut) {
                if (text.length > from) bold += from until text.length
            } else {
                inner.bold.mapTo(bold) { it.first + from..it.last + from }
            }
        }

        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            val run = raw.countFrom(i, c)
            when {
                c == '\\' && raw.getOrNull(i + 1)?.let { it in ESCAPED } == true -> {
                    text.append(raw[i + 1])
                    i += 2
                }
                c == '`' -> {
                    val end = raw.indexOf("`".repeat(run), i + run)
                    text.append(if (end < 0) raw.substring(i, i + run) else raw.substring(i + run, end))
                    i = if (end < 0) i + run else end + run
                }
                c == '<' && lineBreak.matchesAt(raw, i) -> {
                    text.append('\n')
                    i = raw.indexOf('>', i) + 1
                }
                c == 'h' && address.matchesAt(raw, i) -> {
                    val found = address.matchAt(raw, i)!!.value
                    text.append(found)
                    i += found.length
                }
                c == '[' -> {
                    val link = link(raw, i)
                    if (link == null) {
                        text.append(c)
                        i++
                    } else {
                        val from = text.length
                        add(link.label)
                        if (text.substring(from) != link.address) text.append(" (").append(link.address).append(')')
                        i = link.end
                    }
                }
                c == '*' || c == '_' -> {
                    // Three together may close apart: those that close last are around the others.
                    val (marks, end) = (if (run == 3) listOf(3, 2, 1) else listOf(run)).map { it to closing(raw, i, it) }.maxBy { it.second }
                    if (end < 0) {
                        text.append(raw, i, i + run)
                        i += run
                    } else {
                        add(raw.substring(i + marks, end), standsOut = marks >= 2)
                        i = end + marks
                    }
                }
                else -> {
                    text.append(c)
                    i++
                }
            }
        }
        // "52" and "min", or "6h" and "42m", stay in one line.
        return Inline(text.replace(insideFigure, "\u00A0"), bold)
    }

    /** Where the [run] marks that open at [start] close, or -1 if they aren't a pair: "2*3*4", "deep_sleep_minutes", "5 * 3". */
    private fun closing(raw: String, start: Int, run: Int): Int {
        val mark = raw[start]
        if (run > 3) return -1
        // Two asterisks say it by themselves. One of them, or an underscore, may be part of a word.
        val alone = run == 1 || mark == '_'
        if (raw.getOrNull(start + run)?.isWhitespace() != false) return -1
        if (alone && start > 0 && raw[start - 1].isLetterOrDigit()) return -1
        var i = start + run
        while (i < raw.length) {
            val here = raw.countFrom(i, raw[i])
            when {
                raw[i] == '\\' -> i += 2
                raw[i] != mark -> i++
                (if (run == 1) here == 1 else here >= run) && !raw[i - 1].isWhitespace() && !(alone && raw.getOrNull(i + here)?.isLetterOrDigit() == true) ->
                    return i + here - run
                else -> i += here
            }
        }
        return -1
    }

    private class Link(val label: String, val address: String, val end: Int)

    /** The link `[label](address)` that begins at [start], if there is one. */
    private fun link(raw: String, start: Int): Link? {
        var depth = 0
        val close = (start until raw.length).firstOrNull { i ->
            if (raw[i] == '[') depth++ else if (raw[i] == ']') depth--
            depth == 0
        } ?: return null
        if (raw.getOrNull(close + 1) != '(') return null
        val found = address.matchAt(raw, close + 2)?.value ?: return null
        val end = raw.indexOf(')', close + 2 + found.length)
        return if (end < 0) null else Link(raw.substring(start + 1, close), found, end + 1)
    }

    private fun String.countFrom(start: Int, c: Char): Int = (start until length).takeWhile { this[it] == c }.size

    private const val ESCAPED = "\\`*_{}[]()<>#+-.!|~"
}
