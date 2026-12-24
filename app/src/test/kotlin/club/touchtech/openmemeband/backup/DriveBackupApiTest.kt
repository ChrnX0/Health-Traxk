package club.touchtech.openmemeband.backup

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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

    private fun archive(size: Int) = File(dir, "a.zip").apply { writeBytes(ByteArray(size) { 'x'.code.toByte() }) }

    @Test fun `a fresh installation leaves the copy it finds alone`() {
        drive["old"] = ByteArray(200_000)
        val own = DriveBackupApi.upload("t", archive(900), own = null)
        assertEquals(mapOf("old" to 200_000, own to 900), drive.mapValues { it.value.size })
    }

    @Test fun `the same installation updates its own copy`() {
        val own = DriveBackupApi.upload("t", archive(1_000), own = null)
        assertEquals(own, DriveBackupApi.upload("t", archive(1_200), own))
        assertEquals(mapOf(own to 1_200), drive.mapValues { it.value.size })
    }

    @Test fun `a much smaller archive doesn't replace even its own copy`() {
        val own = DriveBackupApi.upload("t", archive(10_000), own = null)
        val after = DriveBackupApi.upload("t", archive(900), own)
        assertEquals(mapOf(own to 10_000, after to 900), drive.mapValues { it.value.size })
    }

    @Test fun `an own copy that is gone from Drive is made again`() {
        val own = DriveBackupApi.upload("t", archive(900), own = "gone")
        assertEquals(setOf(own), drive.keys)
    }

    @Test fun `any copy can be downloaded`() {
        drive["old"] = "one".toByteArray()
        drive["new"] = "two".toByteArray()
        assertEquals(listOf("new", "old"), DriveBackupApi.copies("t").map { it.id })
        val target = File(dir, "down.zip")
        DriveBackupApi.download("t", "old", target)
        assertArrayEquals("one".toByteArray(), target.readBytes())
    }

    @Test fun `a full Drive and a rate limit are not a sign-in problem`() {
        fun issue(code: Int, reason: String): DriveBackup.Issue {
            pretend.refusal = code to reason
            return assertThrows(DriveBackupApi.HttpFailure::class.java) { DriveBackupApi.copies("t") }.issue
        }
        assertEquals(DriveBackup.Issue.STORAGE_FULL, issue(403, "storageQuotaExceeded"))
        assertEquals(DriveBackup.Issue.CONNECTION, issue(403, "userRateLimitExceeded"))
        assertEquals(DriveBackup.Issue.AUTHORIZATION, issue(403, "insufficientPermissions"))
        assertEquals(DriveBackup.Issue.AUTHORIZATION, issue(401, "authError"))
        assertEquals(DriveBackup.Issue.CONNECTION, issue(500, "backendError"))
    }
}
