package club.touchtech.openmemeband.backup

import android.content.Context
import android.net.Uri
import club.touchtech.openmemeband.backup.AppBackup.RestoreResult
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.data.isNoRoom
import club.touchtech.openmemeband.data.withFolder
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.SettingMemory
import club.touchtech.openmemeband.installed
import club.touchtech.openmemeband.protocol.backup.RestoreFiles
import club.touchtech.openmemeband.startOver
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONException
import org.json.JSONObject

/**
 * The app's settings on their own (072), to carry to another phone without the health history. Restoring
 * replaces only the files the archive holds; the database is never touched. Kept apart from [AppBackup],
 * whose restore replaces everything it covers, database included.
 */
internal object PreferencesTransfer {
    private const val MANIFEST = "health-traxk-preferences.json"
    private const val FORMAT = 1
    private const val MAX_FILE = 2 * 1024 * 1024
    private const val READY = ".ready"

    /** Settings only: nothing here records what was synced or exported, so it can't make data be skipped. */
    internal val PATHS = listOf(
        "files/datastore/features.preferences_pb",
        AppBackup.BAND_CHOICES,
        "files/days_off.json",
        "files/guidance.json",
        "files/readiness_feedback.json",
        "files/sport_zones.json",
        "files/vibrations.json",
        "files/work_week.json",
        "shared_prefs/band_sync_plan.xml",
        "shared_prefs/phone_gps.xml",
        "shared_prefs/sleep_briefing.xml",
    )

    fun export(context: Context, uri: Uri): Int = context.writingTo(uri) { open -> write(context, open) }

    private fun write(context: Context, open: () -> OutputStream): Int {
        runBlocking { Unsaved.tryAgain() }
        val files = PATHS.mapNotNull { path ->
            (if (path == AppBackup.BAND_CHOICES) SettingMemory.choices(context) else readWhole(File(context.dataDir, path)))?.let { path to it }
        }
        ZipOutputStream(open().buffered()).use { zip ->
            val checksums = JSONObject()
            for ((path, bytes) in files) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
                checksums.put(path, sha256(bytes))
            }
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(
                JSONObject()
                    .put("app", "Health Traxk")
                    .put("format", FORMAT)
                    .put("versionName", context.installed.versionName)
                    .put("createdAt", System.currentTimeMillis())
                    .put("sha256", checksums)
                    .toString(2).toByteArray(),
            )
            zip.closeEntry()
        }
        return files.size
    }

    fun stage(context: Context, uri: Uri): RestoreResult = stage(context) { context.contentResolver.openInputStream(uri) }

    /** Checks the archive and unpacks it. Nothing changes until [confirmAndRestart]. */
    @Synchronized
    internal fun stage(context: Context, open: () -> InputStream?): RestoreResult {
        val staging = staging(context)
        if (File(staging, READY).exists() || (staging.exists() && !staging.deleteRecursively())) return RestoreResult.NotABackup
        var noRoom = false
        try {
            val files = linkedMapOf<String, ByteArray>()
            var manifest: JSONObject? = null
            var others = false
            ZipInputStream((open() ?: return RestoreResult.NotABackup).buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val bytes = readBounded(zip)
                    // Only the known names, once each, so a crafted file can't write anywhere else.
                    when {
                        entry.name == MANIFEST && manifest == null -> manifest = JSONObject(bytes.decodeToString())
                        entry.name in PATHS && entry.name !in files -> files[entry.name] = bytes
                        else -> others = true
                    }
                    zip.closeEntry()
                }
            }
            val m = manifest ?: return RestoreResult.NotABackup
            val checksums = m.optJSONObject("sha256") ?: return RestoreResult.NotABackup
            if (m.optInt("format") > FORMAT || checksums.keys().asSequence().any { it !in PATHS }) return RestoreResult.TooNew
            if (others || m.optInt("format") != FORMAT || files.isEmpty() || checksums.length() != files.size) return RestoreResult.NotABackup
            if (files.any { (path, bytes) -> checksums.optString(path) != sha256(bytes) }) return RestoreResult.NotABackup
            files.forEach { (path, bytes) ->
                File(staging, path).withFolder().writeBytes(bytes)
            }
            return RestoreResult.Staged(AppBackup.Summary(m.optLong("createdAt"), m.optString("versionName"), files.size))
        } catch (e: IOException) {
            LogBook.w("Preferences: unreadable file", e)
            noRoom = e.isNoRoom()
        } catch (_: JSONException) {
            LogBook.w("Preferences: unreadable manifest")
        }
        staging.deleteRecursively()
        return if (noRoom) RestoreResult.NoRoom else RestoreResult.NotABackup
    }

    fun cancel(context: Context) {
        staging(context).deleteRecursively()
    }

    fun confirmAndRestart(context: Context) {
        val staging = staging(context)
        if (!staging.isDirectory) return
        markConfirmed(context)
        context.startOver()
    }

    /** Puts confirmed settings in place. Call at startup, before any setting is read. */
    fun applyPending(context: Context) {
        val staging = staging(context)
        val rollback = File(context.noBackupFilesDir, "restore-preferences-rollback")
        if (!staging.exists() && !rollback.exists()) return
        // Only what the archive holds: a setting it lacks stays as it is on this phone.
        val paths = AppBackup.withCopies(PATHS.filter { File(staging, it).isFile || File(rollback, it).isFile })
        when (RestoreFiles(context.dataDir, staging, rollback, paths).applyPending()) {
            RestoreFiles.Result.INSTALLED -> LogBook.i("Preferences restored")
            RestoreFiles.Result.ROLLED_BACK -> LogBook.w("Preferences rolled back")
            RestoreFiles.Result.NONE -> Unit
        }
    }

    internal fun markConfirmed(context: Context) = File(staging(context), READY).writeText("1")

    private fun staging(context: Context) = File(context.noBackupFilesDir, "restore-preferences")

    private fun readBounded(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > MAX_FILE) throw IOException("File exceeds size limit")
            out.write(buffer, 0, n)
        }
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
