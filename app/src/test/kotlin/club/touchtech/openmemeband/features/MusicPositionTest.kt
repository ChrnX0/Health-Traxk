package club.touchtech.openmemeband.features

import android.media.session.PlaybackState
import club.touchtech.openmemeband.protocol.features.NowPlaying
import club.touchtech.openmemeband.protocol.features.PlayState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun `only a jump is sent again, not the track moving on`() {
        fun at(seconds: Int, state: PlayState = PlayState.PLAYING) = NowPlaying(state = state, title = "x", volumePercent = 50, positionSeconds = seconds)
        assertFalse(MusicControl.jumped(at(30), at(50), 20_000))
        assertFalse(MusicControl.jumped(at(30, PlayState.PAUSED), at(30, PlayState.PAUSED), 60_000))
        assertTrue("moved ahead", MusicControl.jumped(at(30), at(120), 1_000))
        assertTrue("back to the start", MusicControl.jumped(at(90, PlayState.PAUSED), at(0, PlayState.PAUSED), 1_000))
    }
}
