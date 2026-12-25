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
 * [tones] are what it looks like where there is no picture of it: the background as 0xRRGGBB, then what stands out.
 */
public data class FaceStyle(val name: String, val preview: Int = 0, val colours: List<Int> = emptyList(), val tones: List<Int> = emptyList()) {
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
    public fun builtIn(id: String): List<FaceStyle> = BUILT_IN[id].orEmpty().mapIndexed { i, tones -> FaceStyle("样式${i + 1}", tones = tones) }

    /** What [face] looks like now, as [FaceStyle.tones], when it's one that comes with the band. */
    public fun tones(face: WatchFace): List<Int> {
        val all = builtIn(face.id)
        return (all.firstOrNull { it.name == face.look.style } ?: all.singleOrNull())?.tones.orEmpty()
    }

    /**
     * Whether a face came with the band. To delete one only hides it there, and it comes back when a face with its id and its version is
     * installed (docs/protocol/spec-watchfaces-apps.md §1.4).
     */
    public fun isBuiltIn(id: String): Boolean = id in BUILT_IN

    /**
     * Whether [face], from the band's list, is the one that came with it. A face installed under the same id takes its place there, and only
     * the names of its styles tell it from the first.
     */
    public fun isOriginal(face: WatchFace): Boolean =
        isBuiltIn(face.id) && face.version == version(face.id) && face.look.editable == editable(face.id) && builtIn(face.id).any { it.name == face.look.style }

    /**
     * The faces that came with the band and that [shown], its list, doesn't have, each as it was at first: with the version that it's asked
     * back by, and no name. None for another [firmware] than the one whose faces are known here, nor when it shows none of them: such a band may
     * have come with others.
     */
    public fun missing(shown: List<WatchFace>, firmware: String?): List<WatchFace> {
        if (firmware != FIRMWARE || shown.none(::isOriginal)) return emptyList()
        return (BUILT_IN.keys - shown.map { it.id }.toSet()).map { id ->
            WatchFace(id, name = "", current = false, canRemove = true, FaceLook(editable(id), builtIn(id).first().name), version(id))
        }
    }

    /** The band hides this one by itself each time it starts, unless it's of the edition that comes with it on the wrist. */
    public fun hidesItself(id: String): Boolean = id == OF_AN_EDITION

    private fun version(id: String) = if (id == OF_AN_EDITION) 0x10001 else 0x10000

    private fun editable(id: String) = id != OF_AN_EDITION

    private fun name(d: ByteArray, at: Int): String {
        val end = (at until at + NAME_MAX).firstOrNull { d[it] == 0.toByte() } ?: (at + NAME_MAX)
        return String(d, at, end - at, Charsets.UTF_8)
    }

    private fun byte(d: ByteArray, at: Int): Int = d[at].toInt() and 0xFF

    private fun le32(d: ByteArray, at: Int): Int = byte(d, at) or (byte(d, at + 1) shl 8) or (byte(d, at + 2) shl 16) or (byte(d, at + 3) shl 24)

    /** Face id → its styles in firmware 3.2.7, each by its [FaceStyle.tones]. They were measured in the pictures that the band has of them. */
    private val BUILT_IN = mapOf(
        "120917353403" to listOf(rgb(0x4C852A, 0xD6E56A), rgb(0x000000, 0xFBD84A, 0xB3DD3D), rgb(0x000000, 0xE2E2E2, 0xC9E866)),
        "120917353507" to listOf(
            rgb(0xEAE9E9, 0xAFAEAD, 0x282828),
            rgb(0xFBF6FC, 0xD7C0DB, 0xB87FC1),
            rgb(0xF1EFE8, 0xCFBEA8, 0xB08F6C),
            rgb(0xE6E5E5, 0x040404),
            rgb(0xE3E3E3, 0x878581),
        ),
        "120917353510" to listOf(
            rgb(0x000000, 0x79A8F2, 0xFE7A39),
            rgb(0x000000, 0x8F96E4, 0xE2E8A7),
            rgb(0x000000, 0x999DDA, 0xD6A3A1),
            rgb(0xC794D5, 0x593162),
            rgb(0xF37A77, 0xAD0C04),
            rgb(0x000000, 0xCDDE73, 0xFF8D23),
        ),
        "120917355454" to listOf(rgb(0xEFD8F4, 0xCCE9F5, 0xDEFADB)),
        // The dial of the last four is that of the first four, turned to lie on its side.
        "120917355543" to List(2) { listOf(rgb(0x173E1F, 0x2A764E), rgb(0x2B1D2C, 0xA56655), rgb(0x1D1D1D, 0x8A8A8A), rgb(0xABABAB, 0xE3E3E3)) }.flatten(),
        "120917355544" to listOf(rgb(0xD5D5D5), rgb(0x2B2B2B)),
        "120917355545" to listOf(rgb(0xE5D6C2, 0xA57F63), rgb(0xD9DEE4, 0x8FB0D8), rgb(0xD1D1D1, 0x7E7D7E), rgb(0xDDE1D9, 0xADB99D)),
        "120917355829" to listOf(rgb(0x9C8F86), rgb(0x282828)),
        OF_AN_EDITION to listOf(rgb(0x000000, 0x5A4A40)),
    )

    private fun rgb(vararg tones: Int): List<Int> = tones.toList()

    /** Whose faces [BUILT_IN] has. */
    private const val FIRMWARE = "3.2.7"

    /** The face of an edition of the band that has it on from the start. */
    private const val OF_AN_EDITION = "120917367690"

    private const val HEADER = 0xA8
    private const val NAME_BLOCK = 0x48
    private const val NAME_MAX = 0x40

    /** The top four bits of a record that has its name after it. */
    private const val NAMED = 8
    private const val NORMAL = 0
}
