package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import club.touchtech.openmemeband.protocol.features.DataUpload
import club.touchtech.openmemeband.protocol.features.FaceFile
import club.touchtech.openmemeband.protocol.features.FaceStyles
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.CRC32
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What a made-up Band 10 does with its [faces]: tells them, puts one on, changes its look, hides it, takes a new one. It was read in the
 * program of firmware 3.2.7 (docs/protocol/spec-watchfaces-apps.md §1). Nobody has seen a real band change a look when told to yet.
 */
class BandFaces(private val band: SimulatedBand) {
    private val faces get() = band.faces

    /** The answer to 4/0. */
    fun list() = Fields().message(1, Fields().apply { faces.filter { !it.hidden }.forEach { message(1, told(it)) } })

    private fun told(face: SimulatedBand.Face) = Fields().text(1, face.id).text(2, face.name).bool(3, face.current).bool(4, face.removable).int(5, if (band.tellsVersions) face.version else 0)
        .bool(6, face.editable).apply {
            if (face.styles.isNotEmpty()) text(9, face.styles[face.style])
            face.slots.forEach { (id, widget) -> message(13, Fields().text(1, id).text(2, widget).apply { if (face.positions > 1) int(3, face.position) }) }
            int(15, face.colour)
        }

    fun wear(id: String?) = faces.forEach { it.current = it.id == id }

    /** Those that came with it and that a file with the same id took the place of. */
    private val replaced = mutableListOf<SimulatedBand.Face>()

    /** One that came with it is only hidden, also when another was in its place. */
    fun delete(id: String?) {
        val face = faces.firstOrNull { it.id == id } ?: return
        if (!face.builtIn) {
            faces -= face
            faces += replaced.filter { it.id == id }
            replaced.removeAll { it.id == id }
        }
        faces.filter { it.id == id }.forEach { it.hidden = true }
    }

    /** Takes a 4/11 and gives the code of its answer. */
    fun edit(asked: Message?): Int {
        val face = faces.firstOrNull { it.id == asked?.text(1) } ?: return REFUSED
        // It goes on the wrist before the rest is looked at, and stays there also when that is turned down.
        if (asked!!.int(2) == 1) wear(face.id)
        val style = asked.text(6)
        if (style == null || !face.editable) return REFUSED
        val slots = asked.all(12).map(::Message)
        val position = slots.firstNotNullOfOrNull { it.int(3) } ?: 0
        if (position >= face.positions) return REFUSED
        // A style that it doesn't have is its first one, and it says yes all the same.
        face.style = face.styles.indexOf(style).coerceAtLeast(0)
        face.position = position
        face.colour = asked.int(14) ?: 0
        slots.forEach { slot -> face.slots.computeIfPresent(slot.text(1).orEmpty()) { _, _ -> slot.text(2) } }
        return DONE
    }

    /** Takes a 4/4 and gives the code of its answer. */
    fun prepare(asked: Message?): Int {
        val there = faces.firstOrNull { it.id == asked?.text(1) }
        return when {
            there != null && !there.hidden && (asked?.int(3) ?: 0) <= there.version -> THERE
            there?.builtIn == true -> DONE
            faces.count { !it.builtIn } >= ROOM -> FULL
            else -> DONE
        }
    }

    /** The file that is on its way: the sum that names it, what is already kept of it, and the parts that came since it was announced. */
    private var named = ByteArray(0)
    private var kept = ByteArray(0)
    private var parts = emptyList<ByteArray>()

    /** From which byte each file was asked for, in the order that they were announced. */
    val starts = CopyOnWriteArrayList<Int>()

    /** Called with the number of each part that arrives, before it is taken. */
    @Volatile var atPart: (Int) -> Unit = {}

    /** What it has against any file, as it says in 22/0: 1 is busy, 2 busy with this very one, 3 without room, 4 low on battery, 5 the rest. */
    @Volatile var against = 0

    /**
     * The answer to 22/0. A file that was cut goes on from what is there of it, and can't be had to begin again. Any other file makes
     * it forget that one, and begins with its first byte.
     */
    fun announced(file: Message?): Fields {
        val name = file?.bytes(2) ?: ByteArray(0)
        if (against != 0) return Fields().message(2, Fields().bytes(1, name).int(2, against))
        kept = if (name.contentEquals(named)) kept + parts.joined().drop(HEAD) else ByteArray(0)
        named = name
        parts = emptyList()
        starts += kept.size
        return Fields().message(2, Fields().bytes(1, name).int(2, 0).int(4, kept.size).int(5, PART))
    }

