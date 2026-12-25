package club.touchtech.openmemeband.backup

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * What [file] held when it was last written to the end; null when there is none. Android writes settings over by putting the old file aside as
 * ".bak", and deletes that one only once the new one is complete. While both are there it goes by the old one itself, and so does this: the new
 * one could still be empty, or cut in the middle.
 */
internal fun readWhole(file: File): ByteArray? {
    val aside = File("${file.path}.bak")
    repeat(TRIES) {
        aside.bytes()?.let { return it }
        val read = file.bytes()
        // It may have been written over since. Then the old one is aside again, or there is more in the new one than was read.
        if (file.length() == (read?.size ?: 0).toLong() && file.exists() == (read != null) && !aside.exists()) return read
    }
    throw IOException("${file.name} is written over all the time")
}

private fun File.bytes(): ByteArray? = try { readBytes() } catch (_: FileNotFoundException) { null }

private const val TRIES = 100
