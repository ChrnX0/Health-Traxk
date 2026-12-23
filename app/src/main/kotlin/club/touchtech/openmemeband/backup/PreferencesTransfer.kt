package club.touchtech.openmemeband.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import club.touchtech.openmemeband.BuildConfig
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.backup.RestoreFiles
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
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

    data class Summary(val createdAt: Long, val versionName: String, val files: Int)

    fun export(context: Context, uri: Uri): Int {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("can't write")
        val files = PATHS.map { it to File(context.dataDir, it) }.filter { (_, f) -> f.isFile }.map { (path, f) -> path to f.readBytes() }
        ZipOutputStream(out.buffered()).use { zip ->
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
                    .put("versionName", BuildConfig.VERSION_NAME)
                    .put("createdAt", System.currentTimeMillis())
                    .put("sha256", checksums)
                    .toString(2).toByteArray(),
            )
            zip.closeEntry()
        }
        return files.size
    }

    fun stage(context: Context, uri: Uri): Summary? = stage(context) { context.contentResolver.openInputStream(uri) }

    /** Checks the archive and unpacks it; null if it isn't one of these. Nothing changes until [confirmAndRestart]. */
    @Synchronized
    internal fun stage(context: Context, open: () -> InputStream?): Summary? {
        val staging = staging(context)
        if (File(staging, READY).exists() || (staging.exists() && !staging.deleteRecursively())) return null
        try {
            val files = linkedMapOf<String, ByteArray>()
            var manifest: JSONObject? = null
            ZipInputStream((open() ?: return null).buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    // Only the known names, once each, so a crafted file can't write anywhere else.
                    if (entry.name == MANIFEST && manifest == null) manifest = JSONObject(readBounded(zip).decodeToString())
                    else if (entry.name in PATHS && entry.name !in files) files[entry.name] = readBounded(zip)
                    else return null
                    zip.closeEntry()
                }
            }
            val m = manifest ?: return null
            val checksums = m.optJSONObject("sha256") ?: return null
            if (m.optInt("format") != FORMAT || files.isEmpty() || checksums.length() != files.size) return null
            if (files.any { (path, bytes) -> checksums.optString(path) != sha256(bytes) }) return null
            files.forEach { (path, bytes) ->
                File(staging, path).apply { parentFile?.mkdirs() }.writeBytes(bytes)
            }
            return Summary(m.optLong("createdAt"), m.optString("versionName"), files.size)
        } catch (e: IOException) {
            LogBook.w("Preferences: unreadable file", e)
        } catch (_: JSONException) {
            LogBook.w("Preferences: unreadable manifest")
        }
        staging.deleteRecursively()
        return null
    }

    fun cancel(context: Context) {
        staging(context).deleteRecursively()
    }

    fun confirmAndRestart(context: Context) {
        val staging = staging(context)
        if (!staging.isDirectory) return
        markConfirmed(context)
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        context.startActivity(Intent.makeRestartActivityTask(launch.component))
        Runtime.getRuntime().exit(0)
    }

    /** Puts confirmed settings in place. Call at startup, before any setting is read. */
    fun applyPending(context: Context) {
        val staging = staging(context)
        val rollback = File(context.noBackupFilesDir, "restore-preferences-rollback")
        if (!staging.exists() && !rollback.exists()) return
        // Only what the archive holds: a setting it lacks stays as it is on this phone.
        val held = PATHS.filter { File(staging, it).isFile || File(rollback, it).isFile }
        val paths = held + held.filter { it.startsWith("shared_prefs/") }.map { "$it.bak" }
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
