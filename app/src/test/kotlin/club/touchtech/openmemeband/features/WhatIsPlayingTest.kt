package club.touchtech.openmemeband.features

import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Looper
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Music
import club.touchtech.openmemeband.ui.bandsettings.NowPlayingViewModel
import java.lang.reflect.Proxy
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
import org.robolectric.util.ReflectionHelpers.ClassParameter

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

    private class OnBand(val title: String?, val playing: Boolean, val volume: Int?)

    private fun band(): OnBand {
        assertTrue("the band was told something", link.sent.isNotEmpty())
        val info = Message(link.sent.last()).message(20)!!.message(1)!!
        return OnBand(info.text(4), info.int(1) == 1, info.int(2))
    }

    /**
     * A media app as Android's MediaSessionService keeps it: the one that last started to play comes first in the list, and
     * who watches the list is told when a player appears and when its sound starts on this phone, never when it says that it
     * plays. [pressed] is what it was asked to do.
     */
    private inner class Player(private val name: String) {
        val pressed = mutableListOf<String>()
        private var state = PlaybackState.STATE_NONE
        private val binder = Binder()
        private val controller = run {
            val type = Class.forName("android.media.session.ISessionController")
            val session = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { me, method, args ->
                when (method.name) {
                    "asBinder" -> binder
                    "getPackageName" -> name
                    "hashCode" -> System.identityHashCode(me)
                    "equals" -> me === args[0]
                    "toString" -> name
                    "play", "pause", "next", "previous" -> null.also { pressed += method.name }
                    else -> null
                }
            }
            MediaController(
                app,
                ReflectionHelpers.callConstructor(
                    MediaSession.Token::class.java,
                    ClassParameter.from(Int::class.javaPrimitiveType, 10_000),
                    ClassParameter.from(type, session),
                ),
            )
        }

        fun opens() {
            list.add(controller)
            tell()
        }

        fun sounds() = tell()

        fun says(now: Int, title: String, at: Long = 0) {
            if (now in STARTING && state !in STARTING) {
                list.remove(controller)
                list.add(0, controller)
            }
            state = now
            val said = PlaybackState.Builder().setState(now, at, 1f).build()
            val track = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).build()
            val shadow = shadowOf(controller)
            val newTrack = shadow.callbacks.isNotEmpty() && controller.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) != title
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
