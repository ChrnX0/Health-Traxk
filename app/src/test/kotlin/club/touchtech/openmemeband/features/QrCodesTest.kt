package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The saved codes, from file to list and back. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class QrCodesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun clean() {
        File(context.filesDir, "qr_codes.json").delete()
    }

    private fun TestScope.codes() =
        QrCodes(context, BandAppLink(FakeBandLink(), backgroundScope, MutableStateFlow(null)), backgroundScope, StandardTestDispatcher(testScheduler))

    @Test
    fun `a damaged code costs only itself`() = runTest {
        File(context.filesDir, "qr_codes.json").writeText(
            """{"codes":[{"id":"a","name":"Gym","text":"A1","format":"QR_CODE"},{"id":"b","name":"Broken"},7,{"id":"c","name":"Plane","text":"C3","format":"QR_CODE","rev":2}]}""",
        )
        codes().apply {
            runCurrent()
            assertEquals(listOf("Gym", "Plane"), codes.value.map { it.name })
            add("New", "D4", "QR_CODE")
            runCurrent()
        }
        assertEquals(listOf("Gym", "Plane", "New"), codes().also { runCurrent() }.codes.value.map { it.name })
    }

    @Test
    fun `a file that can't be read is kept aside, not written over`() = runTest {
        File(context.filesDir, "qr_codes.json").writeText("""{"codes":[{"id":"a","na""")
        codes().apply { runCurrent(); add("New", "D4", "QR_CODE"); runCurrent() }
        assertEquals("""{"codes":[{"id":"a","na""", File(context.filesDir, "qr_codes.json.damaged").readText())
    }

    @Test
    fun `a code added while the file is still being read doesn't replace the ones in it`() = runTest {
        codes().apply {
            runCurrent()
            add("Gym", "A1", "QR_CODE")
            add("Plane", "B2", "QR_CODE")
            runCurrent()
        }
        // The app opens again, by sharing a code to it.
        val again = codes()
        again.add("Shared", "C3", "QR_CODE")
        runCurrent()
        assertEquals(listOf("Gym", "Plane", "Shared"), again.codes.value.map { it.name })
        assertEquals(listOf("Gym", "Plane", "Shared"), codes().also { runCurrent() }.codes.value.map { it.name })
    }
}
