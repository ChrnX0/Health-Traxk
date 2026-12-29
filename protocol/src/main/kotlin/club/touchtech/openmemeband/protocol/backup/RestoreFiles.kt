package club.touchtech.openmemeband.protocol.backup

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.READ

/**
 * Puts the files of a confirmed restore, unpacked in [staging], in the place of those at [paths] in [base], before the app opens any of them.
 * It is all or none of them, wherever the app may end. They are moved and not copied: a phone that has just unpacked a whole backup may have no
 * room for it once more, and the app is waiting to start.
 */
public class RestoreFiles internal constructor(
    private val base: File,
    private val staging: File,
    private val rollback: File,
    private val paths: List<String>,
    /** Comes before each change to a file, with where it goes if it is moved. For the tests: there the app may end, or the change fail. */
    private val change: (File, File?) -> Unit,
) {
    public constructor(base: File, staging: File, rollback: File, paths: List<String>) : this(base, staging, rollback, paths, { _, _ -> })

    public enum class Result { NONE, INSTALLED, ROLLED_BACK }

    /** Why it was [Result.ROLLED_BACK]; null when the app had ended in the middle of it. */
    public var failure: IOException? = null
        private set

    private val retired = File(rollback.path + "-retired")

    /** [installed] does what else goes with the files, while all that was unpacked beside them is still there. An app that ends in it does it again. */
    public fun applyPending(installed: () -> Unit = {}): Result {
        clear(retired)
        if (rollback.exists()) return recover(installed)
        if (!File(staging, READY).isFile) {
            clear(staging)
            return Result.NONE
        }
        return try {
            // After a restart nothing else tells a file that wasn't moved yet from one that came with the backup.
            folder(rollback)
            mark(BEFORE, paths.joinToString("\n") { path -> "${if (File(base, path).exists()) THERE else ABSENT}$path" })
            for (path in paths) move(File(base, path), File(rollback, path))
            for (path in paths) {
                File(staging, path).walk().forEach(::sync)
                move(File(staging, path), File(base, path))
            }
            mark(COMMITTED)
            finish(installed)
        } catch (error: IOException) {
            failure = error
            recover(installed)
        }
    }

    private fun recover(installed: () -> Unit): Result {
        if (File(rollback, COMMITTED).isFile) return finish(installed)
        // Without this mark nothing was moved yet. It says which files, as [paths] may go by what there is to restore, and that is elsewhere by now.
        for (line in File(rollback, BEFORE).takeIf { it.isFile }?.readLines().orEmpty()) {
            val live = File(base, line.drop(1))
            val kept = File(rollback, line.drop(1))
            for (name in listOf(PART, GONE)) delete(File(live.path + name))
            if (kept.exists() || line.first() == ABSENT) delete(live)
            move(kept, live)
        }
        cleanup()
        return Result.ROLLED_BACK
    }

    private fun finish(installed: () -> Unit): Result {
        // This one is the first to go as all is put away: without it the rest was done, and what is left in the folder isn't whole.
        if (File(staging, READY).isFile) installed()
        cleanup()
        return Result.INSTALLED
    }

    private fun move(from: File, to: File) {
        if (!from.exists()) return
        folder(to.parentFile)
        try {
            rename(from, to)
        } catch (_: IOException) {
            // Android may keep account of two folders apart, and then nothing moves from one to the other. Neither has a name while it isn't whole.
            val part = File(to.path + PART)
            val gone = File(from.path + GONE)
            delete(part)
            copy(from, part)
            rename(part, to)
            delete(gone)
            rename(from, gone)
            delete(gone)
        }
    }

    private fun rename(from: File, to: File) {
        change(from, to)
        Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE)
    }

    private fun copy(from: File, to: File) {
        change(to, null)
        if (from.isDirectory) {
            Files.createDirectory(to.toPath())
            from.listFiles().orEmpty().forEach { copy(it, File(to, it.name)) }
        } else {
            from.copyTo(to)
            sync(to)
        }
    }

    private fun folder(folder: File) {
        if (folder.isDirectory) return
        change(folder, null)
        Files.createDirectories(folder.toPath())
    }

    private fun delete(file: File) = file.walkBottomUp().filter { it.exists() }.forEach {
        change(it, null)
        Files.delete(it.toPath())
    }

    private fun cleanup() {
        delete(File(staging, READY))
        // It loses its name first: half of it must not look like a restore to be undone.
        if (rollback.exists()) rename(rollback, retired)
        clear(staging, retired)
    }

    /** All is in its place by now. What can't be deleted is tried again at the next start. */
    private fun clear(vararg folders: File) = folders.forEach { folder ->
        try {
            delete(folder)
        } catch (_: IOException) {
        }
    }

    /** What was moved is on the disk before the mark is, and the mark has its name only once it is whole. */
    private fun mark(name: String, text: String = "") {
        paths.mapNotNull { File(base, it).parentFile }.distinct().forEach(::sync)
        val part = File(rollback, name + PART)
        change(part, null)
        part.writeText(text)
        sync(part)
        rename(part, File(rollback, name))
        sync(rollback)
    }

    /** Without it a phone that is out of battery the next moment may have the name and not the content. Not every disk can do it for a folder. */
    private fun sync(file: File) {
        runCatching { FileChannel.open(file.toPath(), READ).use { it.force(true) } }
    }

    private companion object {
        const val READY = ".ready"
        const val BEFORE = ".before"
        const val COMMITTED = ".committed"
        const val PART = ".part"
        const val GONE = ".gone"
        const val THERE = '+'
        const val ABSENT = '-'
    }
}
