package club.touchtech.openmemeband.sounds

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.sound.NightEar

/** What the night is heard with. */
internal interface Microphone : AutoCloseable {
    /** Waits for [count] points of sound and puts them into [into] from [at] on. False when it gives no more, and has to be opened again. */
    fun read(into: FloatArray, at: Int, count: Int): Boolean
}

/**
 * The phone's own microphone, by the source that Android has for recognising speech. It is the one that every maker has to leave alone: no noise taken out
 * of it and nothing made louder by itself, either of which would make a snore's loudness mean nothing. While another app has the microphone, Android gives
 * silence in its place, and [MinuteReader] knows it by that.
 */
internal class PhoneMicrophone private constructor(private val recorder: AudioRecord) : Microphone {
    /** Where the points come in first on a phone that has only 16 bits for each. */
    private val short = if (recorder.audioFormat == AudioFormat.ENCODING_PCM_FLOAT) null else ShortArray(NightEar.RATE / 2)

    override fun read(into: FloatArray, at: Int, count: Int): Boolean {
        var done = 0
        while (done < count) {
            val read = if (short == null) {
                recorder.read(into, at + done, count - done, AudioRecord.READ_BLOCKING)
            } else {
                recorder.read(short, 0, minOf(count - done, short.size), AudioRecord.READ_BLOCKING).also { for (i in 0 until it) into[at + done + i] = short[i] / FULL }
            }
            if (read <= 0) return false
            done += read
        }
        return true
    }

    override fun close() {
        runCatching { recorder.stop() }
        recorder.release()
    }

    companion object {
        private const val FULL = 32_768f

        /** So long may the reading fall behind before anything is lost. */
        private const val BEHIND_S = 4

        /** The microphone, already on. Null when the phone doesn't give it. */
        fun open(context: Context): Microphone? =
            open(context, AudioFormat.ENCODING_PCM_FLOAT, Float.SIZE_BYTES) ?: open(context, AudioFormat.ENCODING_PCM_16BIT, Short.SIZE_BYTES)

        // Without the permission Android refuses it, which is one of the ways not to get it.
        @SuppressLint("MissingPermission")
        private fun open(context: Context, encoding: Int, bytes: Int): Microphone? {
            val recorder = try {
                AudioRecord.Builder()
                    .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setContext(context) }
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(NightEar.RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(encoding).build())
                    .setBufferSizeInBytes(BEHIND_S * NightEar.RATE * bytes)
                    .build()
            } catch (e: Exception) {
                LogBook.w("Night sounds: no microphone", e)
                return null
            }
            runCatching { recorder.startRecording() }.onFailure { LogBook.w("Night sounds: the microphone doesn't start", it) }
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) return PhoneMicrophone(recorder)
            recorder.release()
            return null
        }
    }
}
