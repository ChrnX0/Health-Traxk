package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * The record a band keeps of its own use: when its screen came on and why, when it was put on and taken off,
 * its charges. 2/80 asks for it. It arrives as text files on the bulk channel, not as a command answer, and the
 * band deletes each one as soon as the phone has it. The layout was read in the program of firmware 3.2.7 and in
 * the official app, and hasn't been seen on a band; see docs/protocol/spec-usage-record.md.
 */
public object UsageRecord {
    /** 2/80, System.50 `{1: 2}`: the statistics. Any other value asks for a log. */
    public fun request(): ByteArray = ProtoWriter()
        .uint(1, Alerts.TYPE_SYSTEM)
        .uint(2, SUB_REQUEST)
        .message(Alerts.F_COMMAND_SYSTEM, ProtoWriter().message(F_WHICH, ProtoWriter().uint(1, STATISTICS)))
        .toByteArray()

    /** For the segments of these files. */
    public fun assembler(): BulkFileAssembler = BulkFileAssembler(KIND, MAX_BYTES)

    /**
     * One line, as the band wrote it: what [type] of thing, which one ([code], a number or the name of an app), when it
     * began in Unix seconds, how long it lasted, and whatever [rest] it says after that.
     */
    public data class Line(val type: Int, val code: String, val at: Long, val seconds: Long, val rest: String)

    /** What a file says. [unread] shows how the first lines that weren't understood look, every digit as a 9; [skipped] counts them all. */
    public class Contents(public val lines: List<Line>, public val unread: List<String>, public val skipped: Int)

    public fun read(content: ByteArray): Contents {
        // Every line of the band ends in a line break: what follows the last one was cut.
        val texts = content.decodeToString().substringBeforeLast('\n', "").split('\n').map { it.trimEnd('\r') }
        val lines = ArrayList<Line>()
        val unread = LinkedHashSet<String>()
        var skipped = 0
        for (text in texts) {
            // Headers with the firmware and the time come again at the start of each block.
            if (text.isEmpty() || HEADERS.any(text::startsWith)) continue
            val line = line(text)
            if (line != null) {
                lines += line
            } else {
                skipped++
                if (unread.size < SHOWN) unread += text.take(SHOWN_LENGTH).replace(DIGIT, "9")
            }
        }
        return Contents(lines, unread.toList(), skipped)
    }

    private fun line(text: String): Line? {
        val parts = text.split(',', limit = 5)
        if (parts.size < 4) return null
        val type = parts[0].toIntOrNull() ?: return null
        val at = parts[2].toLongOrNull() ?: return null
        val seconds = parts[3].toLongOrNull() ?: return null
        // A band that lost the time before the phone gave it back dates what it notes years too early.
        if (at < EARLIEST || seconds < 0) return null
        return Line(type, parts[1], at, seconds, parts.getOrElse(4) { "" })
    }

    private const val SUB_REQUEST = 80
    private const val F_WHICH = 50
    private const val STATISTICS = 2
    private const val KIND = 0x83.toByte()

    /** The band keeps at most 128 KB of them. */
    private const val MAX_BYTES = 1024 * 1024
    private const val EARLIEST = 1_640_995_200L // 2022-01-01
    private const val SHOWN = 5
    private const val SHOWN_LENGTH = 80
    private val DIGIT = Regex("[0-9]")
    private val HEADERS = listOf("system_version:", "23034_event_data_")
}
