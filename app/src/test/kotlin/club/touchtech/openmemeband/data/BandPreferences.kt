package club.touchtech.openmemeband.data

/** What a Band 10 does with the settings that aren't about its sensors ([BandMonitors]), by the program of firmware 3.2.7. */
object BandPreferences {
    /** Its apps, in their order. Every one of them may go in the folder of the rarely used, and the settings can't be hidden. */
    val APPS: ByteArray = Fields().apply {
        listOf("Treino", "Sono", "Clima", "Ajustes").forEachIndexed { i, name ->
            message(1, Fields().text(1, "app$i").text(2, name).bool(3, false).bool(4, name == "Ajustes").bool(5, true).bool(6, false))
        }
    }.encode()

    /** Its Camera, as a Band 10 lists it: the code of an app is the name of its package. */
    const val CAMERA = "com.xiaomi.miwear.remote_camera"

    /** The same apps and its Camera after them, which someone may have [hidden] or put in the folder of the [rare]ly used. */
    fun withCamera(rare: Boolean = false, hidden: Boolean = false): ByteArray =
        APPS + Fields().message(1, Fields().text(1, CAMERA).text(2, "Câmera").bool(3, hidden).bool(4, false).bool(5, true).bool(6, rare)).encode()

    /** The order of the apps is taken whole or not at all: no to another number of apps than it has, and to one that it doesn't know. */
    val apps = BandMonitors.Ways(
        take = { has, asked ->
            val fits = codes(asked).let { it.toSet() == codes(has).toSet() && it.size == codes(has).size }
            BandMonitors.Kept(fits, again(1, if (fits) asked else has))
        },
        tell = { again(1, it) },
    )

    /** All that it can count, and it shows every one. */
    val WORKOUTS: ByteArray = Fields().apply { BandTraining.SPORTS.forEach { message(1, Fields().int(1, it).bool(2, true)) } }.encode()

    /** The goals on its screen: steps, calories, moving (3) and standing (4). It shows three. */
    val GOALS: ByteArray = Fields().apply { listOf(1, 2, 3).forEach { message(1, Fields().int(1, it)) } }.encode()

    /** It has whatever set it was sent, and always tells that it can show all four. */
    val goalsShown = BandMonitors.Ways(
        take = { _, asked -> BandMonitors.Kept(true, again(1, asked)) },
        tell = { has -> again(1, has) + Fields().apply { listOf(1, 2, 3, 4).forEach { message(2, Fields().int(1, it)) } }.encode() },
    )

    /** The lock for when it leaves the wrist, off, with the PIN that someone made up. */
    val LOCK: ByteArray = Fields().int(1, 1).text(2, PIN).int(3, 0).encode()

    /** The app is never to show it, nor to write it anywhere. */
    const val PIN = "482713"

    /** Only whether it locks comes from the phone; the PIN is its own. What it does when told to lock without having one wasn't read. */
    val lock = BandMonitors.Ways(
        take = { has, asked -> BandMonitors.Kept(true, Fields().int(1, asked.int(1) ?: 1).text(2, has.text(2).orEmpty()).int(3, 0).encode()) },
        tell = { Fields().int(1, it.int(1) ?: 1).text(2, it.text(2).orEmpty()).int(3, 0).encode() },
    )

    private fun codes(menu: Message) = menu.all(1).map { Message(it).text(1) }

    /** The messages in [field] of [list], and nothing else. */
    private fun again(field: Int, list: Message) = Fields().apply { list.all(field).forEach { bytes(field, it) } }.encode()
}
