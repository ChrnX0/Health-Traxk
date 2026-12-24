package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.BandAlertKind.HIGH_HEART_RATE
import club.touchtech.openmemeband.protocol.activity.BandAlertKind.HIGH_STRESS
import club.touchtech.openmemeband.protocol.activity.BandAlertKind.IRREGULAR_RHYTHM
import club.touchtech.openmemeband.protocol.activity.BandAlertKind.LOW_HEART_RATE
import club.touchtech.openmemeband.protocol.activity.BandAlertKind.LOW_SPO2
import kotlin.test.Test
import kotlin.test.assertEquals

class AlertEpisodesTest {
    /** 14:02:05 on 20 December 2026 in São Paulo. */
    private val start = 1_797_786_125L

    /** What the band kept from [from] to [to] seconds after [start]. */
    private fun kept(from: Int, to: Int, lowest: Int? = 104, highest: Int? = 118, kind: BandAlertKind = HIGH_HEART_RATE, limit: Int? = 100, records: Int = 1) =
        AlertEpisode(kind, start + from, start + to, limit, lowest, highest, records)

    @Test
    fun `an hour of high pulse is one episode, though the band keeps ten minutes of it at a time`() {
        val hour = listOf(kept(0, 600, 104, 118), kept(960, 1_560, 101, 112), kept(1_920, 2_520, 109, 125), kept(2_880, 3_480, 103, 110))
        assertEquals(listOf(kept(0, 3_480, 101, 125, records = 4)), AlertEpisodes.of(hour))
    }

    @Test
    fun `fifteen minutes between two is still the same episode, a second more is another`() {
        // The band waits 5 minutes after keeping one, and its next reading can take 10 more.
        assertEquals(listOf(kept(0, 1_800, records = 2)), AlertEpisodes.of(listOf(kept(0, 600), kept(1_500, 1_800))))
        val apart = listOf(kept(0, 600), kept(1_501, 1_800))
        assertEquals(apart, AlertEpisodes.of(apart))
    }

    @Test
    fun `each kind has its own episodes, in the order they began`() {
        val mixed = listOf(
            kept(0, 600, 74, 79, LOW_SPO2, 80),
            kept(300, 900, 82, 91, HIGH_STRESS, 80),
            kept(960, 1_560, 73, 78, LOW_SPO2, 80),
            kept(1_000, 1_600, 81, 95, HIGH_STRESS, 80),
            kept(1_700, 1_900, null, null, IRREGULAR_RHYTHM, null),
        )
        assertEquals(
            listOf(
                kept(0, 1_560, 73, 79, LOW_SPO2, 80, records = 2),
                kept(300, 1_600, 81, 95, HIGH_STRESS, 80, records = 2),
                kept(1_700, 1_900, null, null, IRREGULAR_RHYTHM, null),
            ),
            AlertEpisodes.of(mixed),
        )
    }

    @Test
    fun `a limit changed in between begins another episode`() {
        val changed = listOf(kept(0, 600, 101, 109, limit = 100), kept(960, 1_560, 111, 119, limit = 110))
        assertEquals(changed, AlertEpisodes.of(changed))
    }

    @Test
    fun `an irregular rhythm has no figures to join`() {
        val cut = listOf(kept(0, 200, null, null, IRREGULAR_RHYTHM, null), kept(500, 700, null, null, IRREGULAR_RHYTHM, null))
        assertEquals(listOf(kept(0, 700, null, null, IRREGULAR_RHYTHM, null, records = 2)), AlertEpisodes.of(cut))
    }

    @Test
    fun `an episode ends with the last of it, not with the last to begin`() {
        // Two bands, one on each wrist: the second one kept a piece of what the first one did.
        val two = listOf(kept(0, 3_600, 104, 118), kept(600, 1_200, 99, 130), kept(4_400, 5_000, 102, 111))
        assertEquals(listOf(kept(0, 5_000, 99, 130, records = 3)), AlertEpisodes.of(two))
    }

    @Test
    fun `the order they are read in makes no difference`() {
        val low = kept(100, 700, 44, 48, LOW_HEART_RATE, 50)
        val pieces = listOf(kept(960, 1_560, 101, 112), low, kept(1_920, 2_520, 109, 125), kept(0, 600, 104, 118))
        assertEquals(listOf(kept(0, 2_520, 101, 125, records = 3), low), AlertEpisodes.of(pieces))
        assertEquals(listOf(kept(0, 2_520, 101, 125, records = 3), low), AlertEpisodes.of(pieces.asReversed()))
        val together = listOf(kept(0, 600), kept(0, 600, 82, 91, HIGH_STRESS, 80))
        assertEquals(together, AlertEpisodes.of(together.asReversed()))
    }

    @Test
    fun `joining what is already joined changes nothing`() {
        val twice = AlertEpisodes.of(listOf(kept(0, 600), kept(960, 1_560), kept(9_000, 9_600), kept(9_960, 10_560)))
        assertEquals(listOf(kept(0, 1_560, records = 2), kept(9_000, 10_560, records = 2)), twice)
        assertEquals(twice, AlertEpisodes.of(twice))
        assertEquals(listOf(kept(0, 2_880, records = 4)), AlertEpisodes.of(listOf(twice.first(), kept(1_920, 2_880, records = 2))))
        assertEquals(emptyList(), AlertEpisodes.of(emptyList()))
    }
}
