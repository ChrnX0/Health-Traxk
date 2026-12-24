package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.KeptRecording.Step
import kotlin.test.Test
import kotlin.test.assertEquals

class KeptRecordingTest {
    /** 6:40, 7 hours after falling asleep. */
    private val awake = 1_798_105_200L
    private val asleep = awake - 7 * 3600
    private val unfinished = RecordingHead(finished = false, asleep = asleep, awake = awake)
    private val finished = unfinished.copy(finished = true)

    private fun minutes(n: Int) = n * 60L

    private fun kept(head: RecordingHead?, at: Long, again: Boolean = false) =
        KeptRecording(recordingId(asleep - 600), band = 1, head = head, size = 900_000, keptAt = at, again = again)

    @Test
    fun `the band is told of a finished one, which it then deletes`() =
        assertEquals(Step.CONFIRM, kept(finished, at = awake + minutes(70)).next(now = awake + minutes(70)))

    @Test
    fun `an unfinished one is fetched again once the band has had the time to close it`() {
        val early = kept(unfinished, at = awake + minutes(5))
        assertEquals(Step.WAIT, early.next(now = awake + minutes(5)))
        assertEquals(Step.WAIT, early.next(now = awake + minutes(64)))
        assertEquals(Step.FETCH, early.next(now = awake + minutes(65)))
        assertEquals(Step.FETCH, early.next(now = awake + minutes(400 * 1440)))
    }

    /** Asks every minute for [days], keeping what comes each time with nothing new in it, until the band is told. The minutes since waking. */
    private fun fetches(head: RecordingHead, first: Long, days: Int): Pair<List<Long>, Long?> {
        val times = ArrayList<Long>()
        var kept = kept(head, first)
        for (now in first..awake + days * 86_400L step 60) when (kept.next(now)) {
            Step.WAIT -> Unit
            Step.CONFIRM -> return times to (now - awake) / 60
            Step.FETCH -> {
                times += (now - awake) / 60
                kept = kept(head, now, again = true)
                if (kept.next(now) == Step.CONFIRM) return times to (now - awake) / 60
            }
        }
        return times to null
    }

    @Test
    fun `one the band never closes is fetched less and less often, and is over when a day later it brings nothing new`() {
        // Whoever went back to sleep has the recording go on. One that was switched off is closed only when the band restarts.
        val (times, told) = fetches(unfinished, first = awake + minutes(5), days = 30)
        assertEquals(listOf(65L, 130, 260, 520, 1040, 2080), times)
        assertEquals(2080, told)
    }

    @Test
    fun `one that brought something new isn't over, however old`() {
        val old = kept(unfinished, at = awake + minutes(3 * 1440))
        assertEquals(Step.WAIT, old.next(now = awake + minutes(3 * 1440)))
        assertEquals(Step.FETCH, old.next(now = awake + minutes(4 * 1440)))
        assertEquals(Step.CONFIRM, kept(unfinished, at = awake + minutes(4 * 1440), again = true).next(now = awake + minutes(4 * 1440)))
    }

    @Test
    fun `one that is still open a day after waking is left so, and only then`() {
        assertEquals(listOf(false, false, true, true), listOf(5, 1439, 1440, 9000).map { kept(unfinished, at = awake + minutes(it)).leftOpen })
        assertEquals(false, kept(finished, at = awake + minutes(9000)).leftOpen)
        // Cut before it says when: a day from when the recording began.
        assertEquals(listOf(false, true), listOf(1439, 1440).map { kept(null, at = asleep - 600 + minutes(it)).leftOpen })
    }

    @Test
    fun `whoever wakes a second time is waited for from then on`() {
        val again = kept(unfinished.copy(awake = awake + minutes(90)), at = awake + minutes(95))
        assertEquals(Step.WAIT, again.next(now = awake + minutes(154)))
        assertEquals(Step.FETCH, again.next(now = awake + minutes(155)))
    }

    @Test
    fun `one cut before it says when goes by when the recording began`() {
        for (head in listOf(null, unfinished.copy(awake = null))) {
            val began = asleep - 600
            assertEquals(Step.WAIT, kept(head, at = began + minutes(500)).next(now = began + minutes(999)))
            assertEquals(Step.FETCH, kept(head, at = began + minutes(500)).next(now = began + minutes(1000)))
            assertEquals(Step.CONFIRM, kept(head, at = began + minutes(1440), again = true).next(now = began + minutes(1440)))
        }
    }

    @Test
    fun `a band with the wrong date doesn't put it off for good, nor has it fetched all day`() {
        val at = awake
        val ahead = unfinished.copy(asleep = awake + 900 * 86_400L, awake = awake + 901 * 86_400L)
        assertEquals(Step.WAIT, kept(ahead, at).next(now = at + minutes(1439)))
        assertEquals(Step.FETCH, kept(ahead, at).next(now = at + minutes(1440)))
        assertEquals(Step.CONFIRM, kept(ahead, at + minutes(1440), again = true).next(now = at + minutes(1440)))
    }

    @Test
    fun `a phone whose clock went back doesn't wait for it to catch up`() =
        assertEquals(Step.FETCH, kept(unfinished, at = awake + 30 * 86_400L).next(now = awake + minutes(120)))
}
