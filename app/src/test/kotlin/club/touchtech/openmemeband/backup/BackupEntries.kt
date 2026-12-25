package club.touchtech.openmemeband.backup

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** What a backup's file holds, by name: to look into one, or to make one that this version wouldn't write. */
internal object BackupEntries {
    const val MANIFEST = "openmemeband-backup.json"

    fun of(file: File): Map<String, ByteArray> =
        ZipFile(file).use { zip -> zip.entries().asSequence().associate { it.name to zip.getInputStream(it).readBytes() } }

    fun write(file: File, entries: Map<String, ByteArray>) = ZipOutputStream(file.outputStream()).use { zip ->
        entries.forEach { (name, bytes) ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
    }

    fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
