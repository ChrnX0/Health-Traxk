package club.touchtech.openmemeband.health

import android.content.Context
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What was sent to an assistant, and when. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class AssistantHistoryStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val file get() = File(context.filesDir, "assistant_log.json")

    @Test
    fun `each request is told, those of an older version too`() {
        file.writeText("""[{"ts":100,"provider":"Old one","model":"m1","includedDates":true,"category":"sleep_session"}]""")
        val asked = SleepAssistantProvider.entries.first { it.usesSleepReport }
        AssistantHistoryStore.record(context, asked, "m2", includedDates = false, comparison = true)
        val (new, old) = AssistantHistoryStore.list(context)
        assertEquals(AssistantHistoryStore.Entry(100, "Old one", "m1", includedDates = true, category = AssistantHistoryStore.CATEGORY_SLEEP), old)
        assertEquals(old.copy(new.timestampMillis, asked.label, "m2", includedDates = false, category = AssistantHistoryStore.CATEGORY_COMPARISON), new)

        AssistantHistoryStore.prune(context, oldest = 101)
        assertEquals(listOf(new), AssistantHistoryStore.list(context))
        AssistantHistoryStore.clear(context)
        assertFalse(file.exists())
        assertTrue(AssistantHistoryStore.list(context).isEmpty())
    }

    @Test
    fun `only the newest hundred are kept`() {
        val asked = SleepAssistantProvider.entries.first()
        repeat(105) { AssistantHistoryStore.record(context, asked, "$it", includedDates = false) }
        assertEquals((104 downTo 5).map(Int::toString), AssistantHistoryStore.list(context).map { it.model })
    }
}