    /** One part of the file that was announced. With the last it tells what became of the face, which it has put on by itself. */
    fun part(bytes: ByteArray) {
        val head = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = head.getShort().toInt()
        val number = head.getShort().toInt()
        atPart(number)
        check(number == parts.size + 1) { "part $number came after part ${parts.size}" }
        parts += bytes.copyOfRange(4, bytes.size)
        if (number < count) return
        // It only puts the sum together from two parts when the file began with its first byte.
        check(kept.isEmpty() || parts.last().size >= SUM) { "the sum of a file that went on from byte ${kept.size} came in two parts" }
        val came = parts.joined()
        val type = came[1].toInt()
        check(ByteBuffer.wrap(came).order(ByteOrder.LITTLE_ENDIAN).getInt(came.size - SUM) == CRC32().apply { update(came, 0, came.size - SUM) }.value.toInt()) { "the file arrived with a wrong sum" }
        val whole = kept + came.copyOfRange(HEAD, came.size - SUM)
        check(DataUpload.md5(whole).contentEquals(named)) { "what arrived isn't the file that was announced" }
        named = ByteArray(0)
        parts = emptyList()
        when (type) {
            DataUpload.TYPE_WATCHFACE -> install(whole)
            DataUpload.TYPE_APP -> band.miniApps.install(whole)
        }
    }

    private fun List<ByteArray>.joined() = fold(ByteArray(0)) { all, part -> all + part }

    /** Whether it keeps a face that arrived whole. What it says of it is [word] in any case. */
    @Volatile var keeps = true

    /** What it says of a face that arrived whole, in 4/5, or null when it says nothing. */
    @Volatile var word: Int? = PUT_ON

    /** From the last piece of a face until the band is done with it, and says so. Nobody has timed a real one. */
    @Volatile var installMs = 0L

    /** From its yes to another face, or its word about a new one, until its list shows that. Nobody has timed a real one. */
    @Volatile var lagMs = 0L

    /** Brings about what it said yes to. */
    internal fun soon(change: () -> Unit) = after(lagMs, change)

    private fun after(ms: Long, change: () -> Unit) {
        if (ms == 0L) return change()
        BandMiniApps.clock.launch {
            delay(ms)
            change()
        }
    }

    private fun install(data: ByteArray) {
        val file = checkNotNull(BandFilesFormat.face(data))
        val id = file.id!!
        after(installMs) {
            if (keeps) soon { put(id, file, data) }
            word?.let { code -> band.send(4, 5) { it.message(6, Fields().message(7, Fields().text(1, id).int(2, code))) } }
        }
    }

    private fun put(id: String, file: FaceFile, data: ByteArray) {
        val old = faces.firstOrNull { it.id == id }
        // One of its own that it had only hidden comes back as it was: of the file it looks at no more than who it is.
        if (old?.builtIn == true && old.version == file.version) {
            old.hidden = false
        } else {
            if (old != null) faces -= old
            if (old?.builtIn == true) replaced += old
            faces += SimulatedBand.Face(
                id, file.name.orEmpty(), current = false, removable = true, styles = FaceStyles.read(data).map { it.name }, version = file.version,
                editable = data[FLAGS].toInt() and EDITABLE != 0,
            )
        }
        wear(id)
    }

    companion object {
        /** Codes of the answers to 4/4 and 4/11. */
        const val DONE = 0
        const val REFUSED = 3
        const val THERE = 5
        const val FULL = 7

        /** How many it takes besides its own. */
        const val ROOM = 9

        /** What 4/5 says of a face that is installed and in use, and of one that the band couldn't install. */
        const val PUT_ON = 3
        const val FAILED = 1

        /** How much of a file it takes at a time, with the numbers of the part. */
        private const val PART = 4_096

        /** Where a face file says whether its look can be chosen, and which bit does. */
        private const val FLAGS = 0x1E
        private const val EDITABLE = 2

        /** What comes before the file in its first part, and after it in its last. */
        private const val HEAD = 22
        private const val SUM = 4

        /**
         * A face that the band comes with. Its name is Chinese, and [name] is left out for one that has a table of names by language: only the
         * Chinese one is filled in there, and what a band in another language tells of it was not read.
         */
        fun own(id: String, name: String, styles: Int, version: Int = 0x10000, editable: Boolean = true) =
            SimulatedBand.Face(id, name, current = false, removable = true, styles = List(styles) { "样式${it + 1}" }, version = version, builtIn = true, editable = editable)

        /** All that firmware 3.2.7 has. The last is hidden by the band itself, unless it is of the edition that comes with it. */
        fun ofFirmware327() = listOf(
            own("120917353507", "瓷影", 5),
            own("120917353403", "", 3),
            own("120917353510", "", 6),
            own("120917355454", "", 1),
            own("120917355543", "铭刻", 8),
            own("120917355544", "白桦", 2),
            own("120917355545", "编绒", 4),
            own("120917355829", "皮革", 2),
            own("120917367690", "璀璨", 1, version = 0x10001, editable = false).also { it.hidden = true },
        )
    }
}
