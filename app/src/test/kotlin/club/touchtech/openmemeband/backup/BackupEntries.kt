package club.touchtech.openmemeband.backup

import club.touchtech.openmemeband.health.LaidOut
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/** What a backup's file holds, by name: to look into one, or to make one that this version wouldn't write. */
internal object BackupEntries {
    const val MANIFEST = "openmemeband-backup.json"
    private const val HISTORY = "databases/health.db"

    fun of(file: File): Map<String, ByteArray> =
        ZipFile(file).use { zip -> zip.entries().asSequence().associate { it.name to zip.getInputStream(it).readBytes() } }

    fun write(file: File, entries: Map<String, ByteArray>) = ZipOutputStream(file.outputStream()).use { zip ->
        entries.forEach { (name, bytes) ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
    }

    /** These [entries] with [bytes] under [name], in place of what is there or as one more, and with a manifest that knows of them. */
    fun with(entries: Map<String, ByteArray>, name: String, bytes: ByteArray): Map<String, ByteArray> {
        val manifest = JSONObject(entries.getValue(MANIFEST).decodeToString())
        if (name !in entries) manifest.put("files", manifest.getInt("files") + 1)
        manifest.getJSONObject("sha256").put(name, sha256(bytes))
        return entries + mapOf(name to bytes, MANIFEST to manifest.toString().toByteArray())
    }

    /** Damages a page with minutes in the history of the backup in [file], as one had it that was made before the app looked at what it copied. Says how many were on it. */
    fun damage(file: File): Int {
        val entries = of(file)
        val history = File("$file.db").apply { writeBytes(entries.getValue(HISTORY)) }
        val laid = LaidOut(history)
        val (page, minutes) = laid.rows("minutes").also { check(it.size > 4) { "few minutes: $it" } }.entries.elementAt(2)
        laid.damage(page)
        write(file, with(entries, HISTORY, history.readBytes()))
        history.delete()
        return minutes
    }

    fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
