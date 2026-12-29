package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.sound.HeardMinute
import club.touchtech.openmemeband.protocol.sound.HeardSound
import club.touchtech.openmemeband.protocol.sound.NoiseSource
import club.touchtech.openmemeband.protocol.sound.SoundKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the phone heard at night, in the database. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthStoreSoundsTest {
    private lateinit var store: HealthStore

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private fun minute(number: Int, vararg sounds: HeardSound, heard: Int = HeardMinute.QUARTERS, bed: Long = BED) =
        HeardMinute(bed + number * 60, if (heard == 0) null else -70, heard, sounds.toList())

    /** Four snores in 12.8 seconds, and a cough. */
    private val snored = List(4) { HeardSound(SoundKind.SNORE, 12 * it, 4, 15 + it) } + HeardSound(SoundKind.COUGH, 100, 2, 30)

    private fun put(vararg minutes: HeardMinute, start: Long = BED) = store.putHeard(start, TZ, 1, minutes.toList())

    private fun night(start: Long = BED, minutes: Int, heard: Int = minutes * 60, snored: Int = 0, coughs: Int = 0, ended: ListeningEnd = ListeningEnd.CUT) =
        Listening(start, start + minutes * 60, TZ, 1, ended, heard, snored, coughs)

    @Test
    fun `a night comes back as it was heard`() {
        val minutes = arrayOf(
            minute(0, *snored.toTypedArray()), minute(1, heard = 0), minute(2, HeardSound(SoundKind.NOISE, 5, 9, 40, NoiseSource.DOG), HeardSound(SoundKind.VOICE, 30, 20, 11), heard = 120),
        )
        put(*minutes)
        assertEquals(minutes.toList(), store.minutesHeard(BED))
        assertEquals(listOf(night(minutes = 3, heard = 90, snored = 13, coughs = 1)), store.listenings())
        store.endListening(BED, ListeningEnd.UP)
        assertEquals(ListeningEnd.UP, store.listenings().single().ended)
    }

    @Test
    fun `cut at any minute, a night has the sums of what was heard until then`() {
        for (number in 0..3) {
            put(minute(number, *snored.toTypedArray()))
            // Between the snores of one minute and those of the next go more than 12 seconds.
            assertEquals(listOf(night(minutes = number + 1, snored = Math.round((number + 1) * 12.8f), coughs = number + 1)), store.listenings())
        }
        // Snores that go on from one minute to the next are of one time of snoring, which no sum of minutes told by themselves would know.
        put(minute(4, *List(16) { HeardSound(SoundKind.SNORE, 12 * it, 4, 9) }.toTypedArray()), minute(5, *List(16) { HeardSound(SoundKind.SNORE, 12 * it, 4, 9) }.toTypedArray()))
        assertEquals(51 + 60 + 59, store.listenings().single().snored)
    }

    @Test
    fun `the screens hear of a night when it is over, and not each minute`() {
        val before = store.changes.value
        put(minute(0))
        put(minute(1))
        assertEquals(before, store.changes.value)
        store.endListening(BED, ListeningEnd.ASKED)
        assertEquals(before + 1, store.changes.value)
    }

    @Test
    fun `each minute belongs to one listening, even when the clock goes back`() {
        put(minute(0), minute(1, *snored.toTypedArray()))
        // The clock was put back by two minutes, and it was asked to listen again.
        put(minute(1, heard = 60), minute(2), start = BED + 60)
        assertEquals(listOf(night(BED + 60, 2, heard = 75), night(minutes = 2, snored = 13, coughs = 1)), store.listenings())
        assertEquals(2, store.minutesHeard(BED).size)
        assertEquals(listOf(60, 240), store.minutesHeard(BED + 60).map { it.heard })
        // The same minute told twice of one listening: what was heard first stays.
        put(minute(1, heard = 3))
        assertEquals(240, store.minutesHeard(BED).last().heard)
    }

    @Test
    fun `deleted while it goes on, a night is there again with what is heard from then on`() {
        put(minute(0, *snored.toTypedArray()))
        store.endListening(BED - 86_400, ListeningEnd.ASKED)
        assertEquals(1, store.deleteSoundRange(BED, BED))
        assertEquals(emptyList<Listening>(), store.listenings())
        put(minute(1))
        assertEquals(listOf(night(minutes = 2, heard = 60)), store.listenings())
    }

    @Test
    fun `deleting a period takes the nights that began in it whole, and no other`() {
        val nights = List(3) { BED + it * 86_400L }
        nights.forEach { bed -> put(minute(0, bed = bed), minute(400, bed = bed), start = bed) }
        val before = store.changes.value
        assertEquals(0, store.countSoundRange(nights[1] + 1, nights[2] - 1))
        assertEquals(0, store.deleteSoundRange(nights[1] + 1, nights[2] - 1))
        assertEquals(before, store.changes.value)
        assertEquals(2, store.countSoundRange(nights[0], nights[1]))
        assertEquals(2, store.deleteSoundRange(nights[0], nights[1]))
        assertEquals(before + 1, store.changes.value)
        assertEquals(listOf(nights[2]), store.listenings().map { it.start })
        assertEquals(listOf(0, 0, 2), nights.map { store.minutesHeard(it).size })
    }

    @Test
    fun `the nights of some hours are the ones that touch them`() {
        put(minute(0), minute(99))
        assertEquals(1, store.listeningsIn(BED - 3_600, BED + 1).size)
        assertEquals(0, store.listeningsIn(BED - 3_600, BED).size)
        assertEquals(1, store.listeningsIn(BED + 5_999, BED + 9_000).size)
        assertEquals(0, store.listeningsIn(BED + 6_000, BED + 9_000).size)
    }

    private companion object {
        const val BED = 1_798_340_000L
        const val TZ = -10_800
    }
}
