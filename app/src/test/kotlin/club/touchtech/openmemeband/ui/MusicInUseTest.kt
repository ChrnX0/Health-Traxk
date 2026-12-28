package club.touchtech.openmemeband.ui

import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import club.touchtech.openmemeband.features.mediaApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowMediaSessionManager

/** What plays on the phone, as the wrist shows it while the app is used. */
class MusicInUseTest : RealUse() {
    private fun switch(on: Boolean) = runBlocking { app.features.update { it.copy(musicOn = on) } }

    private fun plays(title: String) = mediaApp(app, "com.example.music").also {
        shadowOf(it).setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).build())
        shadowOf(it).setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
        shadowOf(app.getSystemService(MediaSessionManager::class.java)).addController(it)
    }

    @After
    fun noPlayers() = ShadowMediaSessionManager.reset()

    /** The band would go on showing the last song for good, with buttons that do nothing. */
    @Test
    fun `switched off, the song leaves the wrist, and comes back with the switch`() {
        plays("Ballad")
        use()
        app.features.music.onListenerConnected()
        assertTrue("the wrist shows ${band.music.song}", await { band.music.song.run { playing && title == "Ballad" } })

        switch(on = false)
        assertTrue("switched off, the wrist still shows it", await { band.music.song.state == 0 })
        settle(2_000)
        band.music.open()
        settle(2_000)
        assertTrue("its page opened, the wrist shows ${band.music.song}", band.music.song.state == 0)

        switch(on = true)
        assertTrue("switched on, the wrist shows nothing", await { band.music.song.run { playing && title == "Ballad" } })
    }
}
