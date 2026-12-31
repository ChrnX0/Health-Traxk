package club.touchtech.openmemeband.backup

import android.content.Context
import android.content.pm.PackageInfo
import android.database.sqlite.SQLiteException
import android.net.Uri
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.data.isNoRoom
import club.touchtech.openmemeband.data.withFolder
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.SettingMemory
import club.touchtech.openmemeband.health.DamagedHistory
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.installed
import club.touchtech.openmemeband.protocol.backup.BackupFormat
import club.touchtech.openmemeband.protocol.backup.RestoreFiles
import club.touchtech.openmemeband.startOver
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.io.outputstream.ZipOutputStream as EncryptedZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.json.JSONObject

/**
 * Backs up the app's own data to one zip file, and restores it into this or another install (for
 * example from a test build into the release app). A backup holds the health database, QR codes,
 * cycle data, watch-face previews, the photos of the person's own watch face, the app's settings and what only the app knows of
 * each band.
 *
 * Left out on purpose: the band and its auth key (sealed by this phone's Keystore, so unreadable
 * anywhere else; set the band up again after restoring), update settings, and logs.
 *
 * Restoring replaces the data in two steps: [stageRestore] checks the file and unpacks it to a
 * staging folder; once the user confirms, [confirmAndRestart] marks it ready and restarts the app,
 * and [applyPending] moves it into place before anything opens the database or reads settings.
 * An unconfirmed staging folder is thrown away at the next start.
 */
object AppBackup {
    private const val MANIFEST = "openmemeband-backup.json"

    /** Written for the backup alone. A restore replaces what it covers, and what this phone told its bands since has to stand. */
    internal const val BAND_CHOICES = "files/${SettingMemory.CHOICES}"

    /** Paths under the app's data folder that a backup covers; entries ending in "/" are folders. */
    internal val PATHS = listOf(
        "databases/health.db",
        "databases/health.db-wal",
        "files/datastore/features.preferences_pb",
        "files/qr_codes.json",
        "files/cycle.json",
        "files/sleep_diary.json",
        "files/intake.json",
        "files/day_notes.json",
        "files/labs.json",
        "files/heart_score.json",
        "files/sleep_adjustments.json",
        "files/sleep_marks.json",
        "files/personal_alerts.json",
        "files/irregular_rhythm.json",
        "files/sport_zones.json",
        "files/work_week.json",
        "files/days_off.json",
        "files/evenings.json",
        "files/records.json",
        "files/felt_effort.json",
        "files/typed_body.json",
        "files/workout_suggestions.json",
        "files/training_plan.json",
        "files/strength_log.json",
        "files/exercise_muscles.json",
        "files/rest_times.json",
        "files/rep_goals.json",
        "files/weekly_exercise.json",
        "files/competed_lifts.json",
        "files/wellbeing.json",
        "files/home_tests.json",
        "files/guidance.json",
        "files/readiness_feedback.json",
        "files/wrist_questions.json",
        "files/life_modes.json",
        "files/discoveries.json",
        "files/battery_log.json",
        "files/wear_log.json",
        "files/sleep_signal_log.json",
        "files/automation_rules.json",
        "files/automation_log.json",
        "files/sensor_profile.json",
        "files/traxk_band.json",
        "files/vibrations.json",
        "files/firmware_answers.json",
        BAND_CHOICES,
        "files/face-previews/",
        "files/photo_face.json",
        "files/photo-face/",
        "shared_prefs/activity_sync.xml",
        "shared_prefs/band_sync_plan.xml",
        "shared_prefs/band_card.xml",
        "shared_prefs/band_support.xml",
        "shared_prefs/calendar_feed.xml",
        "shared_prefs/health_connect.xml",
        "shared_prefs/phone_gps.xml",
        "shared_prefs/sleep_notes.xml",
        "shared_prefs/sleep_briefing.xml",
    )

    /**
     * What older versions put in a backup and the app no longer keeps. A path never just leaves [PATHS]: every backup made before would be
     * taken for one of a newer version, and refused. It comes here, to be checked with the rest and let go of.
     */
    internal val FORMER = listOf("shared_prefs/star_nudge.xml")

    /** What's in a backup, from its manifest. */
    /** [lacks]: some of its history can't be read, and won't come back with the rest. */
    data class Summary(val createdAt: Long, val versionName: String, val files: Int, val lacks: Boolean = false)

    sealed interface RestoreResult {
        data class Staged(val summary: Summary) : RestoreResult

        /** Not a backup from this app, or damaged. */
        data object NotABackup : RestoreResult

