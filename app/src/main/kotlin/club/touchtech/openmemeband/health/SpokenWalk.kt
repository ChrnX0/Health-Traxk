package club.touchtech.openmemeband.health

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.features.vibrator
import club.touchtech.openmemeband.protocol.features.Vibration
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The guide of a walk, for a phone that is in a pocket with its screen off: the phone's own voice, and phone and band shaking with it.
 *
 * Android 17 plays nothing of an app that is neither seen nor has a service in the foreground, and says nothing about it: the service of
 * the walk stays until the last word is said. Music gets quieter for a word and doesn't stop.
 */
internal class SpokenWalk(
    private val context: Context,
    private val band: BandLink,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : WalkGuide {
    private val _voiceless = MutableStateFlow(false)
    override val voiceless: StateFlow<Boolean> = _voiceless.asStateFlow()

    private val audio = context.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(GUIDANCE).build()

    /** The walk speaks from one thread and the voice answers from others: what follows is touched only with this. */
    private val lock = Any()
    private var voice: TextToSpeech? = null

    /** Which voice was looked for last: an answer about one before it comes too late. */
    private var search = 0

    /** [voice] was found, and speaks the language of the app. */
    private var speaks = false

    /** The word handed to the voice last, until it is said. */
    private var saying: Saying? = null
    private var said = 0

    /** Set once nothing more is to be said: it ends the voice even if that one never tells that it is done. */
    private var closing: Job? = null
    private var beeping: Job? = null

    private class Saying(val id: String, val word: WalkWord)

    override fun ready() = synchronized(lock) {
        closing?.cancel()
        closing = null
        if (voice == null) look()
    }

    private fun look() {
        val mine = ++search
        speaks = false
        // Answers once it is bound to the program that speaks, or, without one, before it even is a voice.
        voice = TextToSpeech(context.applicationContext) { status -> scope.launch(io) { found(mine, status) } }
    }

    private fun found(mine: Int, status: Int) {
        val found = synchronized(lock) { voice.takeIf { mine == search } } ?: return
        // It reads its voices from the storage, and the walk is not kept waiting for that.
        val ours = status == TextToSpeech.SUCCESS && runCatching { found.speaksOurs() }.getOrDefault(false)
        synchronized(lock) {
            if (mine != search) return
            speaks = ours
            _voiceless.value = !ours
        }
    }

    private fun TextToSpeech.speaksOurs(): Boolean {
        val ours = Locale.forLanguageTag(context.getString(R.string.home_walk_voice_language))
        if (setLanguage(ours) < TextToSpeech.LANG_AVAILABLE) return false
        offline(voice, voices.orEmpty())?.let { setVoice(it) }
        setAudioAttributes(GUIDANCE)
        setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) = Unit

                override fun onDone(utteranceId: String) = over(utteranceId)

                override fun onStop(utteranceId: String, interrupted: Boolean) = over(utteranceId)

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String) = over(utteranceId, failed = true)

                override fun onError(utteranceId: String, errorCode: Int) = over(utteranceId, failed = true)
            },
        )
        return true
    }

    override fun say(word: WalkWord, metres: Int?) {
        shake(word)
        if (!speak(word, metres)) beep(word)
    }

    private fun speak(word: WalkWord, metres: Int?): Boolean = synchronized(lock) {
        val text = word.text ?: return false
        val voice = voice?.takeIf { speaks } ?: return false
        beeping?.cancel()
        val now = Saying("${++said}", word)
        saying = now
        audio.requestAudioFocus(focus)
        // The space that keeps a number and its unit on one line is a letter to some voices.
        val phrase = context.getString(text, metres).replace('\u00A0', ' ')
        val taken = voice.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, now.id) == TextToSpeech.SUCCESS
        if (!taken) {
            // The program that speaks was ended, as Android does when it needs the memory: the next word has a new one.
            silence()
            voice.shutdown()
            look()
        }
        taken
    }

    /** The word [id] was said, or never will be. */
    private fun over(id: String, failed: Boolean = false) = synchronized(lock) {
        val word = saying?.takeIf { it.id == id }?.word ?: return
        silence()
        if (failed) beep(word)
        if (closing != null) shut()
    }

    /** Music is as loud again as it was. */
    private fun silence() {
        if (saying != null) audio.abandonAudioFocusRequest(focus)
        saying = null
    }

    override fun close() = synchronized(lock) {
        if (voice == null || closing != null) return
        if (saying == null) {
            shut()
        } else {
            closing = scope.launch {
                delay(LONGEST_WORD_MS)
                synchronized(lock) { if (isActive) shut() }
            }
        }
    }

    private fun shut() {
        silence()
        search++
        speaks = false
        voice?.shutdown()
        voice = null
        closing?.cancel()
        closing = null
    }

    private fun beep(word: WalkWord) = synchronized(lock) {
        beeping?.cancel()
        beeping = scope.launch(io) {
            // Android has only so many of them for all apps together.
            val tones = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, ToneGenerator.MAX_VOLUME) }.getOrNull() ?: return@launch
            try {
                word.beats.forEachIndexed { i, ms ->
                    if (i % 2 == 0) tones.startTone(TONE, ms)
                    delay(ms.toLong())
                }
                delay(LAST_BEEP_MS)
            } finally {
                tones.release()
            }
        }
    }

    private fun shake(word: WalkWord) {
        val rhythm = VibrationEffect.createWaveform(longArrayOf(0) + word.beats.map(Int::toLong), -1)
        // As an alarm: of an app that isn't seen, Android lets nothing less shake the phone.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.vibrator().vibrate(rhythm, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            context.vibrator().vibrate(rhythm, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
        // Three messages in three seconds would come late to the wrist, and count wrong.
        if (word != WalkWord.COUNT) band.send(Vibration.play(Vibration.alternating(word.beats)), "walk cue", quiet = true)
    }

    companion object {
        /** No word takes longer. */
        private const val LONGEST_WORD_MS = 20_000L

        /** What the phone still has to play of a beep that was begun as long ago as it lasts. */
        private const val LAST_BEEP_MS = 300L

        /** Goes on for as long as it is asked to, and low enough for ears that no longer hear high tones. */
        private const val TONE = ToneGenerator.TONE_DTMF_1

        private val GUIDANCE: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        /**
         * What to speak with in place of [chosen] when that one gets each phrase from the internet, for a walk goes where there may be
         * none. Null when it can stay, or when nothing better is on the phone.
         */
        fun offline(chosen: Voice?, all: Set<Voice>): Voice? {
            if (chosen == null || !chosen.isNetworkConnectionRequired) return null
            return all
                .filter { !it.isNetworkConnectionRequired && it.locale == chosen.locale && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
                .maxByOrNull { it.quality }
        }
    }
}
