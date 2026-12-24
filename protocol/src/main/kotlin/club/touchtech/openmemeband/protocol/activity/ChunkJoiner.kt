package club.touchtech.openmemeband.protocol.activity

import java.io.ByteArrayOutputStream

/**
 * Joins the decrypted chunks of one file (`total u16, index u16 (1-based), data`, both LE) and checks the CRC-32 it ends with.
 * Strict about order: anything out of sequence drops what had come. A file of under [minSize] bytes is an error.
 */
internal class ChunkJoiner(private val minSize: Int) {
    sealed interface Result {
        data class Progress(val index: Int, val total: Int) : Result
        class Whole(val bytes: ByteArray) : Result
        data class Error(val reason: String) : Result
    }

    private var total = 0
    private var last = 0
    private var joined = ByteArrayOutputStream()

    fun reset() {
        total = 0
        last = 0
        joined = ByteArrayOutputStream()
    }

    fun feed(chunk: ByteArray): Result {
        if (chunk.size < 4) return Result.Error("chunk of ${chunk.size} bytes").also { reset() }
        val total = Bytes.u16(chunk, 0)
        val index = Bytes.u16(chunk, 2)
        if (index == 1) {
            reset()
            this.total = total
        } else if (this.total == 0 || total != this.total || index != last + 1 || index > total) {
            val why = "chunk $index/$total after $last/${this.total}"
            reset()
            return Result.Error(why)
        }
        if (total == 0 || index > total) return Result.Error("chunk $index/$total").also { reset() }
        last = index
        joined.write(chunk, 4, chunk.size - 4)
        if (index < total) return Result.Progress(index, total)
        val bytes = joined.toByteArray()
        reset()
        if (bytes.size < minSize) return Result.Error("file of ${bytes.size} bytes")
        if (!ActivityFile.checkCrc(bytes)) return Result.Error("bad CRC on ${bytes.size}-byte file")
        return Result.Whole(bytes)
    }
}
