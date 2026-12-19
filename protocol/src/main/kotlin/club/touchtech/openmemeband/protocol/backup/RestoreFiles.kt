package club.touchtech.openmemeband.protocol.backup

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/** Applies a confirmed app-private staging directory before opening the app's stores. */
public class RestoreFiles(
    private val base: File,
    private val staging: File,
    private val rollback: File,
    private val paths: List<String>,
) {
    public enum class Result { NONE, INSTALLED, ROLLED_BACK }

    public fun applyPending(): Result {
        if (rollback.exists()) return recover()
        if (!File(staging, READY).isFile) {
            staging.deleteRecursively()
            return Result.NONE
        }

        // Before touching live files, build a complete copy that can be reapplied after restart.
        try {
            ensureDirectory(rollback)
            for (path in paths) copyIfPresent(File(base, path), File(rollback, path))
            mark(rollback, PREPARED)
        } catch (_: IOException) {
            staging.deleteRecursively()
            rollback.deleteRecursively()
            return Result.ROLLED_BACK
        }

        return try {
            installFrom(staging)
            mark(rollback, COMMITTED)
            cleanup()
            Result.INSTALLED
        } catch (_: IOException) {
            recover()
        }
    }

    private fun recover(): Result {
        if (File(rollback, COMMITTED).isFile) {
            cleanup()
            return Result.INSTALLED
        }
        if (File(rollback, PREPARED).isFile && !File(rollback, RECOVERED).isFile) {
            // Keep the originals until the rollback has completed, even if it takes another restart.
            installFrom(rollback)
            mark(rollback, RECOVERED)
        }
        cleanup()
        return Result.ROLLED_BACK
    }

    private fun installFrom(from: File) {
        for (path in paths) {
            val target = File(base, path)
            if (target.exists() && !target.deleteRecursively()) throw IOException("Could not replace restore target")
            copyIfPresent(File(from, path), target)
        }
    }

    private fun copyIfPresent(source: File, target: File) {
        if (!source.exists()) return
        if (!source.copyRecursively(target, overwrite = false)) throw IOException("Could not copy restore file")
    }

    private fun ensureDirectory(dir: File) {
        if (!dir.mkdirs() && !dir.isDirectory) throw IOException("Could not prepare restore directory")
    }

    private fun cleanup() {
        val marker = File(staging, READY)
        if (marker.exists() && !marker.delete()) throw IOException("Could not retire pending restore")
        staging.deleteRecursively()
        if (!rollback.exists()) return
        // Rename the journal away before deletion. A crash during cleanup must not leave an
        // incomplete directory looking like a recoverable journal.
        val retired = File(rollback.parentFile, rollback.name + "-retired")
        if (retired.exists() && !retired.deleteRecursively()) throw IOException("Could not clear retired restore")
        Files.move(rollback.toPath(), retired.toPath(), ATOMIC_MOVE)
        retired.deleteRecursively()
    }

    private fun mark(dir: File, name: String) {
        File(dir, name).outputStream().use { stream ->
            stream.write(1)
            stream.fd.sync()
        }
    }

    private companion object {
        const val READY = ".ready"
        const val PREPARED = ".prepared"
        const val COMMITTED = ".committed"
        const val RECOVERED = ".recovered"
    }
}
