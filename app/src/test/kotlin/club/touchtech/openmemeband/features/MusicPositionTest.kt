package club.touchtech.openmemeband.features

import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A player says the position when something changes, not every second. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class MusicPositionTest {
    private fun state(state: Int, speed: Float = 1f) = PlaybackState.Builder().setState(state, 30_000, speed, 1_000_000).build()

    @Test
    fun `while playing the time since the last update counts`() {
        assertEquals(50_000, MusicControl.positionAt(state(PlaybackState.STATE_PLAYING), 1_020_000))
        assertEquals("a podcast at 1.5x", 60_000, MusicControl.positionAt(state(PlaybackState.STATE_PLAYING, 1.5f), 1_020_000))
    }

    @Test
    fun `paused it stays where it stopped`() {
        assertEquals(30_000, MusicControl.positionAt(state(PlaybackState.STATE_PAUSED, 0f), 1_020_000))
    }
}
