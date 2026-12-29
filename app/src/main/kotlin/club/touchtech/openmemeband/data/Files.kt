package club.touchtech.openmemeband.data

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files

/** This file, with the folders it goes in. Unlike [File.mkdirs] it says why they can't be made, which on a full phone is for lack of room. */
internal fun File.withFolder(): File = apply { Files.createDirectories(parentFile!!.toPath()) }

/** This file, filled by [write]. One that couldn't be finished goes: cut short it is of no use, and it holds the last of the room. */
internal inline fun File.orNothing(write: (File) -> Unit): File {
    var done = false
    try {
        write(this)
        done = true
    } finally {
        if (!done) delete()
    }
    return this
}

/**
 * Fills this file by [draw], which says whether it could. Android's own code for pictures and PDFs keeps to itself that the phone is full, and a
 * picture cut short passed for a whole one: what the file threw is noted on the way, and thrown in the end.
 */
internal fun File.drawn(draw: (OutputStream) -> Boolean) {
    var failure: IOException? = null
    outputStream().buffered().use { file ->
        val done = draw(object : OutputStream() {
            override fun write(byte: Int) = noting { file.write(byte) }
            override fun write(bytes: ByteArray, offset: Int, length: Int) = noting { file.write(bytes, offset, length) }

            private inline fun noting(write: () -> Unit) = try {
                write()
            } catch (error: IOException) {
                failure = failure ?: error
                throw error
            }
        })
        failure?.let { throw it }
        file.flush()
        check(done) { "It couldn't be drawn" }
    }
}
