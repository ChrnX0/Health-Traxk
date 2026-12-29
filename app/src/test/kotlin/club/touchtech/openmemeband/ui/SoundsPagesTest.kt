package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.endListening
import club.touchtech.openmemeband.health.ListeningEnd
import club.touchtech.openmemeband.health.putHeard
import club.touchtech.openmemeband.protocol.sound.HeardMinute
import club.touchtech.openmemeband.protocol.sound.HeardSound
import club.touchtech.openmemeband.protocol.sound.NoiseSource
import club.touchtech.openmemeband.protocol.sound.SoundKind
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Test

/** The pages of the sounds of the night, with a night that was listened to. */
class SoundsPagesTest : RealApp() {
    private val start = 1_797_300_000L

    /** Two hours, with snoring in the first, a laugh, a dog and a cough. */
    private fun listened() {
        val snores = List(4) { HeardSound(SoundKind.SNORE, 12 * it, 4, 15 + it) }
        val minutes = List(120) { n ->
            val sounds = when {
                n < 40 -> snores
                n == 50 -> listOf(HeardSound(SoundKind.NOISE, 10, 8, 25, NoiseSource.LAUGH))
                n == 70 -> listOf(HeardSound(SoundKind.NOISE, 10, 8, 22, NoiseSource.DOG), HeardSound(SoundKind.COUGH, 100, 3, 30))
                else -> emptyList()
            }
            HeardMinute(start + n * 60, -70, HeardMinute.QUARTERS, sounds)
        }
        val store = app.features.health.store
        store.putHeard(start, -10_800, 1, minutes)
        store.endListening(start, ListeningEnd.UP)
    }

    @Test
    fun `the list says each night, and its page what was heard`() {
        listened()
        open(height = 1800)
        go(Route.NightSounds)
        assertSees("Noites ouvidas")
        assertSees("Ouvir esta noite")
        go(Route.SoundNight(start))
        assertSees("Hora a hora")
        assertSees("Risada")
        assertSees("Cachorro")
    }

    @Test
    fun `whole with large letters on a narrow window`() {
        listened()
        open(width = 320, fontScale = 2f, height = 4000)
        go(Route.SoundNight(start))
        assertSees("Hora a hora")
    }
}
