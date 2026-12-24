package club.touchtech.openmemeband.protocol.features

/** A place of a face that shows something of the person's choice: which [widget] is in it, and in which [position] the group is. */
public data class FaceSlot(val id: String, val widget: String, val position: Int?)

/** What is chosen on a face now (4/0). [Watchfaces.setStyle] sends it back, because an edit without it undoes it. */
public data class FaceLook(
    /** The band lets this face be customised. */
    val editable: Boolean = false,
    /** The name of the style in use, the same as [FaceStyle.name]. */
    val style: String? = null,
    val slots: List<FaceSlot> = emptyList(),
    /** Which of the style's colours is in use. Null when the band names none. */
    val colour: Int? = null,
)

/**
 * One of the looks inside a face. The band finds it by [name], letter by letter. [preview] is where its
 * picture starts in the file, for [FacePreview.decodeBlock], or 0. [colours] are the ones it can be painted with.
 */
public data class FaceStyle(val name: String, val preview: Int = 0, val colours: List<Int> = emptyList()) {
    /** The name its author gave it, or null when it's only a number, as in the faces the band comes with. */
    val ownName: String? get() = name.trim().takeIf { it.isNotEmpty() && !NUMBERED.matches(it) }

    private companion object {
        val NUMBERED = Regex("(样式|Style) ?\\d+")
    }
}

/** The styles of a face (docs/protocol/spec-face-rpk-formats.md §1.6). */
public object FaceStyles {
    /**
     * The styles in a face file, in the order of the band, without the always-on ones. Empty when the
     * file names none or doesn't add up. Never throws.
     */
    public fun read(face: ByteArray): List<FaceStyle> = runCatching {
        if (face[0] != 0x5A.toByte() || face[1] != 0xA5.toByte()) return emptyList()
        val record = when (le32(face, 0x10)) {
            0x800 -> 0x58
            0x900, 0x903 -> 0x68
            else -> return emptyList()
        }
        val table = byte(face, 0x1D).takeIf { it != 0 } ?: byte(face, 0x18)
        var at = HEADER + 4 * table
        val found = ArrayList<FaceStyle>()
        repeat(byte(face, 0x1C)) {
            val named = byte(face, at + 3) shr 4 == NAMED
            val preview = le32(face, at + 4)
            at += record
            if (!named) return@repeat
            val bits = byte(face, at + 0x44) or (byte(face, at + 0x45) shl 8)
            val colours = List((bits shr 2) and 0xFF) { le32(face, at + NAME_BLOCK + 4 * it) }
            if (bits and 3 == NORMAL) found += FaceStyle(name(face, at), preview, colours)
            at += NAME_BLOCK + 4 * colours.size
        }
        // The band takes the first style with the name it's asked for.
        if (at > face.size) emptyList() else found.distinctBy { it.name }
    }.getOrDefault(emptyList())

    /** The styles of a face that comes with the band, which has no file to read them from. Empty for any other face. */
    public fun builtIn(id: String): List<FaceStyle> = List(BUILT_IN[id] ?: 0) { FaceStyle("样式${it + 1}") }

    /**
     * Whether a face came with the band. To delete one only hides it there, and nothing that a phone sends shows it again
     * (docs/protocol/spec-watchfaces-apps.md §1.4).
     */
    public fun isBuiltIn(id: String): Boolean = id in BUILT_IN

    private fun name(d: ByteArray, at: Int): String {
        val end = (at until at + NAME_MAX).firstOrNull { d[it] == 0.toByte() } ?: (at + NAME_MAX)
        return String(d, at, end - at, Charsets.UTF_8)
    }

    private fun byte(d: ByteArray, at: Int): Int = d[at].toInt() and 0xFF

    private fun le32(d: ByteArray, at: Int): Int = byte(d, at) or (byte(d, at + 1) shl 8) or (byte(d, at + 2) shl 16) or (byte(d, at + 3) shl 24)

    /** Face id → how many styles it has, in firmware 3.2.7. */
    private val BUILT_IN = mapOf(
        "120917353403" to 3,
        "120917353507" to 5,
        "120917353510" to 6,
        "120917355454" to 1,
        "120917355543" to 8,
        "120917355544" to 2,
        "120917355545" to 4,
        "120917355829" to 2,
        "120917367690" to 1,
    )

    private const val HEADER = 0xA8
    private const val NAME_BLOCK = 0x48
    private const val NAME_MAX = 0x40

    /** The top four bits of a record that has its name after it. */
    private const val NAMED = 8
    private const val NORMAL = 0
}
