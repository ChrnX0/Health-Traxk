package club.touchtech.openmemeband.health

import android.app.Application
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Bundle
import android.os.Looper
import android.os.VibrationAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.features.vibrator
import club.touchtech.openmemeband.protocol.features.Vibration
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowTextToSpeech
import org.robolectric.shadows.ShadowToneGenerator

/** What whoever walks hears and feels. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "pt-rBR")
class SpokenWalkTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()
    private val sound get() = shadowOf(context.getSystemService(AudioManager::class.java))
    private val phone get() = shadowOf(context.vibrator())

    /** The phone's voice, as Android made it for the app. */
    private val engine: TextToSpeech? get() = ShadowTextToSpeech.getLastTextToSpeechInstance()
    private val voice get() = shadowOf(engine)

    /** How long each beep was. */
    private val beeps get() = ShadowToneGenerator.getPlayedTones().map { it.duration().toMillis().toInt() }

    @Before
    fun anotherVoice() {
        FrailVoice.ended = false
        FrailVoice.ids.clear()
    }

    private fun TestScope.guide() = SpokenWalk(context, link, backgroundScope, StandardTestDispatcher(testScheduler))

    /** Somebody opens the page, and Android says whether the phone can speak. */
    private fun TestScope.ready(status: Int = TextToSpeech.SUCCESS, speaks: Locale? = Locale.forLanguageTag("pt-BR")): SpokenWalk {
        speaks?.let(ShadowTextToSpeech::addLanguageAvailability)
        return guide().also {
            it.ready()
            voice.onInitListener.onInit(status)
            runCurrent()
        }
    }

    /** The phone says what it has to, to its end. */
    private fun spoken() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `it speaks the language of the app, as a guide on the way does`() = runTest {
        val guide = ready()
        assertFalse(guide.voiceless.value)
        assertEquals(Locale.forLanguageTag("pt-BR"), voice.currentLanguage)
        guide.say(WalkWord.GO)
        assertEquals("Comece a andar.", voice.lastSpokenText)
        assertEquals("the word of now comes before what is still being said", TextToSpeech.QUEUE_FLUSH, voice.queueMode)
        val asked = sound.lastAudioFocusRequest
        assertEquals("music gets quieter, and doesn't stop", AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, asked.durationHint)
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, asked.audioFocusRequest.audioAttributes?.usage)
        assertNull(sound.lastAbandonedAudioFocusRequest)
        spoken()
        assertSame("and louder again", asked.audioFocusRequest, sound.lastAbandonedAudioFocusRequest)
        guide.say(WalkWord.DONE, 586)
        assertEquals("Pronto. Você andou 586 metros.", voice.lastSpokenText)
        assertEquals("no beep over the voice", emptyList<Int>(), beeps)
    }

    @Test
    fun `phone and band shake with it, also with the phone set to silent`() = runTest {
        val guide = ready()
        context.getSystemService(AudioManager::class.java).ringerMode = AudioManager.RINGER_MODE_SILENT
        guide.say(WalkWord.TWO_LEFT)
        assertArrayEquals("twice for two minutes", longArrayOf(0, 180, 160, 180), phone.pattern)
        assertEquals(-1, phone.repeat)
        assertEquals(VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM), phone.vibrationAttributesFromLastVibration)
        assertArrayEquals(Vibration.play(Vibration.alternating(listOf(180, 160, 180))), link.sent.single())
    }

    @Test
    @Config(sdk = [30])
    fun `an older phone shakes too`() = runTest {
        ready().say(WalkWord.ONE_LEFT)
        assertArrayEquals(longArrayOf(0, 180), phone.pattern)
        assertEquals(AudioAttributes.USAGE_ALARM, phone.audioAttributesFromLastVibration?.usage)
    }

    @Test
    fun `the last three seconds are beeps on the phone alone`() = runTest {
        val guide = ready()
        guide.say(WalkWord.COUNT)
        runCurrent()
        assertEquals(1, beeps.size)
        assertArrayEquals(longArrayOf(0, 60), phone.pattern)
        assertEquals("three messages in three seconds would come late to the wrist", emptyList<String>(), link.commands)
        assertNull(voice.lastSpokenText)
    }

    @Test
    fun `a phone without a voice for the language beeps as it shakes, and says so`() = runTest {
        val guide = ready(speaks = Locale.forLanguageTag("es-ES"))
        assertTrue(guide.voiceless.value)
        guide.say(WalkWord.HALFWAY)
        advanceTimeBy(5_000)
        assertNull(voice.lastSpokenText)
        assertEquals(listOf(180, 180, 180), beeps)
        guide.close()
        assertTrue(voice.isShutdown)
    }

    @Test
    fun `a phone that can't speak at all does the same`() = runTest {
        val guide = ready(status = TextToSpeech.ERROR)
        assertTrue(guide.voiceless.value)
        guide.say(WalkWord.GO)
        advanceTimeBy(5_000)
        assertEquals(listOf(600), beeps)
    }

    @Test
    fun `until the voice is found it beeps, so that nothing is missed`() = runTest {
        ShadowTextToSpeech.addLanguageAvailability(Locale.forLanguageTag("pt-BR"))
        val guide = guide()
        guide.ready()
        assertFalse("nobody knows yet", guide.voiceless.value)
        guide.say(WalkWord.SOON)
        advanceTimeBy(1_000)
        assertEquals(1, beeps.size)
        voice.onInitListener.onInit(TextToSpeech.SUCCESS)
        runCurrent()
        guide.say(WalkWord.GO)
        assertEquals("Comece a andar.", voice.lastSpokenText)
    }

    @Test
    fun `the last word is said to its end before the voice goes`() = runTest {
        val guide = ready()
        guide.say(WalkWord.DONE, 586)
        guide.close()
        assertFalse(voice.isShutdown)
        spoken()
        assertTrue(voice.isShutdown)
        assertNotNull(sound.lastAbandonedAudioFocusRequest)
    }

    @Test
    fun `a voice that never says it is done goes all the same`() = runTest {
        val guide = ready()
        guide.say(WalkWord.DONE, 586)
        guide.close()
        advanceTimeBy(30_000)
        assertTrue(voice.isShutdown)
        assertNotNull(sound.lastAbandonedAudioFocusRequest)
    }

    @Test
    fun `with nothing to say the voice goes at once, and comes back when it is wanted`() = runTest {
        val guide = ready()
        val first = engine
        guide.say(WalkWord.STOP)
        spoken()
        guide.close()
        assertTrue(voice.isShutdown)
        guide.ready()
        assertNotSame(first, engine)
        voice.onInitListener.onInit(TextToSpeech.SUCCESS)
        runCurrent()
        guide.say(WalkWord.GO)
        assertEquals("Comece a andar.", voice.lastSpokenText)
    }

    @Test
    @Config(shadows = [FrailVoice::class])
    fun `a voice whose program Android ended beeps that word, and is back for the next`() = runTest {
        val guide = ready()
        val first = voice
        FrailVoice.ended = true
        guide.say(WalkWord.GO)
        advanceTimeBy(5_000)
        assertEquals(listOf(600), beeps)
        assertTrue(first.isShutdown)
        assertNotNull("music is loud again", sound.lastAbandonedAudioFocusRequest)
        FrailVoice.ended = false
        voice.onInitListener.onInit(TextToSpeech.SUCCESS)
        runCurrent()
        guide.say(WalkWord.FIVE_LEFT)
        assertEquals("Você está indo bem. Faltam 5 minutos.", voice.lastSpokenText)
        assertEquals(listOf(600), beeps)
    }

    @Test
    @Config(shadows = [FrailVoice::class])
    fun `a word that the voice fails at is beeped`() = runTest {
        val guide = ready()
        guide.say(WalkWord.TWO_LEFT)
        voice.utteranceProgressListener.onError(FrailVoice.ids.last(), TextToSpeech.ERROR_OUTPUT)
        advanceTimeBy(5_000)
        assertEquals(listOf(180, 180), beeps)
        assertNotNull(sound.lastAbandonedAudioFocusRequest)
    }

    @Test
    @Config(shadows = [FrailVoice::class])
    fun `a word cut off by the next one leaves music quiet for that one`() = runTest {
        val guide = ready()
        guide.say(WalkWord.GO_ON)
        guide.say(WalkWord.STOP)
        val (cut, last) = FrailVoice.ids
        voice.utteranceProgressListener.onStop(cut, true)
        assertNull(sound.lastAbandonedAudioFocusRequest)
        guide.close()
        assertFalse(voice.isShutdown)
        voice.utteranceProgressListener.onDone(last)
        assertNotNull(sound.lastAbandonedAudioFocusRequest)
        assertTrue(voice.isShutdown)
    }

    @Test
    fun `a page opened again while it speaks keeps the voice`() = runTest {
        val guide = ready()
        guide.say(WalkWord.DONE, 586)
        guide.close()
        guide.ready()
        spoken()
        advanceTimeBy(30_000)
        assertFalse(voice.isShutdown)
        guide.say(WalkWord.SOON)
        assertEquals("A caminhada começa em 10 segundos. Guarde o celular e espere o aviso.", voice.lastSpokenText)
    }

    @Test
    fun `a page left before the voice was found leaves none behind`() = runTest {
        ShadowTextToSpeech.addLanguageAvailability(Locale.forLanguageTag("pt-BR"))
        val guide = guide()
        guide.ready()
        val listener = voice.onInitListener
        guide.close()
        assertTrue(voice.isShutdown)
        listener.onInit(TextToSpeech.SUCCESS)
        runCurrent()
        guide.say(WalkWord.GO)
        assertNull(voice.lastSpokenText)
    }

    @Test
    fun `a voice that needs the internet gives way to the best that doesn't`() {
        val brazil = Locale.forLanguageTag("pt-BR")
        fun voice(name: String, quality: Int, network: Boolean, locale: Locale = brazil, vararg features: String) = Voice(name, locale, quality, Voice.LATENCY_NORMAL, network, features.toSet())
        val chosen = voice("by the user", Voice.QUALITY_LOW, network = false)
        val online = voice("online", Voice.QUALITY_VERY_HIGH, network = true)
        val here = voice("here", Voice.QUALITY_HIGH, network = false)
        val all = setOf(
            chosen, online, here, voice("portugal", Voice.QUALITY_VERY_HIGH, network = false, locale = Locale.forLanguageTag("pt-PT")),
            voice("not there yet", Voice.QUALITY_VERY_HIGH, network = false, features = arrayOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)),
        )
        assertNull("whoever picked a voice keeps it", SpokenWalk.offline(chosen, all))
        assertEquals(here, SpokenWalk.offline(online, all))
        assertNull("better that one than none", SpokenWalk.offline(online, setOf(online)))
        assertNull(SpokenWalk.offline(null, all))
    }

    @Test
    fun `every word has a rhythm that a band can play, and a phrase of its own`() {
        WalkWord.entries.forEach { word -> assertTrue("$word", Vibration.play(Vibration.alternating(word.beats)).isNotEmpty()) }
        val phrases = WalkWord.entries.filter { it != WalkWord.COUNT }.map { context.getString(it.text!!, 586) }
        assertEquals(phrases.distinct(), phrases)
    }

    /** A voice that may be gone, and that tells what it says by hand only. */
    @Implements(TextToSpeech::class)
    class FrailVoice : ShadowTextToSpeech() {
        @Implementation
        override fun speak(text: CharSequence, queueMode: Int, params: Bundle?, utteranceId: String): Int {
            if (ended) return TextToSpeech.ERROR
            ids += utteranceId
            return super.speak(text, queueMode, params, null)
        }

        companion object {
            var ended = false
            val ids = mutableListOf<String>()
        }
    }
}
