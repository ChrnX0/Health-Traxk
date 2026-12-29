package club.touchtech.openmemeband.protocol.tv

/** The fields of the name in a certificate. Java gives them only as one text, where a slash or a comma in a TV's name can't be told apart. */
internal object SubjectFields {
    const val COMMON_NAME: String = "550403"
    const val QUALIFIER: String = "55042e"
    private const val UTF_16 = 0x1E

    /** Each field's first value, by the bytes of its number in hexadecimal. */
    fun read(name: ByteArray): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (all in pieces(name)) for (set in pieces(all.content)) for (pair in pieces(set.content)) {
            val (field, value) = pieces(pair.content).takeIf { it.size == 2 } ?: continue
            val number = field.content.joinToString("") { "%02x".format(it) }
            if (number !in out) out[number] = value.content.toString(if (value.tag == UTF_16) Charsets.UTF_16BE else Charsets.UTF_8)
        }
        return out
    }

    private class Piece(val tag: Int, val content: ByteArray)

    /** Cuts DER into its outermost pieces; stops at the first that doesn't fit. */
    private fun pieces(der: ByteArray): List<Piece> {
        val out = ArrayList<Piece>()
        var at = 0
        while (at + 2 <= der.size) {
            val tag = der[at++].toInt() and 0xFF
            var length = der[at++].toInt() and 0xFF
            if (length >= 0x80) {
                val bytes = length and 0x7F
                if (bytes !in 1..3 || at + bytes > der.size) return out
                length = 0
                repeat(bytes) { length = (length shl 8) or (der[at++].toInt() and 0xFF) }
            }
            if (length > der.size - at) return out
            out += Piece(tag, der.copyOfRange(at, at + length))
            at += length
        }
        return out
    }
}
