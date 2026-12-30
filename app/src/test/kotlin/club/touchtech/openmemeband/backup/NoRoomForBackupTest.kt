package club.touchtech.openmemeband.backup

import android.app.Application
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What becomes of a backup, and of the file that was chosen for it, when the phone is full. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NoRoomForBackupTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val full = IOException("write failed", IllegalStateException("write failed: ENOSPC (No space left on device)"))
    private val chosen = Uri.parse("content://files/backup.zip")
    private lateinit var documents: ChosenDocuments

    @Before
    fun begin() {
        documents = ChosenDocuments.begin()
    }

    private fun holds(text: String) = shadowOf(app.contentResolver).run {
        registerInputStreamSupplier(chosen) { ByteArrayInputStream(text.toByteArray()) }
        registerOutputStream(chosen, ByteArrayOutputStream())
    }

    @Test
    fun `the file that was made for a backup goes when there is none to put in it`() {
        holds("")
        assertThrows(IOException::class.java) { app.writingTo(chosen) { throw full } }
        assertEquals(listOf(chosen), documents.deleted)
    }

    /** The person may have chosen to go over it. Until it's opened to be written it still is what it was. */
    @Test
    fun `an older backup stays as long as nothing was written over it`() {
        holds("an older backup")
        assertThrows(IOException::class.java) { app.writingTo(chosen) { throw full } }
        assertEquals(emptyList<Uri>(), documents.deleted)
        assertThrows(IOException::class.java) {
            app.writingTo(chosen) { open ->
                open().write(1)
                throw full
            }
        }
        assertEquals(listOf(chosen), documents.deleted)
    }

    @Test
    fun `a backup that is whole stays`() {
        holds("")
        assertEquals(3, app.writingTo(chosen) { open -> open().use { it.write(1) }.let { 3 } })
        assertEquals(emptyList<Uri>(), documents.deleted)
    }

    /** From another phone or from Drive it's fetched first, and the room may run out there already. */
    @Test
    fun `a backup that couldn't be fetched for lack of room isn't called a bad one`() {
        assertEquals(AppBackup.RestoreResult.NoRoom, AppBackup.restoring { throw full })
        assertEquals(AppBackup.RestoreResult.TooNew, AppBackup.restoring { AppBackup.RestoreResult.TooNew })
        assertThrows(UnknownHostException::class.java) { AppBackup.restoring { throw UnknownHostException() } }
    }

    @Test
    fun `a phone without room for the copy isn't a bad connection`() {
        assertEquals(DriveBackup.Issue.NO_ROOM, DriveBackup.issueOf(full))
        assertEquals(DriveBackup.Issue.NO_ROOM, DriveBackup.issueOf(SQLiteFullException("database or disk is full (code 13 SQLITE_FULL)")))
        assertEquals(DriveBackup.Issue.CONNECTION, DriveBackup.issueOf(UnknownHostException()))
    }
}
