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

    private var parts = arrayOfNulls<ByteArray>(0)

    /** The answer to 22/0: it takes any file, from its first byte. */
    fun announced(file: Message?): Fields {
        parts = arrayOfNulls(0)
        return Fields().message(2, Fields().bytes(1, file?.bytes(2) ?: ByteArray(0)).int(2, 0).int(4, 0).int(5, PART))
    }

    /** One part of the file that was announced. With the last it tells what became of the face, which it has put on by itself. */
    fun part(bytes: ByteArray) {
        val head = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = head.getShort().toInt()
        if (parts.size != count) parts = arrayOfNulls(count)
        parts[head.getShort() - 1] = bytes.drop(4).toByteArray()
        if (parts.any { it == null }) return
        val whole = parts.fold(ByteArray(0)) { all, part -> all + part!! }
        parts = arrayOfNulls(0)
        val sum = ByteBuffer.wrap(whole).order(ByteOrder.LITTLE_ENDIAN).getInt(whole.size - 4)
        check(sum == CRC32().apply { update(whole, 0, whole.size - 4) }.value.toInt()) { "the file arrived with a wrong sum" }
        if (whole[1].toInt() == DataUpload.TYPE_WATCHFACE) install(whole.copyOfRange(22, whole.size - 4))
    }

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

        /** How much of a file it takes at a time. */
        private const val PART = 4_096
    }
}
