package club.touchtech.openmemeband.data

import java.util.concurrent.CopyOnWriteArrayList

/**
 * What a Band 10 notes of its own use, and how it gives that away, as the program of firmware 3.2.7 deals with it
 * (docs/protocol/spec-usage-record.md). Nobody has seen a real one do it.
 */
class BandDiary {
    /** The lines of each finished file, oldest first. One is gone as soon as the phone has all of it. */
    val files = CopyOnWriteArrayList<List<String>>()

    /** Noted, and still only in its memory. */
    private val noted = CopyOnWriteArrayList<String>()

    /** The file that it is writing. */
    @Volatile private var begun: List<String>? = null

    /** Something happens on the wrist. */
    fun note(vararg lines: String) {
        noted += lines
    }

    /** 2/80. A band with nothing to tell says nothing. [send] says whether the phone got it. */
    @Synchronized
    fun asked(request: Message?, send: (List<ByteArray>) -> Boolean) {
        // Any other kind asks for the band's log.
        if (request?.int(1) != STATISTICS) return
        putAway()
        while (true) {
            val lines = files.firstOrNull() ?: return
            if (!send(UsageFiles.of(*lines.toTypedArray()))) return
            files.removeAt(0)
        }
    }

    /** What it still had in memory goes to the file that it is writing, which that finishes. Without one it only begins it, and gives nothing. */
    private fun putAway() {
        val new = noted.toList()
        if (new.isEmpty()) return
        noted.removeAll(new.toSet())
        val before = begun
        if (before != null) files += before + new
        begun = if (before == null) new else null
    }

    private companion object {
        const val STATISTICS = 2
    }
}
