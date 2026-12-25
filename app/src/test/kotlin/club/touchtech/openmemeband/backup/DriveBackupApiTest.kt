package club.touchtech.openmemeband.backup

import java.io.File
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Uploads against a pretend Drive that keeps files in memory. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class DriveBackupApiTest {
    @get:Rule val pretend = PretendDrive()
    private val drive get() = pretend.files
    private val dir = RuntimeEnvironment.getApplication().cacheDir

    private fun archive(size: Int) = File(dir, "a.zip").apply { writeBytes(Random(size).nextBytes(size)) }

    private fun open(archive: File, own: String? = null) = runBlocking { DriveBackupApi.open("t", archive.length(), own) }

    private fun send(address: String, archive: File, begun: Boolean, going: (Long) -> Unit = {}) =
        runBlocking { DriveBackupApi.send("t", address, archive, begun, going) }

    /** Sends it all in one go. The id is that of the copy it went to. */
    private fun upload(archive: File, own: String?): String = send(open(archive, own), archive, begun = false).id

    @Test fun `a fresh installation leaves the copy it finds alone`() {
        drive["old"] = ByteArray(200_000)
        val own = upload(archive(900), own = null)
        assertEquals(mapOf("old" to 200_000, own to 900), drive.mapValues { it.value.size })
    }

    @Test fun `the same installation updates its own copy`() {
        val own = upload(archive(1_000), own = null)
        assertEquals(own, upload(archive(1_200), own))
        assertEquals(mapOf(own to 1_200), drive.mapValues { it.value.size })
    }

    @Test fun `a much smaller archive doesn't replace even its own copy`() {
        val own = upload(archive(10_000), own = null)
        val after = upload(archive(900), own)
        assertEquals(mapOf(own to 10_000, after to 900), drive.mapValues { it.value.size })
    }

    @Test fun `an own copy that is gone from Drive is made again`() {
        val own = upload(archive(900), own = "gone")
        assertEquals(setOf(own), drive.keys)
    }

    @Test fun `what Drive already has isn't sent again`() {
        val archive = archive(300_000)
        val address = open(archive)
        pretend.cutAfter = 100_000
        assertThrows(IOException::class.java) { send(address, archive, begun = false) }
        val told = mutableListOf<Long>()
        val saved = send(address, archive, begun = true, told::add)
        assertArrayEquals(archive.readBytes(), drive.getValue(saved.id))
        // Of 100,000 bytes it kept 97 pieces.
        assertEquals(99_328L, told.first())
        assertEquals(300_000L, told.last())
        assertEquals(100_000L + 300_000 - 99_328, pretend.received)
    }

    @Test fun `a copy that Drive takes in parts gets there whole`() {
        val archive = archive(300_000)
        pretend.keepsAtOnce = 70_000
        val id = upload(archive, own = null)
        assertArrayEquals(archive.readBytes(), drive.getValue(id))
        pretend.keepsAtOnce = 0
        val failure = assertThrows(IOException::class.java) { upload(archive, own = null) }
        assertTrue("$failure", failure !is DriveBackupApi.HttpFailure)
    }

    @Test fun `a copy that was all there when the network fell isn't sent again`() {
        val archive = archive(9_000)
        val address = open(archive)
        pretend.answerLost = true
        assertThrows(IOException::class.java) { send(address, archive, begun = false) }
        val saved = send(address, archive, begun = true)
        assertEquals("new0", saved.id)
        assertEquals(9_000L, pretend.received)
    }

    @Test fun `any copy can be downloaded`() {
        drive["old"] = "one".toByteArray()
        drive["new"] = "two".toByteArray()
        assertEquals(listOf("new", "old"), runBlocking { DriveBackupApi.copies("t") }.map { it.id })
        val target = File(dir, "down.zip")
        runBlocking { DriveBackupApi.download("t", "old", target) }
        assertArrayEquals("one".toByteArray(), target.readBytes())
    }

    @Test fun `a full Drive and a rate limit are not a sign-in problem`() {
        fun issue(code: Int, reason: String): DriveBackup.Issue {
            pretend.refusal = code to reason
            return assertThrows(DriveBackupApi.HttpFailure::class.java) { runBlocking { DriveBackupApi.copies("t") } }.issue
        }
        assertEquals(DriveBackup.Issue.STORAGE_FULL, issue(403, "storageQuotaExceeded"))
        assertEquals(DriveBackup.Issue.CONNECTION, issue(403, "userRateLimitExceeded"))
        assertEquals(DriveBackup.Issue.AUTHORIZATION, issue(403, "insufficientPermissions"))
        assertEquals(DriveBackup.Issue.AUTHORIZATION, issue(401, "authError"))
        assertEquals(DriveBackup.Issue.CONNECTION, issue(500, "backendError"))
    }
}