        /** Made by a newer version whose database this one can't read; update the app first. */
        data object TooNew : RestoreResult

        /** It may well be a good one: this phone had no room to unpack it. */
        data object NoRoom : RestoreResult
    }

    /** What [read] gave, wherever on the way the room ran out: as it was fetched, or as it was unpacked. */
    internal inline fun restoring(read: () -> RestoreResult): RestoreResult = try {
        read()
    } catch (e: IOException) {
        if (e.isNoRoom()) RestoreResult.NoRoom else throw e
    }

    /** Writes a backup to [uri]. Returns how many files it holds. */
    fun backup(context: Context, uri: Uri): Int = context.writingTo(uri) { open -> writeBackup(context, open) }

    internal fun backupEncrypted(context: Context, file: File, password: CharArray) {
        EncryptedZipOutputStream(file.outputStream().buffered(), password).use { zip ->
            zip.putNextEntry(ZipParameters().apply {
                fileNameInZip = ENCRYPTED_PAYLOAD
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
                aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                compressionMethod = CompressionMethod.DEFLATE
            })
            writeBackup(context) {
                object : FilterOutputStream(zip) {
                    override fun write(bytes: ByteArray, offset: Int, length: Int) = zip.write(bytes, offset, length)
                    override fun close() = flush()
                }
            }
            zip.closeEntry()
        }
    }

