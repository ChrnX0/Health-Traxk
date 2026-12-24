package club.touchtech.openmemeband.data

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Makes face files as their authors do, with several looks in each (docs/protocol/spec-face-rpk-formats.md §1). They only have what is read of them: nothing to draw a clock with. */
object FaceFiles {
    /** A look called [name], whose picture is all of one [colour] (ARGB), or that has none. [colours] is how many it can be painted with. */
    class Look(val name: String, val colour: Int?, val colours: Int = 0)

    fun make(id: String, name: String, vararg looks: Look, version: Int = 3): ByteArray {
        // Each look has a second record, for the screen that is always on.
        val sizes = looks.flatMap { look -> List(2) { RECORD + NAME_BLOCK + 4 * look.colours } }
        var next = HEADER + sizes.sum()
        val places = looks.map { look -> if (look.colour == null) 0 else next.also { next += PICTURE } }
        val out = ByteArrayOutputStream()
        out.write(
            part(HEADER) {
                putInt(0, 0x1234A55A)
                putInt(4, version)
                putInt(0x10, 0x800)
                putInt(0x1C, sizes.size)
                putShort(0x1E, 14)
                putInt(0x20, places.firstOrNull { it != 0 } ?: 0)
                text(0x28, id)
                text(0x68, name)
            },
        )
        looks.forEachIndexed { i, look ->
            for (alwaysOn in 0..1) {
                out.write(
                    part(RECORD + NAME_BLOCK + 4 * look.colours) {
                        putInt(0, 0x80000000.toInt())
                        putInt(4, if (alwaysOn == 0) places[i] else 0)
                        text(RECORD, look.name)
                        putInt(RECORD + 0x44, alwaysOn or (look.colours shl 2))
                    },
                )
            }
        }
        looks.mapNotNull { it.colour }.forEach { colour ->
            out.write(
                part(PICTURE) {
                    putShort(4, WIDTH.toShort())
                    putShort(6, HEIGHT.toShort())
                    putInt(8, WIDTH * HEIGHT * 4)
                    // Blue comes first.
                    repeat(WIDTH * HEIGHT) { putInt(12 + 4 * it, colour) }
                },
            )
        }
        return out.toByteArray()
    }

    private fun part(size: Int, fill: ByteBuffer.() -> Unit) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()

    private fun ByteBuffer.text(at: Int, text: String) = text.toByteArray().forEachIndexed { i, b -> put(at + i, b) }

    private const val HEADER = 0xA8
    private const val RECORD = 0x58
    private const val NAME_BLOCK = 0x48
    private const val WIDTH = 53
    private const val HEIGHT = 130
    private const val PICTURE = 12 + WIDTH * HEIGHT * 4
}
