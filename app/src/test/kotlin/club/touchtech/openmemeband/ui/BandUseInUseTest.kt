package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.health.bandNumber
import club.touchtech.openmemeband.health.usage
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the band notes of its own use, from the wrist to the page. */
class BandUseInUseTest : RealUse() {
    private val now = System.currentTimeMillis() / 1000

    private fun kept() = app.features.health.store.let { it.usage(it.bandNumber(SimulatedBand.ADDRESS), now - 10 * 86_400, now + 86_400) }

    @Test
    fun `a band that was read tells what it noted of its own use`() {
        band.memory.add(now - 600, BandMinute(steps = 40, heartRate = 70))
        band.diary.files += listOf("1,18,${now - 7_200},0", "1,17,${now - 3_600},0")
        band.diary.files += listOf("1,5,${now - 1_800},6")
        use()
        assertTrue("it wasn't asked: ${band.commands}", await { band.diary.files.isEmpty() })
        assertTrue("not kept: ${kept()}", await { kept().size == 3 })
        assertTrue("it still says that nobody saw it work", await { BandListKeys.USAGE in app.features.settingMemory.records.value.proven })
    }
}
