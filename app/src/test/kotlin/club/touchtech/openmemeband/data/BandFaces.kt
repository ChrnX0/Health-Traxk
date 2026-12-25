package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import club.touchtech.openmemeband.protocol.features.DataUpload
import club.touchtech.openmemeband.protocol.features.FaceStyles
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * What a made-up Band 10 does with its [faces]: tells them, puts one on, changes its look, hides it, takes a new one. It was read in the
 * program of firmware 3.2.7 (docs/protocol/spec-watchfaces-apps.md §1). Nobody has seen a real band change a look when told to yet.
 */
class BandFaces(private val band: SimulatedBand) {
    private val faces get() = band.faces

    /** The answer to 4/0. */
    fun list() = Fields().message(1, Fields().apply { faces.filter { !it.hidden }.forEach { message(1, told(it)) } })

    private fun told(face: SimulatedBand.Face) = Fields().text(1, face.id).text(2, face.name).bool(3, face.current).bool(4, face.removable).int(5, if (band.tellsVersions) face.version else 0)
        .bool(6, face.styles.isNotEmpty()).apply {
            if (face.styles.isNotEmpty()) text(9, face.styles[face.style])
            face.slots.forEach { (id, widget) -> message(13, Fields().text(1, id).text(2, widget).apply { if (face.positions > 1) int(3, face.position) }) }
            int(15, face.colour)
        }

    fun wear(id: String?) = faces.forEach { it.current = it.id == id }

    /** One that came with it is only hidden. */
    fun delete(id: String?) {
        faces.firstOrNull { it.id == id }?.let { if (it.builtIn) it.hidden = true else faces -= it }
    }

    /** Takes a 4/11 and gives the code of its answer. */
    fun edit(asked: Message?): Int {
        val face = faces.firstOrNull { it.id == asked?.text(1) } ?: return REFUSED
        // It goes on the wrist before the rest is looked at, and stays there also when that is turned down.
        if (asked!!.int(2) == 1) wear(face.id)
        val style = asked.text(6)
        if (style == null || face.styles.isEmpty()) return REFUSED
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
    val starts = mutableListOf<Int>()

    /** Called with the number of each part that arrives, before it is taken. */
    @Volatile var atPart: (Int) -> Unit = {}

    /**
     * The answer to 22/0. A file that was cut goes on from what is there of it, and can't be had to begin again. Any other file makes
     * it forget that one, and begins with its first byte.
     */
    fun announced(file: Message?): Fields {
        val name = file?.bytes(2) ?: ByteArray(0)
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
        if (type == DataUpload.TYPE_WATCHFACE) install(whole)
    }

    private fun List<ByteArray>.joined() = fold(ByteArray(0)) { all, part -> all + part }

    private fun install(data: ByteArray) {
        val file = checkNotNull(BandFilesFormat.face(data))
        val id = file.id!!
        val old = faces.firstOrNull { it.id == id }
        // One of its own that it had only hidden comes back as it was: of the file it looks at no more than who it is.
        if (old?.builtIn == true && old.version == file.version) {
            old.hidden = false
        } else {
            if (old != null) faces -= old
            faces += SimulatedBand.Face(id, file.name.orEmpty(), current = false, removable = true, styles = FaceStyles.read(data).map { it.name }, version = file.version)
        }
        wear(id)
        band.send(4, 5) { it.message(6, Fields().message(7, Fields().text(1, id).int(2, PUT_ON))) }
    }

    companion object {
        /** Codes of the answers to 4/4 and 4/11. */
        const val DONE = 0
        const val REFUSED = 3
        const val THERE = 5
        const val FULL = 7

        /** How many it takes besides its own. */
        const val ROOM = 9

        /** What 4/5 says of a face that is installed and in use. */
        const val PUT_ON = 3

        /** How much of a file it takes at a time, with the numbers of the part. */
        private const val PART = 4_096

        /** What comes before the file in its first part, and after it in its last. */
        private const val HEAD = 22
        private const val SUM = 4
    }
}
