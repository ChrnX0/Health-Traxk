package club.touchtech.openmemeband.protocol.backup

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RestoreFilesTest {
    /** In memory where there is such a place: these are thousands of small restores, and each waits for the disk many times. */
    private val root = Files.createTempDirectory((File("/dev/shm").takeIf { it.canWrite() } ?: File(System.getProperty("java.io.tmpdir"))).toPath(), "restore").toFile()

    @AfterTest
    fun tidy() {
        root.deleteRecursively()
    }

    /** The app was closed there and then: nothing after it is done, and nobody catches it. */
    private class Ended : Error()

    /** An app's folder with a backup unpacked in it. */
    private inner class Phone(name: String) {
        private val base = File(root, name)
        private val staging = File(base, "waits/restore")
        private val rollback = File(base, "waits/rollback")

        /** Said by the app after the files were put in place. */
        var told = 0

        init {
            OLD.forEach { (path, text) -> write(File(base, path), text) }
            NEW.forEach { (path, text) -> write(File(staging, path), text) }
            write(File(staging, ".ready"), "")
            write(File(staging, ".beside"), "")
        }

        private fun write(file: File, text: String) = file.apply { parentFile.mkdirs() }.writeText(text)

        /** The app's own, without what is there for the restore. */
        fun files() = base.walk().filter { it.isFile && !waits(it) }.associate { it.relativeTo(base).path to it.readText() }

        /** What is still there of the restore. */
        fun left() = File(base, "waits").walk().drop(1).map { it.relativeTo(base).path }.toList()

        fun key(path: String): Any = Files.readAttributes(File(base, path).toPath(), BasicFileAttributes::class.java).fileKey()

        /** One start of the app. [apart]: nothing can be moved between its folder and those of the restore. [change] comes before each one, and may throw. */
        fun start(apart: Boolean = false, installed: () -> Unit = {}, change: (Int) -> Unit = {}): RestoreFiles.Result {
            var changes = 0
            // As the app does it for the settings: only what there is to restore, or was being restored.
            val paths = PATHS.filter { path -> listOf(staging, rollback).any { File(it, path).exists() } || apart }
            val restore = RestoreFiles(base, staging, rollback, paths) { from, to ->
                change(++changes)
                if (apart && to != null && waits(from) != waits(to)) throw IOException("Invalid cross-device link")
            }
            return restore.applyPending {
                assertTrue(File(staging, ".beside").isFile, "what came beside the files is gone")
                installed()
                told++
            }.also { result -> if (result == RestoreFiles.Result.ROLLED_BACK) failure = restore.failure }
        }

        var failure: IOException? = null

        private fun waits(file: File) = file.path.startsWith(File(base, "waits").path)
    }

    /** The app may end again as it puts right what the first end has left. */
    @Test
    fun `wherever the app ends it has all of its files or all of the backup's`() {
        var lives = 0
        for (apart in listOf(false, true)) for (first in 1..200) {
            var ended = false
            for (second in 1..200) {
                val phone = Phone("${lives++}")
                val died = listOf(first, second).map { last -> runCatching { phone.start(apart) { if (it == last) throw Ended() } }.exceptionOrNull() }
                died.filterNotNull().forEach { if (it !is Ended) throw it }
                phone.start(apart)
                val here = "apart $apart, ended at $first and $second"
                val files = phone.files()
                assertTrue(files == OLD || files == after(apart), "$here: $files")
                assertEquals(files != OLD, phone.told > 0, "$here: ${phone.told}")
                assertEquals(RestoreFiles.Result.NONE, phone.start(apart), here)
                assertEquals(files to emptyList(), phone.files() to phone.left(), here)
                ended = died[0] != null
                if (died[1] == null) break
            }
            if (!ended) break
        }
        assertTrue(lives > 300, "$lives")
    }

    @Test
    fun `what can't be done is undone, and says why`() {
        for (apart in listOf(false, true)) for (first in 1..200) {
            val phone = Phone("$apart$first")
            var failed = false
            val result = phone.start(apart) { if (it == first) { failed = true; throw IOException("No space left on device") } }
            val files = phone.files()
            assertEquals(if (result == RestoreFiles.Result.INSTALLED) after(apart) else OLD, files, "apart $apart, change $first: $result")
            if (result == RestoreFiles.Result.ROLLED_BACK) assertNotNull(phone.failure)
            assertEquals(RestoreFiles.Result.NONE, phone.start(apart))
            assertEquals(files to emptyList(), phone.files() to phone.left())
            if (!failed) break
        }
    }

    /** With half of its files in place it must not open: it would make new ones for the rest. */
    @Test
    fun `while nothing can be written it doesn't go on, and nothing is lost`() {
        for (first in 1..200) {
            val phone = Phone("$first")
            var failed = false
            val broken = runCatching { phone.start { if (it >= first) { failed = true; throw IOException("Read-only file system") } } }
            if (broken.isSuccess) assertTrue(phone.files().let { it == OLD || it == after(false) }, "change $first")
            phone.start()
            assertTrue(phone.files().let { it == OLD || it == after(false) }, "change $first, afterwards: ${phone.files()}")
            phone.start()
            assertEquals(emptyList(), phone.left(), "change $first")
            if (!failed) return
        }
    }

    @Test
    fun `nothing is copied, for a phone may have no room for the same once more`() {
        val phone = Phone("phone")
        val key = phone.key("waits/restore/databases/health.db")
        assertEquals(RestoreFiles.Result.INSTALLED, phone.start())
        assertEquals(key, phone.key("databases/health.db"))
        assertEquals(after(false), phone.files())
    }

    @Test
    fun `an app that ends in what goes with the files does that again`() {
        val phone = Phone("phone")
        assertTrue(runCatching { phone.start(installed = { throw Ended() }) }.exceptionOrNull() is Ended)
        assertEquals(0, phone.told)
        assertEquals(RestoreFiles.Result.INSTALLED, phone.start())
        assertEquals(1, phone.told)
        assertEquals(after(false), phone.files())
    }

    @Test
    fun `without a confirmation nothing is touched`() {
        val phone = Phone("phone")
        File(root, "phone/waits/restore/.ready").delete()
        assertEquals(RestoreFiles.Result.NONE, phone.start())
        assertEquals(OLD, phone.files())
    }

    private companion object {
        /** `gone` is only here, `made` only in the backup, and the key is none of its business. */
        val OLD = mapOf(
            "databases/health.db" to "old history", "files/gone.json" to "old", "files/codes/a" to "old a", "files/codes/b" to "old b",
            "shared_prefs/key.xml" to "keep",
        )
        val NEW = mapOf("databases/health.db" to "new history", "datastore/made" to "new", "files/codes/b" to "new b", "files/codes/c" to "new c")
        val PATHS = listOf("databases/health.db", "files/gone.json", "datastore/made", "files/codes")

        /** What isn't in the backup goes if [all] paths are asked for, and stays if it is only those that the backup has. */
        fun after(all: Boolean) = NEW + OLD.filterKeys { it == "shared_prefs/key.xml" || (it == "files/gone.json" && !all) }
    }
}
