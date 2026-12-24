package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * Commands for pulling the files of a study off the band, like the recording of a night. The same steps as [ActivitySync]: lists of
 * IDs, one file at a time, and a word when it is stored. The files stream on channel 9. See docs/protocol/spec-night-recording.md §3.
 */
public object StudySync {
    public const val TYPE: Int = ActivitySync.TYPE
    public const val SUB_TODAY: Int = 71
    public const val SUB_PAST: Int = 72
    public const val SUB_REQUEST: Int = 73
    public const val SUB_ACK: Int = 75

    /** The most IDs that come in one reply. After one with as many, another may follow. */
    public const val IDS_A_MESSAGE: Int = 10

    /** 8/71: today's files, always as a sync that nobody asked for: the band takes one that somebody did as the end of the night's sleep. */
    public fun todayIds(): ByteArray = health(SUB_TODAY, ProtoWriter().message(5, ProtoWriter().uint(1, 1)))

    /** 8/72: files of earlier days. */
    public fun pastIds(): ByteArray = ProtoWriter().uint(1, TYPE).uint(2, SUB_PAST).toByteArray()

    /** 8/73: send me this file. No reply but the file. */
    public fun request(id: StudyFileId): ByteArray = health(SUB_REQUEST, ProtoWriter().bytes(2, id.toBytes()))

    /** 8/75: this file is stored. The band deletes it, unless it is the report of a night that isn't over. No reply. */
    public fun ack(id: StudyFileId): ByteArray = health(SUB_ACK, ProtoWriter().bytes(3, id.toBytes()))

    private fun health(subtype: Int, body: ProtoWriter) =
        ProtoWriter().uint(1, TYPE).uint(2, subtype).message(ActivitySync.F_HEALTH, body).toByteArray()

    /**
     * The IDs in an 8/71 or 8/72 reply, up to [IDS_A_MESSAGE]; more come in further replies. Null when the list is malformed (not a multiple of 11
     * bytes). All-zero IDs are dropped.
     */
    internal fun parseIds(cmd: ProtoMessage): List<StudyFileId>? {
        val health = cmd.message(ActivitySync.F_HEALTH) ?: return emptyList()
        val packed = health.bytes(2) ?: health.bytes(3) ?: return emptyList()
        if (packed.size % StudyFileId.SIZE != 0) return null
        return packed.indices.step(StudyFileId.SIZE).map { StudyFileId.parse(packed, it) }
            .filterNot { it.timestamp == 0L && it.version == 0 }.distinct()
    }
}

/** Joins decrypted channel-9 chunks into whole files, see [ChunkJoiner]. */
public class StudyFileAssembler {
    public sealed interface Result {
        public data class Progress(val index: Int, val total: Int) : Result
        public class Complete(public val file: StudyFile) : Result
        public data class Error(val reason: String) : Result
    }

    private val joiner = ChunkJoiner(minSize = StudyFile.MIN_SIZE)

    public fun reset(): Unit = joiner.reset()

    public fun feed(chunk: ByteArray): Result = when (val r = joiner.feed(chunk)) {
        is ChunkJoiner.Result.Progress -> Result.Progress(r.index, r.total)
        is ChunkJoiner.Result.Whole -> Result.Complete(StudyFile.parse(r.bytes))
        is ChunkJoiner.Result.Error -> Result.Error(r.reason)
    }
}