    private fun writeBackup(context: Context, openOutput: () -> OutputStream): Int {
        // What is only in memory isn't in the files copied below.
        runBlocking { Unsaved.tryAgain() }
        val base = context.dataDir
        val tmp = Files.createTempDirectory(context.cacheDir.toPath(), SNAPSHOT).toFile()
        try {
            // A consistent copy of the database (and its write-ahead log) while nothing writes to it.
            val history = HealthStore.get(context)
            val copy = File(tmp, "databases")
            history.snapshotTo(copy)
            // A backup may go over the one before it: a damaged page that nobody has met yet must not take the place of a good one.
            if (!DamagedHistory.sound(File(copy, "health.db"))) {
                history.check()
                history.snapshotTo(copy)
            }
            SettingMemory.choices(context)?.let { File(tmp, BAND_CHOICES).withFolder().writeBytes(it) }
            val checksums = JSONObject()
            ZipOutputStream(openOutput().buffered()).use { zip ->
                fun put(path: String, content: InputStream) {
                    val digest = MessageDigest.getInstance("SHA-256")
                    zip.putNextEntry(ZipEntry(path))
                    DigestInputStream(content, digest).use { it.copyTo(zip) }
                    zip.closeEntry()
                    checksums.put(path, digest.hex())
                }
                val (made, kept) = PATHS.partition { it.startsWith("databases/") || it == BAND_CHOICES }
                kept.flatMap { expand(base, it) }.forEach { path -> readWhole(File(base, path))?.let { put(path, it.inputStream()) } }
                made.forEach { path -> File(tmp, path).takeIf { it.isFile }?.let { put(path, it.inputStream()) } }
                zip.putNextEntry(ZipEntry(MANIFEST))
                zip.write(manifest(context.installed, checksums).toString(2).toByteArray())
                zip.closeEntry()
            }
            LogBook.i("Backup written: ${checksums.length()} files")
            return checksums.length()
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** Checks the backup at [uri] and unpacks it to the staging folder; nothing changes until [confirmAndRestart]. */
    @Synchronized
    fun stageRestore(context: Context, uri: Uri, free: (File) -> Long = File::getUsableSpace): RestoreResult = readBackup(context, free) {
        context.contentResolver.openInputStream(uri)
    }

    @Synchronized
    internal fun stageRestoreEncrypted(context: Context, file: File, password: CharArray): RestoreResult {
        ZipFile(file, password).use { zip ->
            val header = zip.fileHeaders.singleOrNull()?.takeIf {
                it.fileName == ENCRYPTED_PAYLOAD && it.isEncrypted && it.encryptionMethod == EncryptionMethod.AES
            } ?: return RestoreResult.NotABackup
            // Authenticate the complete encrypted entry before the inner ZIP can stage any data.
            val plaintext = File.createTempFile(UNPACKED, ".zip", context.cacheDir)
            try {
                zip.getInputStream(header).use { input ->
                    plaintext.outputStream().buffered().use { output -> copyRestoreArchive(input, output) }
                }
                return readBackup(context) { plaintext.inputStream() }
            } finally {
                plaintext.delete()
            }
        }
    }

    internal fun copyRestoreArchive(input: InputStream, output: OutputStream) {
        copyBounded(input, output, RESTORE_LIMIT)
    }

    private fun copyBounded(input: InputStream, output: OutputStream, remaining: Long): Long {
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            val size = input.read(buffer)
            if (size < 0) break
            total += size
            if (total > remaining) throw IOException("Archive exceeds size limit")
            output.write(buffer, 0, size)
        }
        return total
    }

    private fun readBackup(context: Context, free: (File) -> Long = File::getUsableSpace, openInput: () -> InputStream?): RestoreResult {
        val staging = staging(context)
        if (File(staging, READY).exists() || (staging.exists() && !staging.deleteRecursively())) return RestoreResult.NotABackup
        var manifest: JSONObject? = null
        val checksums = linkedMapOf<String, String>()
        var remaining = RESTORE_LIMIT
        var keep = false
        try {
            val input = openInput() ?: return RestoreResult.NotABackup
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    when {
                        name == MANIFEST -> {
                            if (manifest != null) return RestoreResult.NotABackup
                            val bytes = ByteArrayOutputStream()
                            remaining -= copyBounded(zip, bytes, minOf(remaining, MAX_MANIFEST_BYTES))
                            manifest = JSONObject(bytes.toString(Charsets.UTF_8.name()))
                        }
                        // Only the known paths, so a crafted file can't write anywhere else.
                        !entry.isDirectory && known(name) -> {
                            if (checksums.size >= MAX_FILES || checksums.containsKey(name)) return RestoreResult.NotABackup
                            val target = if (name in FORMER) DISCARD else File(staging, name).withFolder().outputStream().buffered()
                            val digest = MessageDigest.getInstance("SHA-256")
                            remaining -= DigestOutputStream(target, digest).use { copyBounded(zip, it, remaining) }
                            checksums[name] = digest.hex()
                        }
                        else -> remaining -= copyBounded(zip, DISCARD, remaining)
                    }
                    zip.closeEntry()
                }
            }
            val m = manifest ?: return RestoreResult.NotABackup
            val format = m.optInt("format")
            val dbVersion = m.optInt("databaseVersion")
            if (m.optString("app") != "OpenMemeBand") return RestoreResult.NotABackup
            // A newer version may keep more files than this one knows of, in the same format.
            val more = m.optJSONObject("sha256")?.keys()?.asSequence().orEmpty().any { !known(it) }
            if (format > BackupFormat.CURRENT || dbVersion > HealthStore.SCHEMA_VERSION || more) return RestoreResult.TooNew
            if (!BackupFormat.supports(format) || dbVersion < 1 || m.optInt("files") != checksums.size) {
                return RestoreResult.NotABackup
            }
            if (BackupFormat.requiresChecksums(format)) {
                val expected = m.optJSONObject("sha256") ?: return RestoreResult.NotABackup
                if (expected.length() != checksums.size || checksums.any { (name, hash) -> expected.optString(name) != hash }) {
                    return RestoreResult.NotABackup
                }
            }
            val history = File(staging, "databases/health.db")
            val found = if (history.isFile) DamagedHistory(context, free).rescue(history, dbVersion) else DamagedHistory.Copy.NONE
            // Made by looking at it, and not of the backup.
            File(history.path + "-shm").delete()
            if (found == DamagedHistory.Copy.NO_ROOM) return RestoreResult.NoRoom
            if (found == DamagedHistory.Copy.NONE) return RestoreResult.NotABackup
            val lacks = found == DamagedHistory.Copy.PARTLY
            if (lacks) File(staging, LACKS).writeText("1")
            File(staging, WAITING).writeText("1")
            keep = true
            LogBook.i("Restore staged: ${checksums.size} files")
            return RestoreResult.Staged(Summary(m.optLong("createdAt"), m.optString("versionName"), checksums.size, lacks))
        } catch (e: IOException) {
            LogBook.w("Restore: unreadable file", e)
            return if (e.isNoRoom()) RestoreResult.NoRoom else RestoreResult.NotABackup
        } catch (e: SQLiteException) {
            LogBook.w("Restore: the history can't be opened", e)
            return if (e.isNoRoom()) RestoreResult.NoRoom else RestoreResult.NotABackup
        } catch (_: org.json.JSONException) {
            return RestoreResult.NotABackup
        } finally {
            if (!keep) staging.deleteRecursively()
        }
    }

    /** Puts a staged restore in place. Call first thing at startup, before any data is opened. */
    fun applyPending(context: Context) {
        context.cacheDir.listFiles { file -> LEFT_BEHIND.any(file.name::startsWith) }?.forEach { it.deleteRecursively() }
        val staging = staging(context)
        val restore = RestoreFiles(
            context.dataDir, staging, File(context.noBackupFilesDir, "restore-rollback"),
            withCopies(PATHS) + listOf("databases/health.db-shm", "databases/health.db-journal"),
        )
        install("Restore", restore) {
            DamagedHistory(context).replaced(lacks = File(staging, LACKS).isFile)
            DriveBackup.historyReplaced(context)
            MyAirSyncer.historyReplaced(context)
            AirSenseReader.historyReplaced(context)
        }
    }

    /** Why a restore that the user confirmed left everything as it was, until they were told. The app started over for it, so it looks as if it was done. */
    internal val undone = MutableStateFlow<Throwable?>(null)

    internal fun install(what: String, restore: RestoreFiles, installed: () -> Unit = {}) {
        when (restore.applyPending(installed)) {
            RestoreFiles.Result.INSTALLED -> LogBook.i("$what applied")
            RestoreFiles.Result.ROLLED_BACK -> {
                val failure = restore.failure ?: IOException("The app ended in the middle of it")
                LogBook.w("$what undone; the files from before are in their place", failure)
                undone.value = failure
            }
            RestoreFiles.Result.NONE -> Unit
        }
    }

    /** Drops a staged restore the user decided against. */
    fun cancelStaged(context: Context) {
        staging(context).deleteRecursively()
    }

    /** The user confirmed: marks the staged restore for [applyPending] and restarts the app into it. */
    fun confirmAndRestart(context: Context) = confirmAndRestart(context, staging(context))

    /** The mark only changes its name: a phone that this very backup has filled may have no room for a new one. */
    internal fun confirmAndRestart(context: Context, staging: File) {
        if (confirm(staging)) context.startOver() else undone.value = IOException("Nothing waits to be restored")
    }

    internal fun confirm(staging: File): Boolean = File(staging, WAITING).renameTo(File(staging, READY))

    /**
     * What an app that was closed in the middle of a backup, of a restore or of a move to another phone leaves in the cache: the whole
     * history, some of it with no password. The copies on their way to Google Drive aren't here, because those go on.
     */
    private val LEFT_BEHIND = listOf(SNAPSHOT, UNPACKED, DriveBackup.RESTORING, PhoneMove.PREFIX)
    private const val SNAPSHOT = "backup-"
    private const val UNPACKED = "restore-archive-"
    private const val READY = ".ready"

    /** In a folder with all that a restore needs, until the user has confirmed it. */
    internal const val WAITING = ".waiting"

    /** In the folder of a backup that waits to be put in place: some of its history couldn't be read. */
    private const val LACKS = ".lacks"
    private const val ENCRYPTED_PAYLOAD = "health-traxk-backup.zip"

    /** Keeps a crafted file from filling the phone. The database grows by some 55 MB a year, and what was saved must also come back. */
    private const val RESTORE_LIMIT = 4L * 1024 * 1024 * 1024
    private const val MAX_MANIFEST_BYTES = 256L * 1024
    private const val MAX_FILES = 1_024
    private val DISCARD = object : OutputStream() {
        override fun write(value: Int) = Unit
        override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
    }

    private fun staging(context: Context) = File(context.noBackupFilesDir, "restore")

    internal fun covered(path: String): Boolean {
        if (".." in path || path.startsWith("/") || "\\" in path) return false
        return PATHS.any { if (it.endsWith("/")) path.startsWith(it) && path.length > it.length else path == it }
    }

    /** Whether a backup of this version, or of any before it, may hold it. */
    private fun known(path: String) = covered(path) || path in FORMER

    /** The files a covered path stands for: itself, whether it exists or not, or the files there are in a folder. */
    private fun expand(base: File, path: String): List<String> =
        if (!path.endsWith("/")) listOf(path)
        else File(base, path).walkTopDown().filter { it.isFile }.map { it.relativeTo(base).invariantSeparatorsPath }.toList()

    /** With the .bak that each may have: left there, it would come back over what was restored. */
    internal fun withCopies(paths: List<String>): List<String> =
        paths + paths.filterNot { it.endsWith("/") || it.startsWith("databases/") }.map { "$it.bak" }

    private fun MessageDigest.hex(): String = digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun manifest(app: PackageInfo, checksums: JSONObject) = JSONObject()
        .put("app", "OpenMemeBand")
        .put("format", BackupFormat.CURRENT)
        .put("versionName", app.versionName)
        .put("versionCode", app.longVersionCode)
        .put("databaseVersion", HealthStore.SCHEMA_VERSION)
        .put("createdAt", System.currentTimeMillis())
        .put("files", checksums.length())
        .put("sha256", checksums)
}
