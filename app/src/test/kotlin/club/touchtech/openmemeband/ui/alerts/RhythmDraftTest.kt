package club.touchtech.openmemeband.ui.alerts

import club.touchtech.openmemeband.protocol.features.VibrationSegment
import club.touchtech.openmemeband.protocol.features.VibrationStrength
import club.touchtech.openmemeband.protocol.features.VibrationStrength.LIGHT
import club.touchtech.openmemeband.protocol.features.VibrationStrength.MEDIUM
import club.touchtech.openmemeband.protocol.features.VibrationStrength.STRONG
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What a finger on the pad, or the buttons under it, turn into. */
class RhythmDraftTest {
    private val empty = RhythmDraft()

    private fun on(ms: Int, strength: VibrationStrength = STRONG) = VibrationSegment(ms, strength)
    private fun pause(ms: Int) = VibrationSegment(ms, null)

    @Test
    fun `a hold makes a stretch, and the time between two holds a pause`() {
        val draft = empty.press(STRONG, 1_000).release(1_230).press(LIGHT, 1_530).release(1_640)
        assertEquals(listOf(on(250), pause(300), on(100, LIGHT)), draft.segments)
        assertEquals(650, draft.totalMs)
    }

    @Test
    fun `a quick tap still lasts long enough to be felt`() {
        assertEquals(listOf(on(50)), empty.press(STRONG, 1_000).release(1_004).segments)
    }

    @Test
    fun `stopping to think between two holds costs two seconds at most`() {
        val draft = empty.press(STRONG, 0).release(200).press(STRONG, 9_200).release(9_400)
        assertEquals(listOf(on(200), pause(2_000), on(200)), draft.segments)
    }

    @Test
    fun `sliding to another strength goes on without a pause`() {
        val draft = empty.press(STRONG, 0).press(LIGHT, 300).press(LIGHT, 400).release(800)
        assertEquals(listOf(on(300), on(500, LIGHT)), draft.segments)
    }

    @Test
    fun `a hold stops counting at five seconds`() {
        assertEquals(listOf(on(5_000)), empty.press(STRONG, 0).release(8_000).segments)
    }

    @Test
    fun `the last hold gets what is left of the ten seconds, and nothing comes after it`() {
        val draft = empty.press(STRONG, 0).release(5_000).press(STRONG, 5_500).release(10_500)
        assertEquals(listOf(on(5_000), pause(500), on(4_500)), draft.segments)
        assertTrue(draft.full)
        assertEquals(draft.segments, draft.press(STRONG, 11_000).release(12_000).segments)
        assertEquals(draft.segments, draft.add(200, STRONG).segments)
    }

    @Test
    fun `a pause near the end leaves room for the stretch after it`() {
        val draft = empty.press(STRONG, 0).release(5_000).press(STRONG, 5_100).release(9_600).press(STRONG, 11_600).release(11_900)
        assertEquals(listOf(on(5_000), pause(100), on(4_500), pause(350), on(50)), draft.segments)
        assertEquals(10_000, draft.totalMs)
    }

    @Test
    fun `sliding when the time is up ends the rhythm`() {
        val draft = empty.press(STRONG, 0).release(5_000).press(STRONG, 5_050).press(LIGHT, 11_000).release(12_000)
        assertEquals(listOf(on(5_000), pause(50), on(4_950)), draft.segments)
    }

    @Test
    fun `what is being held shows before it ends`() {
        val held = empty.press(MEDIUM, 1_000)
        assertEquals(listOf(on(400, MEDIUM)), held.at(1_400))
        assertEquals(MEDIUM, held.held)
        assertNull(held.release(1_400).held)
    }

    @Test
    fun `letting go of nothing changes nothing`() {
        assertEquals(empty, empty.release(500))
    }

    @Test
    fun `stretches from the buttons get a gap between them`() {
        assertEquals(listOf(on(200), pause(150), on(600, LIGHT)), empty.add(200, STRONG).add(600, LIGHT).segments)
    }

    @Test
    fun `a pause never comes first, and grows when added again`() {
        assertEquals(emptyList<VibrationSegment>(), empty.add(300, null).segments)
        assertEquals(listOf(on(200), pause(600), on(200)), empty.add(200, STRONG).add(300, null).add(300, null).add(200, STRONG).segments)
    }

    @Test
    fun `a pause stops growing at five seconds, the most the band takes`() {
        val draft = (1..20).fold(empty.add(200, STRONG)) { so, _ -> so.add(300, null) }
        assertEquals(listOf(on(200), pause(5_000)), draft.segments)
    }

    @Test
    fun `a hold after a stretch from the buttons gets the same gap, however long it took`() {
        assertEquals(listOf(on(200), pause(150), on(100)), empty.add(200, STRONG).press(STRONG, 50_000).release(50_100).segments)
    }

    @Test
    fun `a hold after a pause from the buttons starts right there`() {
        assertEquals(listOf(on(200), pause(300), on(100)), empty.add(200, STRONG).add(300, null).press(STRONG, 50_000).release(50_100).segments)
    }

    @Test
    fun `taking back the last stretch takes the pause before it too`() {
        val draft = empty.add(200, STRONG).add(600, STRONG)
        assertEquals(listOf(on(200)), draft.withoutLast().segments)
        assertEquals(emptyList<VibrationSegment>(), draft.withoutLast().withoutLast().withoutLast().segments)
        assertEquals(draft.segments, draft.add(300, null).withoutLast().segments)
    }

    @Test
    fun `there is room for fifty stretches and pauses`() {
        val draft = (1..40).fold(empty) { so, _ -> so.add(50, STRONG) }
        assertEquals(49, draft.segments.size)
        assertEquals(on(50), draft.segments.last())
        assertTrue(draft.full)
    }

    @Test
    fun `a draft is the same after being put away as numbers`() {
        val draft = empty.press(LIGHT, 0).release(200).add(300, null).add(600, MEDIUM)
        assertEquals(draft.segments, RhythmDraft.of(draft.toNumbers()).segments)
    }
}
