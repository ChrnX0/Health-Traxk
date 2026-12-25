package club.touchtech.openmemeband.data

/** What comes of a command that a Band 10 is sent. */
enum class Fate {
    /** Its program does something with it. */
    TAKEN,

    /** The band lets it in, and nothing there takes it: nothing happens, and it says nothing. */
    IGNORED,

    /** The band says that it has no such command: status 1. */
    REFUSED,
}

/**
 * The commands of a Band 10, by the program of firmware 3.2.7. It lets in 278, and what is let in isn't always answered:
 * docs/protocol/spec-band-settings-extra.md §11. Only a few were seen on a real one.
 */
object BandCommands {
    private val taken = mapOf(
        2 to "0-6 9 14-15 17-18 21 29-31 39 41 44 46-47 51-53 58-63 67 80 83-85 103",
        4 to "0-2 4 6 10-11",
        5 to "0-22",
        7 to "0-1 5-7 9-12 14-15",
        8 to "0-5 8-15 20-22 26 29-30 35-36 38-43 45-46 48-49 51-52 61-64 66-69 71-78 83",
        10 to "0-2 4-10",
        11 to "4",
        12 to "1",
        13 to "0-1 4 6-7",
        14 to "0",
        17 to "0-6 10-20",
        18 to "1 3-11 13",
        20 to "0-1 3-4 7-8",
        21 to "3",
        23 to "1 10 12 19 22",
    ).mapValues { (_, list) -> numbers(list) }

    private val ignored = mapOf(
        2 to "7-8 16 19-20 22-28 32-38 40 42-43 45 48-50 54-57 64 78",
        4 to "3",
        7 to "3-4",
        8 to "16-19 27 37 44 65",
        9 to "1-3 5-6 9",
        11 to "0-3",
        12 to "0",
        13 to "2-3 8 10-11",
        16 to "2",
        17 to "8-9",
        18 to "15-22",
        19 to "0-2",
        20 to "5 11 13 15 17",
        21 to "0-1 4-7",
        23 to "3-4 6 8 13 16",
    ).mapValues { (_, list) -> numbers(list) }

    /** The login and the uploads: services of their own take them, and they aren't in that list. */
    private val elsewhere = setOf(1, 22)

    fun fate(type: Int, subtype: Int): Fate = when {
        type in elsewhere || subtype in taken[type].orEmpty() -> Fate.TAKEN
        subtype in ignored[type].orEmpty() -> Fate.IGNORED
        else -> Fate.REFUSED
    }

    private fun numbers(list: String): Set<Int> =
        list.split(' ').flatMapTo(mutableSetOf()) { part -> part.split('-').map(String::toInt).let { it.first()..it.last() } }
}
