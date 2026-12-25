package club.touchtech.openmemeband.features

import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Looper
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Music
import club.touchtech.openmemeband.ui.bandsettings.NowPlayingViewModel
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaSessionManager
import org.robolectric.util.ReflectionHelpers

/**
 * What is playing is told in two places, the band and the Weather & music screen, and both also command it. JUnit 4, for
 * Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class WhatIsPlayingTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val audio get() = app.getSystemService(AudioManager::class.java)
    private val link = FakeBandLink()
    private lateinit var music: MusicControl
    private lateinit var screen: NowPlayingViewModel

    @Before
    fun watch() {
        music = MusicControl(app, link) { FeatureState() }
        music.start()
        music.onListenerConnected()
        screen = NowPlayingViewModel(app)
        screen.start()
        pass(1_000)
    }

    @After
    fun stop() {
        screen.stop()
        ShadowMediaSessionManager.reset()
    }

    @Test
    fun `another player that starts before the first one stops`() {
        val radio = Player("radio").apply { opens(); says(PlaybackState.STATE_PLAYING, "News"); sounds() }
        val songs = Player("songs").apply { opens() }
        pass(1_000)
        everywhere("News", playing = true)

        songs.says(PlaybackState.STATE_BUFFERING, "Ballad")
        songs.sounds()
        pass(1_000)
        songs.says(PlaybackState.STATE_PLAYING, "Ballad")
        pass(1_000)
        // Android fades the one that lost the sound out for two seconds before it tells it to stop.
        radio.says(PlaybackState.STATE_PAUSED, "News")
        pass(1_000)

        everywhere("Ballad", playing = true)
        press(Music.KEY_TOGGLE)
        assertEquals(listOf("pause") to emptyList<String>(), songs.pressed to radio.pressed)
    }

    @Test
    fun `a player that plays on the television`() {
        val radio = Player("radio").apply { opens(); says(PlaybackState.STATE_PLAYING, "News"); sounds() }
        val songs = Player("songs").apply { opens() }
        radio.says(PlaybackState.STATE_PAUSED, "News")
        pass(1_000)
        everywhere("News", playing = false)

        songs.says(PlaybackState.STATE_PLAYING, "Ballad") // no sound from the phone: Android tells nobody
        pass(1_000)
        everywhere("Ballad", playing = true)

        songs.says(PlaybackState.STATE_PAUSED, "Ballad")
        pass(1_000)
        everywhere("Ballad", playing = false)
        press(Music.KEY_TOGGLE)
        screen.playPause()
        assertEquals(listOf("play", "play") to emptyList<String>(), songs.pressed to radio.pressed)
    }

    @Test
    fun `a player that says where it is five times a second`() {
        val radio = Player("radio").apply { opens(); says(PlaybackState.STATE_PLAYING, "News"); sounds() }
        pass(1_000)
        everywhere("News", playing = true)
        repeat(15) {
            radio.says(PlaybackState.STATE_PLAYING, "Weather", at = it * 200L)
            pass(200)
        }
        everywhere("Weather", playing = true)
    }

    /** The band's letters draw few emojis, and an empty rectangle for each of the others. */
    @Test
    fun `a song named with emojis`() {
        Player("songs").apply { opens(); says(PlaybackState.STATE_PLAYING, "Te Amo ❤️", artist = "Ana 🎶"); sounds() }
        pass(1_000)
        assertEquals("on the band", "Te Amo ♥" to "Ana ♫", band().let { it.title to it.artist })
        assertEquals("on the screen", "Te Amo ❤️" to "Ana 🎶", screen.now.value?.let { it.title to it.artist })
    }

    /** Podcast and radio apps, some of them. Android's own player goes by these names too. */
    @Test
    fun `a player that names it only for a display`() {
        val track = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "").putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, "Episode 12")
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, "The show").build()
        Player("podcasts").apply { opens(); says(PlaybackState.STATE_PLAYING, track); sounds() }
        pass(1_000)
        assertEquals("on the band", "Episode 12" to "The show", band().let { it.title to it.artist })
        assertEquals("on the screen", "Episode 12" to "The show", screen.now.value?.let { it.title to it.artist })
    }

    /** Players that don't know how long it is write 0, -1, or the lowest number there is. */
    @Test
    fun `something with no known end`() {
        val radio = Player("radio").apply { opens() }
        for (length in listOf(0L, -1L, Long.MIN_VALUE + 1)) {
            radio.says(PlaybackState.STATE_PLAYING, MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "News $length").putLong(MediaMetadata.METADATA_KEY_DURATION, length).build(), at = 90_000)
            pass(1_000)
            assertEquals("told as $length", Triple("News $length", 0, 0), band().let { Triple(it.title, it.at, it.length) })
        }
    }

    @Test
    fun `the volume, changed on the phone or on the band`() {
        Player("radio").apply { opens(); says(PlaybackState.STATE_PLAYING, "News"); sounds() }
        pass(1_000)
        turnTo(3)
        assertEquals("20% on the band and on the screen", 20 to 20, band().volume to screen.now.value?.volumePercent)

        music.onBand(Incoming.MediaButton(Music.KEY_VOLUME, 80))
        shadowOf(Looper.getMainLooper()).idle()
        turnTo(audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        assertEquals("80% on the band and on the screen", 80 to 80, band().volume to screen.now.value?.volumePercent)
    }

    private fun turnTo(step: Int) {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
        app.sendBroadcast(Intent("android.media.VOLUME_CHANGED_ACTION"))
        pass(1_000)
    }

    private fun press(key: Int) {
        music.onBand(Incoming.MediaButton(key, null))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun everywhere(title: String, playing: Boolean) {
        assertEquals("on the band", title to playing, band().let { it.title to it.playing })
        assertEquals("on the screen", title to playing, screen.now.value?.let { it.title to it.playing })
    }

    private class OnBand(val title: String?, val artist: String?, val playing: Boolean, val volume: Int?, val at: Int?, val length: Int?)

    private fun band(): OnBand {
        assertTrue("the band was told something", link.sent.isNotEmpty())
        val info = Message(link.sent.last()).message(20)!!.message(1)!!
        return OnBand(info.text(4), info.text(5), info.int(1) == 1, info.int(2), info.int(6), info.int(7))
    }

    /**
     * A media app as Android's MediaSessionService keeps it: the one that last started to play comes first in the list, and
     * who watches the list is told when a player appears and when its sound starts on this phone, never when it says that it
     * plays. [pressed] is what it was asked to do.
     */
    private inner class Player(name: String) {
        val pressed = mutableListOf<String>()
        private var state = PlaybackState.STATE_NONE
        private val controller = mediaApp(app, name) { pressed += it }

        fun opens() {
            list.add(controller)
            tell()
        }

        fun sounds() = tell()

        fun says(now: Int, title: String, at: Long = 0, artist: String? = null) =
            says(now, MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_ARTIST, artist).build(), at)

        fun says(now: Int, track: MediaMetadata, at: Long = 0) {
            if (now in STARTING && state !in STARTING) {
                list.remove(controller)
                list.add(0, controller)
            }
            state = now
            val said = PlaybackState.Builder().setState(now, at, 1f).build()
            val shadow = shadowOf(controller)
            val newTrack = shadow.callbacks.isNotEmpty() && controller.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) != track.getString(MediaMetadata.METADATA_KEY_TITLE)
            shadow.setMetadata(track)
            shadow.setPlaybackState(said)
            if (newTrack) shadow.executeOnMetadataChanged(track)
            shadow.executeOnPlaybackStateChanged(said)
        }

        private fun tell() = watchers.toList().forEach { it.onActiveSessionsChanged(list.toList()) }
    }

    private val list: MutableList<MediaController> get() = ReflectionHelpers.getStaticField(ShadowMediaSessionManager::class.java, "controllers")
    private val watchers: Set<MediaSessionManager.OnActiveSessionsChangedListener>
        get() = ReflectionHelpers.getStaticField(ShadowMediaSessionManager::class.java, "listeners")

    private companion object {
        val STARTING = setOf(PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING, PlaybackState.STATE_PLAYING)
    }
}
