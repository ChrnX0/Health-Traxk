package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.KeptRecording
import club.touchtech.openmemeband.protocol.activity.NightRecording
import club.touchtech.openmemeband.protocol.activity.RecordingHead
import club.touchtech.openmemeband.protocol.activity.StudyFile
import club.touchtech.openmemeband.protocol.activity.StudyFileId
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The night recordings, each in a file of its own with the bytes the band sent (`files/recordings/<key>.bin`). Over a megabyte a night, so
 * they are neither in the health database nor in backups. Every call but [changes] reads or writes the disk.
 */
internal object RecordingStore {
    private const val STORED = ".bin"

    /** Being written. What a dead process left of one is worth nothing: the band still has the recording. */
    private const val HALF = ".part"

    /** Empty, in the place of a recording that was deleted here. */
    private const val DELETED = ".deleted"

    /** The ID, the head and the CRC: less than this and the last bytes of the head would be the CRC's. */
    private const val WITH_HEAD = RecordingHead.SIZE + 4L

    /** Under this a file holds no stretch of ten minutes: it costs little to read it all and see whether there is any pulse in it. */
    private const val SMALL = 12_000L

    private val _changes = MutableStateFlow(0L)

    /** Moves when a recording comes, grows or goes. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    private fun folder(context: Context) = File(context.filesDir, "recordings")

    /** Newest night first. Only the first bytes of each are read. */
    @Synchronized
    fun list(context: Context): List<KeptRecording> =
        folder(context).listFiles().orEmpty().mapNotNull(::stored).sortedByDescending { it.id.timestamp }

    @Synchronized
    fun kept(context: Context, key: String): KeptRecording? = stored(File(folder(context), key + STORED))

    /** Whether it was here and somebody deleted it. */
    @Synchronized
    fun isDeleted(context: Context, id: StudyFileId, band: Int): Boolean = File(folder(context), id.key(band) + DELETED).exists()

    /**
     * Stores [file], which came [now] (Unix seconds), and returns only once it is safe on the disk: the band deletes its own on hearing so.
     * What the phone has already stays when the new one says less of the night, which happens when the band fails to put it together again.
     * The answer is about the one that came.
     *
     * @throws IOException when it couldn't be stored. Then what was there before is as it was.
     */
    @Synchronized
    fun keep(context: Context, file: StudyFile, now: Long): KeptRecording {
        val target = File(folder(context), file.key + STORED)
        val before = file(context, file.key)
        val stays = before != null && (before.raw.contentEquals(file.raw) || !file.isWorth(before))
        if (!stays) write(target, file.raw)
        target.setLastModified(now * 1000)
        if (!stays) _changes.value += 1
        return KeptRecording(file.id, file.band, head(file), file.raw.size.toLong(), now, again = stays)
    }

    /** What [file] says first. Null when it was cut before the end of that. */
    fun head(file: StudyFile): RecordingHead? = if (file.raw.size >= WITH_HEAD) RecordingHead.of(file.raw) else null

    /** Null when there is none, or when not even its head came. */
    @Synchronized
    fun read(context: Context, key: String): NightRecording? = file(context, key)?.let(NightRecording::parse)

    /**
     * Whether the band recorded nothing in [night]: a whole file without a single beat of any light. A Band 10 sends such ones, an hour long by
     * their count and a few hundred bytes large. They are kept and exported like the others, and left out of what the person reads.
     */
    @Synchronized
    fun isEmpty(context: Context, night: KeptRecording): Boolean =
        night.size < SMALL && read(context, night.key)?.let { it.whole && it.inSight() == null } == true

    /** The recording as the band sent it. */
    @Synchronized
    fun file(context: Context, key: String): StudyFile? {
        val kept = stored(File(folder(context), key + STORED)) ?: return null
        return StudyFile.parse(File(folder(context), key + STORED).readBytes(), kept.band)
    }

    /** Deletes these for good, also when the band lists them again. Returns how many there were. */
    @Synchronized
    fun delete(context: Context, keys: Collection<String>): Int {
        val gone = keys.filter { key ->
            val file = File(folder(context), key + STORED)
            // The marker first: a deletion cut in half must not let the band bring it back.
            file.exists() && runCatching { File(folder(context), key + DELETED).createNewFile() }.isSuccess && file.delete()
        }
        if (gone.isNotEmpty()) _changes.value += 1
        return gone.size
    }

    /** Remembers [id] as deleted without its recording having been here. */
    @Synchronized
    fun refuse(context: Context, id: StudyFileId, band: Int) {
        folder(context).mkdirs()
        runCatching { File(folder(context), id.key(band) + DELETED).createNewFile() }
    }

    /** The nights in which the person fell asleep from [from] to [to], Unix seconds. */
    private fun begunIn(context: Context, from: Long, to: Long) = list(context).filter { it.began in from..to }.map { it.key }

    /** How many recordings [deleteRange] would delete. */
    fun countRange(context: Context, from: Long, to: Long): Int = begunIn(context, from, to).size

    /** [delete] for the nights in which the person fell asleep from [from] to [to], Unix seconds. */
    @Synchronized
    fun deleteRange(context: Context, from: Long, to: Long): Int = delete(context, begunIn(context, from, to))

    /** What [file] holds, or null when it isn't a recording. */
    private fun stored(file: File): KeptRecording? {
        if (!file.name.endsWith(STORED) || file.length() < StudyFile.MIN_SIZE) return null
        val first = runCatching {
            RandomAccessFile(file, "r").use { f -> ByteArray(minOf(file.length(), WITH_HEAD).toInt()).also(f::readFully) }
        }.onFailure { LogBook.w("Recording: one can't be read (${it.javaClass.simpleName})") }.getOrNull() ?: return null
        val id = StudyFileId.parse(first)
        val name = file.name.removeSuffix(STORED)
        val band = if ('-' in name) name.substringAfter('-').toIntOrNull() ?: return null else 1
        if (id.key(band) != name) return null
        val head = if (file.length() >= WITH_HEAD) RecordingHead.of(first) else null
        return KeptRecording(id, band, head, file.length(), file.lastModified() / 1000)
    }

    /** Whether this one is to take the place of [before], another of the same night. */
    private fun StudyFile.isWorth(before: StudyFile): Boolean {
        val old = NightRecording.parse(before) ?: return true
        val new = NightRecording.parse(this) ?: return false
        if (old.head.finished && !new.head.finished) return false
        return compareValuesBy(new, old, NightRecording::readings, { it.marks.size }) >= 0
    }

    /** All of [raw] in the place of [target], or nothing. */
    private fun write(target: File, raw: ByteArray) {
        val folder = target.parentFile!!
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("no folder for recordings")
        val half = File(folder, target.name.removeSuffix(STORED) + HALF)
        try {
            FileOutputStream(half).use {
                it.write(raw)
                it.fd.sync()
            }
            if (half.length() != raw.size.toLong()) throw IOException("${half.length()} of ${raw.size} bytes written")
            if (!half.renameTo(target)) throw IOException("the new recording couldn't take its place")
        } catch (e: IOException) {
            half.delete()
            throw e
        }
        // The new name has to reach the disk too, or a phone that dies now comes back without it. Not every system lets a folder be synced.
        runCatching { FileChannel.open(folder.toPath(), StandardOpenOption.READ).use { it.force(true) } }
    }
}
