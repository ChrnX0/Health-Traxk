package club.touchtech.openmemeband.protocol.backup

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackupFormatTest {
    @Test
    fun `older checksummed backups remain checked and newer versions are rejected`() {
        assertTrue(BackupFormat.supports(1))
        assertFalse(BackupFormat.requiresChecksums(1))
        assertTrue(BackupFormat.supports(2))
        assertTrue(BackupFormat.requiresChecksums(2))
        assertTrue(BackupFormat.supports(3))
        assertTrue(BackupFormat.requiresChecksums(3))
        assertFalse(BackupFormat.supports(0))
        assertFalse(BackupFormat.supports(4))
    }
}
