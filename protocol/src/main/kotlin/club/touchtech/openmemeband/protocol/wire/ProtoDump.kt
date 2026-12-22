package club.touchtech.openmemeband.protocol.wire

/**
 * Renders protobuf bytes we have no schema for as an indented field tree, for debugging:
 *
 * ```
 * 1: 10
 * 2: 3
 * 12 {
 *   1: "Asia/Kolkata"
 *   2: 0x00ff
 * }
 * ```
 * Length-delimited fields are shown as a nested message if they parse as one, as a string if they
 * are printable UTF-8, and as hex otherwise. Output never fails: bad input is shown as hex.
 */
public object ProtoDump {

    /**
     * With [redact], strings and raw bytes are replaced by their length and numbers above
     * [REDACT_ABOVE] by their kind, so the tree can go in a shared log without leaking names,
     * passwords or health values. Structure, field numbers and small codes stay.
     */
    public fun describe(bytes: ByteArray, maxDepth: Int = 8, redact: Boolean = false): String =
        buildString { render(bytes, 0, maxDepth, redact) }.trimEnd()

    private fun StringBuilder.render(bytes: ByteArray, depth: Int, maxDepth: Int, redact: Boolean) {
        val fields = parseOrNull(bytes)
        if (fields == null) {
            line(depth, if (redact) "<${bytes.size} bytes>" else "<${hex(bytes)}>")
            return
        }
        for ((field, value) in fields) {
            when (value) {
                is Long -> line(depth, if (redact && value !in 0..REDACT_ABOVE) "$field: <number>" else "$field: $value")
                is Fixed -> line(depth, if (redact) "$field: <fixed${value.bytes.size * 8}>" else "$field: 0x${hex(value.bytes)} (fixed${value.bytes.size * 8})")
                is ByteArray -> {
                    val text = printable(value)
                    val nested = if (depth < maxDepth && value.isNotEmpty()) parseOrNull(value) else null
                    when {
                        // Prefer text when it reads as text; short strings can accidentally parse as messages.
                        text != null && (nested == null || looksLikeWords(text)) ->
                            line(depth, if (redact) "$field: <text, ${value.size} bytes>" else "$field: \"$text\"")
                        nested != null -> {
                            line(depth, "$field {")
                            render(value, depth + 1, maxDepth, redact)
                            line(depth, "}")
                        }
                        value.isEmpty() -> line(depth, "$field: \"\"")
                        redact -> line(depth, "$field: <${value.size} bytes>")
                        else -> line(depth, "$field: 0x${hex(value)}")
                    }
                }
            }
        }
    }

    /** Redacted dumps keep numbers up to this (flags, enums, small codes). */
    private const val REDACT_ABOVE = 15L

    private class Fixed(val bytes: ByteArray)

    /** Field list in wire order, or null if [bytes] is not a well-formed message. */
    private fun parseOrNull(bytes: ByteArray): List<Pair<Int, Any>>? {
        val fields = try {
            wireFields(bytes)
        } catch (_: ProtoException) {
            return null
        }
        if (fields.any { it.number !in 1..MAX_FIELD }) return null
        return fields.map { f ->
            f.number to when (f.wire) {
                WIRE_VARINT -> f.varint
                WIRE_LENGTH -> f.value()
                else -> Fixed(f.value())
            }
        }
    }

    private fun printable(bytes: ByteArray): String? {
        val s = runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString() }.getOrNull()
            ?: return null
        return s.takeIf { it.all { c -> !c.isISOControl() || c == '\n' || c == '\t' } }
    }

    private fun looksLikeWords(s: String) = s.any { it.isLetterOrDigit() } && s.count { it.isLetterOrDigit() || it in " _-./:" } * 10 >= s.length * 8

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun StringBuilder.line(depth: Int, text: String) {
        repeat(depth) { append("  ") }
        append(text).append('\n')
    }

    /** Protobuf allows up to 2^29-1; real messages here stay far below this, so it filters out noise. */
    private const val MAX_FIELD = 10_000
}
