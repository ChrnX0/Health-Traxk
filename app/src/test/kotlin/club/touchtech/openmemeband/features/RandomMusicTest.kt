package club.touchtech.openmemeband.features

import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Looper
import android.os.SystemClock
import club.touchtech.openmemeband.data.BandMusic
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Music
import club.touchtech.openmemeband.ui.bandsettings.NowPlayingViewModel
import java.time.Duration
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaSessionManager
import org.robolectric.util.ReflectionHelpers

/**
 * Players start, stop, skip, go faster, go to a television and close in any order, by the phone and by the wrist, with the band away now and then and the
 * switch off and on. After each step the wrist and the page show what Android's player says: what plays, how much of it is over, and how loud.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class RandomMusicTest {
    private enum class Act(val weight: Int) {
        PLAYS(6), BUFFERS(2), PAUSES(4), STOPS(2), TRACK(5), SEEKS(3), SPEED(3), CLOSES(2), ELSEWHERE(3), HERE(2), TURNED_THERE(2), TURNED(3),
        WRIST_TOGGLES(4), WRIST_NEXT(3), WRIST_LOUDER(3), WRIST_QUIETER(3), WRIST_LOOKS(2), OFF(1), ON(2), AWAY(2), BACK(4), TIME(5),
    }

    private data class Step(val act: Act, val who: Int, val way: Int) {
        override fun toString() = when {
            act < Act.TURNED -> "${NAMES[who]} $act $way"
            act == Act.TURNED || act == Act.TIME || act == Act.WRIST_LOUDER || act == Act.WRIST_QUIETER -> "$act $way"
            else -> act.name
        }
    }

    private val app get() = RuntimeEnvironment.getApplication()
    private val audio get() = app.getSystemService(AudioManager::class.java)
    private fun now() = SystemClock.elapsedRealtime()
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private inner class World {
        private val list: MutableList<MediaController> = ReflectionHelpers.getStaticField(ShadowMediaSessionManager::class.java, "controllers")
        private val watchers: Set<MediaSessionManager.OnActiveSessionsChangedListener> = ReflectionHelpers.getStaticField(ShadowMediaSessionManager::class.java, "listeners")
        private var settings = FeatureState()
        private val link = FakeBandLink()
        private val music = MusicControl(app, link) { settings }
        private val page = NowPlayingViewModel(app)
        private val players = NAMES.map { Player(it) }
        private var toldAt = 0L
        private val wrist = BandMusic { subtype, body ->
            val said = Message(Fields().also(body).encode()).message(20)?.message(2)
            if (link.isReady && !link.gone) music.onBand(if (subtype == 0) Incoming.MusicRequest else Incoming.MediaButton(said!!.int(1)!!, said.int(2)))
        }

        init {
            ShadowMediaSessionManager.reset()
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, 6, 0)
            link.onSend = { if (FakeBandLink.commandOf(it) == "18/1") { wrist.take(Message(it)); toldAt = now() } }
            music.start()
            music.onListenerConnected()
            page.start()
            pass(1_000)
        }

        fun close() {
            page.stop()
            ShadowMediaSessionManager.reset()
        }

        fun take(step: Step) {
            val (act, who, way) = step
            lost = null
            val p = players[who]
            when (act) {
                Act.PLAYS -> p.says(PlaybackState.STATE_PLAYING)
                Act.BUFFERS -> p.says(PlaybackState.STATE_BUFFERING)
                Act.PAUSES -> if (p.open) p.says(PlaybackState.STATE_PAUSED)
                Act.STOPS -> if (p.open) p.says(PlaybackState.STATE_STOPPED)
                Act.TRACK -> p.next(way)
                Act.SEEKS -> p.seeks(way / 8.0)
                Act.SPEED -> p.goesAt(listOf(1f, 1.5f, 2f, 0.5f)[way % 4])
                Act.CLOSES -> p.closes()
                Act.ELSEWHERE -> p.goesTo(Outside(if (way == 0) VolumeProvider.VOLUME_CONTROL_RELATIVE else VolumeProvider.VOLUME_CONTROL_ABSOLUTE, max = 20, now = 2 + way * 2))
                Act.HERE -> p.goesTo(null)
                Act.TURNED_THERE -> p.outside?.let { p.goesTo(it.copy(now = (way * 3).coerceAtMost(it.max))) }
                Act.TURNED -> turn(way * 2)
                Act.WRIST_TOGGLES -> wrist.press(if (wrist.song.playing) Music.KEY_PAUSE else Music.KEY_PLAY)
                Act.WRIST_NEXT -> wrist.press(Music.KEY_NEXT)
                Act.WRIST_LOUDER, Act.WRIST_QUIETER -> {
                    val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                    val up = act == Act.WRIST_LOUDER
                    val heard = link.isReady && !link.gone && settings.musicOn && (wrist.song.volume != if (up) 100 else 0)
                    repeat(1 + way % 2) {
                        wrist.turn(up)
                        pass(150)
                    }
                    val now = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                    if (now != before) turn(now)
                    val steps = if (heard && meant()?.outside == null) 1 + way % 2 else 0
                    val enough = if (up) (before + steps).coerceAtMost(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) else (before - steps).coerceAtLeast(0)
                    lost = if (steps == 0 && now != before || (now - enough) * (if (up) 1 else -1) < 0) "$act ${1 + way % 2}: from $before to $now" else null
                }
                Act.WRIST_LOOKS -> wrist.open()
                Act.OFF, Act.ON -> {
                    settings = settings.copy(musicOn = act == Act.ON)
                    music.onSwitched()
                }
                Act.AWAY -> if (link.isReady) { if (way % 2 == 0) link.gone = true else link.lose() }
                // It asks what plays as soon as the phone has logged in.
                Act.BACK -> if (link.gone || !link.isReady) {
                    link.lose()
                    link.isReady = true
                    wrist.open()
                }
                Act.TIME -> pass(way * 20_000L)
            }
            pass(1_000)
        }

        private fun turn(level: Int) {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, level.coerceAtMost(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0)
            app.sendBroadcast(Intent(VOLUME_CHANGED))
        }

        private val phoneVolume get() = (100.0 * audio.getStreamVolume(AudioManager.STREAM_MUSIC) / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).roundToInt()

        /** The one that plays, of more than one the last that began, else the last that did. */
        private fun meant(): Player? = list.mapNotNull { c -> players.firstOrNull { it.controller === c } }.let { order -> order.firstOrNull { it.plays } ?: order.firstOrNull() }

        /** What went wrong with a press on the wrist, which the next step forgets. */
        private var lost: String? = null

        fun problem(): String? {
            lost?.let { return it }
            val meant = meant()
            val volume = meant?.outside?.let { (100.0 * it.now / it.max).roundToInt() } ?: phoneVolume
            val shown = page.now.value
            if (meant == null) {
                if (shown != null) return "the page shows $shown, and nothing is open"
            } else if (shown?.title != meant.title || shown.playing != meant.plays || shown.volumePercent != volume) {
                return "the page shows $shown, not ${meant.title} playing=${meant.plays} at $volume%"
            }
            if (!link.isReady || link.gone) return null
            val song = wrist.song
            if (meant == null || !settings.musicOn) return if (song.state == 0) null else "the wrist shows $song, and it should show nothing"
            if (song.title != meant.title || song.playing != meant.plays || song.state == 0) return "the wrist shows $song, not ${meant.title} playing=${meant.plays}"
            if (song.volume != volume) return "the wrist shows $song, and it plays at $volume%"
            // It stands still while more of it is fetched, and the wrist is put right as it goes on.
            if (meant.waits) return null
            // In seconds of the wearer's own day.
            val off = abs(song.over((now() - toldAt) / 1_000.0) - meant.over()) * meant.length / 1_000 / meant.speed
            return if (off <= 5) null else "the wrist shows $song, ${off.roundToInt()} s from where it is"
        }

        /** Where it plays when not on the phone, with a volume of its own. */
        inner class Player(val name: String) {
            private var n = 0
            var length = 200_000L
            private var state = PlaybackState.STATE_NONE
            private var at = 0L
            private var since = 0L
            var speed = 1f
            var outside: Outside? = null
            var open = false
            val title get() = "$name $n"
            val plays get() = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
            val waits get() = state == PlaybackState.STATE_BUFFERING
            private val moves get() = state == PlaybackState.STATE_PLAYING
            private fun place() = (at + if (moves) ((now() - since) * speed).toLong() else 0L).coerceAtMost(if (length > 0) length else Long.MAX_VALUE)
            fun over() = if (length > 0) place().toDouble() / length else 0.0

            var controller: MediaController = made()
            private fun made() = mediaApp(app, name) { asked ->
                when {
                    asked == "play" -> says(PlaybackState.STATE_PLAYING)
                    asked == "pause" -> says(PlaybackState.STATE_PAUSED)
                    asked == "next" -> next(1)
                    asked.startsWith("volume ") -> outside?.let { goesTo(it.copy(now = asked.substringAfter(' ').toInt())) }
                    asked == "louder" -> outside?.let { goesTo(it.copy(now = (it.now + 1).coerceAtMost(it.max))) }
                    asked == "quieter" -> outside?.let { goesTo(it.copy(now = (it.now - 1).coerceAtLeast(0))) }
                }
            }

            private fun opens() {
                if (open) return
                open = true
                list.add(controller)
                tellAll()
            }

            fun closes() {
                if (!open) return
                open = false
                state = PlaybackState.STATE_NONE
                outside = null
                list.remove(controller)
                shadowOf(controller).executeOnSessionDestroyed()
                tellAll()
                controller = made()
            }

            /** Android tells who watches when a player appears or goes, and when its sound starts on this phone. */
            private fun tellAll() = watchers.toList().forEach { it.onActiveSessionsChanged(list.toList()) }

            private fun changes(what: () -> Unit) {
                at = place()
                since = now()
                what()
            }

            fun says(now: Int) {
                opens()
                val began = !plays
                changes { state = now }
                if (plays && began) {
                    list.remove(controller)
                    list.add(0, controller)
                }
                tell()
                if (plays && began && outside == null) tellAll()
            }

            fun next(way: Int) {
                opens()
                changes {
                    n++
                    at = 0
                    length = listOf(200_000L, 3_600_000L, 0L, 1_500_000L)[way % 4]
                }
                tell(newTrack = true)
            }

            fun seeks(to: Double) {
                if (!open) return
                changes { at = (length * to).toLong() }
                tell()
            }

            fun goesAt(speed: Float) {
                if (!open) return
                changes { this.speed = speed }
                tell()
            }

            fun goesTo(place: Outside?) {
                if (!open) return
                outside = place
                val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
                val info = playbackInfo(place != null, place?.control ?: VolumeProvider.VOLUME_CONTROL_ABSOLUTE, place?.max ?: 15, place?.now ?: 0, attributes)
                shadowOf(controller).setPlaybackInfo(info)
                shadowOf(controller).callbacks.toList().forEach { it.onAudioInfoChanged(info) }
            }

            private fun tell(newTrack: Boolean = false) {
                val shadow = shadowOf(controller)
                val track = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_ARTIST, name)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, length).build()
                // Some players say that they stand still, others keep the speed that they go on with.
                val said = PlaybackState.Builder().setState(state, place(), if (moves || name == NAMES[0]) speed else 0f).build()
                shadow.setMetadata(track)
                shadow.setPlaybackState(said)
                if (newTrack) shadow.executeOnMetadataChanged(track)
                shadow.executeOnPlaybackStateChanged(said)
            }
        }
    }

    private data class Outside(val control: Int, val max: Int, val now: Int)

    private fun play(steps: List<Step>): Pair<Int, String>? {
        val world = World()
        try {
            steps.forEachIndexed { i, step ->
                world.take(step)
                world.problem()?.let { return i to it }
            }
            return null
        } finally {
            world.close()
        }
    }

    /** The fewest of the [steps] that still go wrong. */
    private fun shortest(steps: List<Step>): List<Step> {
        var left = steps
        do {
            val before = left.size
            for (i in left.indices.reversed()) {
                val fewer = left.filterIndexed { k, _ -> k != i }
                if (play(fewer) != null) left = fewer
            }
        } while (left.size < before)
        return left
    }

    private fun live(seeds: IntRange) {
        val stories = LinkedHashSet<String>()
        var failed = 0
        for (seed in seeds) {
            val random = Random(seed)
            val steps = List(STEPS) {
                var at = random.nextInt(Act.entries.sumOf { it.weight })
                Step(Act.entries.first { a -> (at < a.weight).also { at -= a.weight } }, random.nextInt(NAMES.size), random.nextInt(8))
            }
            val (first, _) = play(steps) ?: continue
            failed++
            if (stories.size >= 14) continue
            val few = shortest(steps.take(first + 1))
            val (at, what) = play(few) ?: error("seed $seed doesn't go wrong every time")
            stories += few.take(at + 1).joinToString("\n  ", "seed $seed\n  ") + "\n  => $what"
        }
        if (failed > 0) fail(stories.joinToString("\n", "$failed of ${seeds.count()}\n"))
    }

    @Test
    fun `what plays, on the phone and by the wrist, in any order`() = live(1..150)

    private companion object {
        const val STEPS = 40
        val NAMES = listOf("Songs", "Radio", "Podcasts")
    }
}
