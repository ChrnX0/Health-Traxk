package club.touchtech.openmemeband.data

import java.util.concurrent.CopyOnWriteArrayList

/**
 * What a Band 10 notes of its own use, and how it gives that away, as the program of firmware 3.2.7 deals with it
 * (docs/protocol/spec-usage-record.md). Nobody has seen a real one do it.
 */
class BandDiary {
    /** The lines of each of its files, oldest first. One is gone as soon as the phone has all of it. */
    val files = CopyOnWriteArrayList<List<String>>()
    private var number = 0

    /** 2/80. A band with nothing to tell says nothing. [send] says whether the phone got it. */
    fun asked(request: Message?, send: (List<ByteArray>) -> Boolean) {
        // Any other kind asks for the band's log.
        if (request?.int(1) != STATISTICS) return
        while (true) {
            val lines = files.firstOrNull() ?: return
            if (!send(UsageFiles.of(*lines.toTypedArray(), number = ++number))) return
            files.removeAt(0)
        }
    }

    private companion object {
        const val STATISTICS = 2
    }
}
