package club.touchtech.openmemeband.health

import android.app.Application
import android.database.sqlite.SQLiteFullException
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A change to the history that waits for room would bring back what is deleted meanwhile. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocalRecordsOwedTest {
    @Test
    fun `nothing of the history is deleted while a change still waits for room`() {
        val app = RuntimeEnvironment.getApplication()
        val store = HealthStore.get(app)
        var full = true
        store.owed.make { if (full) throw SQLiteFullException("no room") }
        val records = LocalRecords(app, store)
        assertThrows(SQLiteFullException::class.java) { records.delete(RecordKind.SLEEP, RecordTime.ALL) }
        full = false
        records.delete(RecordKind.SLEEP, RecordTime.ALL)
    }
}
