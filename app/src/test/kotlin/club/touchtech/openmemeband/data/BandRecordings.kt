package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.protocol.activity.StudyFile
import club.touchtech.openmemeband.protocol.activity.StudySync
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The study of apnea on a Band 10: its switch and the nights it recorded, as the program of firmware 3.2.7 deals with them
 * (docs/protocol/spec-night-recording.md). Nobody has seen a real one do it.
 */
class BandRecordings {
    /** What the band goes by. The phone's [number] for the study and the [time] it was set never come back out. */
    data class Study(val number: Int, val on: Boolean, val time: Int)

    /** Null until somebody sets one. */
    @Volatile var study: Study? = null

    /** What it has to give, each until the phone says that it is stored. */
    val nights = CopyOnWriteArrayList<StudyFile>()

    /** Those that aren't over: the band makes the same file again, and keeps this one whatever the phone says. */
    val growing: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** 8/78 always tells one study. While there is none, it is all zeros. */
    fun told(): Fields = Fields().message(1, Fields().int(1, if (study == null) 0 else APNEA).bool(2, study?.on == true))

    /** 8/76. It takes a study only whole, and says nothing to one that isn't, or to another kind of study. */
    fun takes(asked: Message?): Study? {
        val number = asked?.int(1) ?: return null
        if (asked.int(2) != APNEA) return null
        return Study(number, on = (asked.int(3) ?: return null) == 1, time = asked.int(4) ?: return null)
    }

    /** The IDs for 8/71 and 8/72, a message each time there are more than fit in one. A night comes with the earlier files. */
    fun listed(today: Boolean): List<ByteArray> {
        val ids = if (today) emptyList() else nights.map { it.id.toBytes() }
        return ids.chunked(StudySync.IDS_A_MESSAGE).map { some -> some.fold(ByteArray(0), ByteArray::plus) }.ifEmpty { listOf(ByteArray(0)) }
    }

    fun file(id: ByteArray): StudyFile? = nights.firstOrNull { it.id.toBytes().contentEquals(id) }

    /** The phone says that it has this one. */
    fun stored(id: ByteArray) {
        nights.removeAll { it.id.toBytes().contentEquals(id) && it.key !in growing }
    }

    private companion object {
        /** The study of apnea in the band's settings. */
        const val APNEA = 8
    }
}
