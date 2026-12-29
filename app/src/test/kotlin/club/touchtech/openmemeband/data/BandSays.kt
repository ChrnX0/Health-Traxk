package club.touchtech.openmemeband.data

/**
 * How a Band 10 says each thing, by the program of firmware 3.2.7 (docs/protocol/spec-message-formats.md §3). Only a few were seen on
 * a real one. A simulated band that says a thing in a way of its own can hide that the app doesn't understand the real one.
 */
object BandSays {
    /**
     * After the command, what may come with its type and subtype: `4.2` is a field 4 with a field 2 in it, `10.` an empty field 10,
     * `100=0` a status, `bare` nothing at all. What comes after `no` turns the phone down. A command that isn't here gets no answer
     * from a Band 10, or nobody has read which.
     */
    private val ways = """
        1/26 3.31
        1/27 3.33
        2/1 4.2
        2/2 4.3
        2/9 4.19
        2/14 4.35
        2/15 4. no 100=3
        2/17 4.5
        2/18 100=0 4.5
        2/21 100=0 no 100=3
        2/29 4.10
        2/30 4.10 no 4.3
        2/39 4.14
        2/42 4.35
        2/46 4.38
        2/47 4.43 no 4.43
        2/58 4.43 no 4.43
        2/60 4.43 no 4.43
        2/61 4.43 no 4.43
        2/79 4.49
        2/83 4.53
        2/84 100=0 no 100=3
        2/85 4.54
        4/0 6.1
        4/1 6.4
        4/2 6.4
        4/4 6.5
        4/5 6.7
        4/11 6.13
        7/1 9.4
        7/2 9.2
        7/5 9.2
        7/6 9.7
        7/7 9.
        7/8 9.2
        7/9 9.9
        7/12 9.11 no 9.11
        7/13 9.12
        8/1 10.2
        8/2 10.2
        8/8 10.7
        8/9 10. no 10.3
        8/10 10.8
        8/11 10. no 10.3
        8/12 10.9
        8/13 10.
        8/14 10.10
        8/15 10.
        8/20 10.12
        8/21 10.13
        8/22 10.
        8/26 10.21 10.20
        8/29 10.24
        8/30 10.25
        8/35 10.14
        8/36 10.
        8/42 10.38
        8/47 10.39
        8/50 10.42
        8/61 10.58
        8/62 10. no 10.3
        8/63 10.59
        8/69 10. no 10.3
        8/71 10.2
        8/72 10.2
        8/76 10. no 10.3
        8/78 10.62
        10/3 12.5
        10/5 12.4
        10/6 100=0
        10/7 100=0
        10/8 100=0
        10/10 100=0
        17/0 19.1
        17/1 19.4 no 19.4
        17/2 19.4 no 19.4
        17/4 19. no 19.3
        17/5 19. no 19.3
        17/6 100=0 no 100=3
        17/7 19.7
        17/10 19.11
        17/11 19.13
        17/13 19.13
        17/14 19.10
        17/15 19.4
        17/16 19.16
        17/17 19.4 no 19.8
        17/18 19.8 no 19.8
        18/0 bare
        20/0 22.1
        20/1 22.3
        20/6 22.5
        20/9 22.9
        21/2 23.2
        22/0 24.2
        23/17 25.16
        23/18 25.16
        23/20 25.17
        23/21 25.17
    """.trimIndent().lines().associate { line ->
        val words = line.split(' ')
        val no = words.indexOf("no").takeIf { it > 0 } ?: words.size
        words.first() to Ways(any = words.drop(1) - "no", no = words.drop(no + 1))
    }

    private class Ways(val any: List<String>, val no: List<String> = emptyList())

    private val UNKNOWN = Ways(listOf("100=1"))
    private val NOTHING = Ways(emptyList())

    /** What no Band 10 would say in [message], or not in this way. [no] when a test asked for a refusal: where nobody knows how one is said, any will do. */
    fun strange(message: ByteArray, no: Boolean): List<String> {
        val read = Message(message)
        val type = read.int(1) ?: 0
        val subtype = read.int(2) ?: 0
        val ways = ways["$type/$subtype"] ?: if (BandCommands.fate(type, subtype) == Fate.REFUSED) UNKNOWN else NOTHING
        if (no && ways.no.isEmpty()) return emptyList()
        val known = if (no) ways.no else ways.any
        val said = way(read)
        val format = BandFormats.read(message)
        return (format.wrong + format.skipped + listOf("$said isn't a way of saying it (${known.joinToString(" or ").ifEmpty { "a Band 10 says nothing" }})").filter { said !in known })
            .map { "$type/$subtype: $it" }
    }

    /** The commands with a way of their own of saying no. */
    val refusing: Set<String> get() = ways.filterValues { it.no.isNotEmpty() }.keys

    /** All that it says, each as `2/1 4.2`, with everything it has a place for and with only what always comes. */
    fun everything(): Map<String, List<ByteArray>> = ways.flatMap { (command, ways) ->
        ways.any.distinct().map { way -> "$command $way" to listOf(true, false).map { all -> message(command, way, all) } }
    }.toMap()

    private fun message(command: String, way: String, all: Boolean): ByteArray {
        val said = Fields().int(1, command.substringBefore('/').toInt()).int(2, command.substringAfter('/').toInt())
        val number = way.takeWhile { it.isDigit() }.toIntOrNull()
        val inside = way.dropWhile { it.isDigit() }.drop(1).toIntOrNull()
        return when {
            number == null -> said
            '=' in way -> said.int(number, inside!!)
            else -> said.message(number, inside?.let { BandFormats.chosen(number, it, all) } ?: Fields())
        }.encode()
    }

    private fun way(message: Message): String = message.fields.filter { it.first > 2 }.joinToString("+") { (field, value) ->
        if (value is ByteArray) "$field." + Message(value).fields.map { it.first }.distinct().joinToString("+") else "$field=$value"
    }.ifEmpty { "bare" }
}
