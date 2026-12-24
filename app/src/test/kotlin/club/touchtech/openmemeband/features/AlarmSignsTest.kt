package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.features.AlarmButton.OFF
import club.touchtech.openmemeband.features.AlarmButton.SNOOZE
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Telling that one of the phone's alarms rings from what Android lets another app see. Times are in seconds after seven in the morning. */
class AlarmSignsTest {
    private var signs = AlarmSigns()

    private fun at(seconds: Int) = SEVEN + seconds * 1_000L

    private fun rings(since: Int, heard: Boolean) = PhoneRinging(at(since) / 1_000, heard)

    /** What a clock shows while its alarm rings. */
    private fun ringing(posted: Int, key: String = "ringing", buttons: Set<AlarmButton> = setOf(OFF, SNOOZE)) =
        AlarmNote(key, at(posted), clock = true, alarm = true, fullScreen = true, buttons = buttons)

    private fun soundOn(second: Int, inUse: Boolean = false) = signs.sound(true, at(second), inUse)

    private fun soundOff(second: Int) = signs.sound(false, at(second))

    /** Rings from second 0 to second 20 and is over at 22. */
    private fun rangAtSeven() {
        signs.posted(ringing(0))
        signs.look(at(0))
        signs.removed("ringing")
        signs.look(at(20))
        assertNull(signs.look(at(22)))
    }

    // Beginning

    @Test
    fun `nothing rings while nothing shows it`() {
        assertNull(signs.look(at(0)))
        assertNull(signs.nextLook())
    }

    @Test
    fun `a notification that comes up as an alarm is enough`() {
        signs.posted(ringing(0))
        assertEquals(rings(since = 0, heard = false), signs.look(at(0)))
    }

    @Test
    fun `one found on the phone within two minutes still rings`() {
        signs.posted(ringing(0))
        assertEquals(rings(since = 0, heard = false), signs.look(at(119)))
    }

    @Test
    fun `of two found at once the first says since when`() {
        signs.posted(ringing(30, key = "second"))
        signs.posted(ringing(0, key = "first"))
        assertEquals(rings(since = 0, heard = false), signs.look(at(60)))
    }

    @Test
    fun `an older one says nothing`() {
        signs.posted(ringing(0))
        assertNull(signs.look(at(120)))
    }

    @Test
    fun `the sound of an alarm at its time is enough`() {
        signs.nextAlarm(at(0), now = at(-600))
        soundOn(1)
        assertEquals(rings(since = 1, heard = true), signs.look(at(1)))
    }

    @Test
    fun `also when the phone already speaks of the alarm after it`() {
        signs.nextAlarm(at(0), now = at(-600))
        signs.nextAlarm(at(86_400), now = at(0))
        soundOn(2)
        assertEquals(rings(since = 2, heard = true), signs.look(at(2)))
    }

    @Test
    fun `an alarm taken away before its time explains no sound`() {
        signs.nextAlarm(at(0), now = at(-600))
        signs.nextAlarm(null, now = at(-60))
        soundOn(1)
        assertNull(signs.look(at(1)))
    }

    /** Samsung's clock tells Android the times of routines and of its sleep mode too, and those make no sound. */
    @Test
    fun `the time alone is not a ring`() {
        signs.nextAlarm(at(0), now = at(-600))
        assertNull(signs.look(at(0)))
        signs.nextAlarm(at(86_400), now = at(0))
        assertNull(signs.look(at(1)))
        assertNull(signs.look(at(30)))
    }

    @Test
    fun `the sound may come from five seconds before the time to thirty after`() {
        listOf(-5, 30).forEach { second ->
            signs = AlarmSigns()
            signs.nextAlarm(at(0), now = at(-600))
            soundOn(second)
            assertEquals(rings(since = second, heard = true), signs.look(at(second)), "at $second s")
        }
    }

    @Test
    fun `a sound farther from the time is something else`() {
        listOf(-6, 31).forEach { second ->
            signs = AlarmSigns()
            signs.nextAlarm(at(0), now = at(-600))
            soundOn(second)
            assertNull(signs.look(at(second)), "at $second s")
        }
    }

    @Test
    fun `a sound with nothing to explain it is someone trying alarm sounds`() {
        soundOn(0)
        assertNull(signs.look(at(0)))
        assertNull(signs.look(at(60)))
    }

    @Test
    fun `a sound with a notification of the clock about then is an alarm`() {
        listOf(-10, 10).forEach { second ->
            signs = AlarmSigns()
            signs.posted(AlarmNote("clock", at(second), clock = true))
            soundOn(0)
            assertEquals(rings(since = 0, heard = true), signs.look(at(10)), "posted at $second s")
        }
    }

    @Test
    fun `a notification of the clock from another moment explains nothing`() {
        listOf(-11, 11).forEach { second ->
            signs = AlarmSigns()
            signs.posted(AlarmNote("clock", at(second), clock = true))
            soundOn(0)
            assertNull(signs.look(at(11)), "posted at $second s")
        }
    }

    @Test
    fun `a sound with something that comes up by itself is an alarm, whoever it is from`() {
        signs.posted(AlarmNote("pills", at(1), fullScreen = true))
        soundOn(0)
        assertEquals(rings(since = 0, heard = true), signs.look(at(1)))
    }

    @Test
    fun `any other notification explains nothing`() {
        signs.posted(AlarmNote("chat", at(1), alarm = true))
        soundOn(0)
        assertNull(signs.look(at(1)))
    }

    @Test
    fun `something that comes up by itself without a sound is not an alarm`() {
        signs.posted(AlarmNote("call", at(0), fullScreen = true, buttons = setOf(OFF, SNOOZE)))
        assertNull(signs.look(at(0)))
    }

    @Test
    fun `an alarm that only vibrates is told by the clock's two buttons at its time`() {
        signs.nextAlarm(at(0), now = at(-600))
        signs.posted(AlarmNote("clock", at(1), clock = true, buttons = setOf(OFF, SNOOZE)))
        assertEquals(rings(since = 1, heard = false), signs.look(at(1)))
    }

    /** Half an hour ahead a clock says which alarm comes next, and that must not wake anyone. */
    @Test
    fun `the two buttons at another time are not a ring`() {
        signs.nextAlarm(at(0), now = at(-3_600))
        signs.posted(AlarmNote("clock", at(-1_800), clock = true, buttons = setOf(OFF, SNOOZE)))
        assertNull(signs.look(at(-1_800)))
        assertNull(signs.look(at(0)))
    }

    @Test
    fun `at the time a notification without both buttons is not a ring`() {
        listOf(setOf(OFF), setOf(SNOOZE), emptySet()).forEach { buttons ->
            signs = AlarmSigns()
            signs.nextAlarm(at(0), now = at(-600))
            signs.posted(AlarmNote("clock", at(0), clock = true, buttons = buttons))
            assertNull(signs.look(at(0)), "$buttons")
        }
        signs = AlarmSigns()
        signs.nextAlarm(at(0), now = at(-600))
        signs.posted(AlarmNote("other", at(0), buttons = setOf(OFF, SNOOZE)))
        assertNull(signs.look(at(0)), "not a clock")
    }

    // The sound

    @Test
    fun `a sound that comes after the notification is that alarm's`() {
        signs.posted(ringing(0))
        signs.look(at(0))
        soundOn(3)
        assertEquals(rings(since = 0, heard = true), signs.look(at(3)))
    }

    @Test
    fun `a sound that was on long before isn't`() {
        soundOn(-3_600)
        assertNull(signs.look(at(-3_600)))
        signs.posted(ringing(0))
        assertEquals(rings(since = 0, heard = false), signs.look(at(0)))
        signs.removed("ringing")
        signs.look(at(20))
        assertNull(signs.look(at(22)), "and doesn't keep it ringing")
    }

    @Test
    fun `a sound that was on when the app began to listen says nothing`() {
        signs.nextAlarm(at(0), now = at(-3))
        signs.sound(true, null)
        assertNull(signs.look(at(1)))
        signs.posted(ringing(1))
        assertEquals(rings(since = 1, heard = false), signs.look(at(1)))
    }

    @Test
    fun `the next one after it does`() {
        signs.sound(true, null)
        soundOff(-60)
        signs.nextAlarm(at(0), now = at(-60))
        soundOn(0)
        assertEquals(rings(since = 0, heard = true), signs.look(at(0)))
    }

    @Test
    fun `a sound that goes on is not a new one`() {
        soundOn(-3_600)
        signs.nextAlarm(at(0), now = at(-600))
        soundOn(0) // something else about it changed
        assertNull(signs.look(at(0)))
    }

    @Test
    fun `the end of a sound is no beginning`() {
        soundOn(-3_600)
        signs.nextAlarm(at(0), now = at(-600))
        soundOff(1)
        assertNull(signs.look(at(1)))
    }

    @Test
    fun `nor the end of an alarm that isn't its own`() {
        soundOn(-3_600)
        signs.posted(ringing(0))
        signs.look(at(0))
        soundOff(5)
        assertEquals(rings(since = 0, heard = false), signs.look(at(5)))
        assertEquals(rings(since = 0, heard = false), signs.look(at(60)))
    }

    // The end

    @Test
    fun `it ends two seconds after its notification is gone`() {
        signs.posted(ringing(0))
        signs.look(at(0))
        assertNull(signs.nextLook(), "nothing to wait for")
        signs.removed("ringing")
        assertEquals(rings(since = 0, heard = false), signs.look(at(5)))
        assertEquals(at(7), signs.nextLook())
        assertEquals(rings(since = 0, heard = false), signs.look(at(7) - 1))
        assertNull(signs.look(at(7)))
        assertNull(signs.nextLook())
        assertNull(signs.look(at(8)))
    }

    @Test
    fun `it ends when the notification turns into another`() {
        signs.posted(ringing(0))
        signs.look(at(0))
        signs.posted(AlarmNote("ringing", at(20), clock = true, buttons = setOf(OFF))) // "snoozed until 7:10"
        signs.look(at(20))
        assertNull(signs.look(at(22)))
    }

    @Test
    fun `back within the two seconds, it is the same alarm`() {
        signs.posted(ringing(0))
        signs.look(at(0))
        signs.removed("ringing")
        signs.look(at(5))
        signs.posted(ringing(6))
        assertEquals(rings(since = 0, heard = false), signs.look(at(6)))
        assertNull(signs.nextLook())
        assertEquals(rings(since = 0, heard = false), signs.look(at(60)))
    }

    @Test
    fun `once heard, it ends with the sound, even if the notification stays`() {
        signs.posted(ringing(0))
        soundOn(1)
        signs.look(at(1))
        soundOff(30)
        assertEquals(rings(since = 0, heard = true), signs.look(at(30)))
        assertEquals(at(32), signs.nextLook())
        assertNull(signs.look(at(32)))
        assertNull(signs.look(at(60)))
    }

    @Test
    fun `once heard, it goes on with the sound, even if the notification is gone`() {
        signs.posted(ringing(0))
        soundOn(1)
        signs.look(at(1))
        signs.removed("ringing")
        assertEquals(rings(since = 0, heard = true), signs.look(at(20)))
        assertEquals(rings(since = 0, heard = true), signs.look(at(60)))
    }

    @Test
    fun `a pause of the sound shorter than two seconds is no end`() {
        signs.posted(ringing(0))
        soundOn(1)
        signs.look(at(1))
        soundOff(30)
        signs.look(at(30))
        soundOn(31)
        assertEquals(rings(since = 0, heard = true), signs.look(at(31)))
        assertEquals(rings(since = 0, heard = true), signs.look(at(90)))
    }

    /** Someone corrects the phone's clock in the middle of it. */
    @Test
    fun `a clock set back doesn't keep it ringing`() {
        signs.posted(ringing(0))
        signs.look(at(0))
        signs.removed("ringing")
        signs.look(at(5))
        assertNull(signs.look(at(-3_600)))
    }

    // Again

    @Test
    fun `a notification that outlived its ringing doesn't ring again when it is written again`() {
        signs.posted(ringing(0))
        soundOn(1)
        signs.look(at(1))
        soundOff(30)
        signs.look(at(30))
        signs.look(at(32))
        signs.posted(ringing(600))
        assertNull(signs.look(at(600)))
        soundOn(601)
        assertEquals(rings(since = 601, heard = true), signs.look(at(601)), "with a sound it does")
    }

    @Test
    fun `one that left and came back rings again`() {
        signs.posted(ringing(0))
        soundOn(1)
        signs.look(at(1))
        soundOff(30)
        signs.look(at(30))
        signs.look(at(32))
        signs.removed("ringing")
        signs.posted(ringing(600))
        assertEquals(rings(since = 600, heard = false), signs.look(at(600)))
    }

    @Test
    fun `one that said in between that it was put off rings again too`() {
        signs.posted(ringing(0))
        soundOn(1)
        signs.look(at(1))
        soundOff(30)
        signs.posted(AlarmNote("ringing", at(30), clock = true, buttons = setOf(OFF)))
        signs.look(at(30))
        signs.look(at(32))
        signs.posted(ringing(600))
        assertEquals(rings(since = 600, heard = false), signs.look(at(600)))
    }

    @Test
    fun `also when it said so only later`() {
        signs.posted(ringing(0))
        soundOn(1)
        signs.look(at(1))
        soundOff(30)
        signs.look(at(30))
        signs.look(at(32))
        signs.posted(AlarmNote("ringing", at(40), clock = true, buttons = setOf(OFF)))
        assertNull(signs.look(at(40)))
        signs.posted(ringing(600))
        assertEquals(rings(since = 600, heard = false), signs.look(at(600)))
    }

    @Test
    fun `a sound up to thirty-five minutes after an alarm is that alarm again`() {
        rangAtSeven()
        soundOn(22 + 35 * 60)
        assertEquals(rings(since = 22 + 35 * 60, heard = true), signs.look(at(22 + 35 * 60)))
    }

    @Test
    fun `later it isn't`() {
        rangAtSeven()
        soundOn(23 + 35 * 60)
        assertNull(signs.look(at(23 + 35 * 60)))
    }

    /** The one that rang too loud is changed right away, and every sound tried plays as an alarm. */
    @Test
    fun `nor with the phone in someone's hand`() {
        rangAtSeven()
        soundOn(120, inUse = true)
        assertNull(signs.look(at(120)))
        assertNull(signs.look(at(125)))
    }

    @Test
    fun `an alarm at its time rings with the phone in someone's hand too`() {
        signs.nextAlarm(at(0), now = at(-600))
        soundOn(0, inUse = true)
        assertEquals(rings(since = 0, heard = true), signs.look(at(0)))
    }

    // What the clock itself says

    @Test
    fun `the clock's own word is enough, and is worth as much as its sound`() {
        assertTrue(signs.clockSays(rings = true, now = at(1)))
        assertEquals(rings(since = 1, heard = true), signs.look(at(1)))
    }

    /** A hand laid over the phone silences the alarm, and a call takes its sound: it still waits for an answer. */
    @Test
    fun `it rings until the clock says otherwise, with a sound or without`() {
        signs.clockSays(rings = true, now = at(0))
        soundOn(1)
        signs.look(at(1))
        soundOff(10)
        signs.look(at(10))
        assertEquals(rings(since = 0, heard = true), signs.look(at(60)))
    }

    @Test
    fun `and then it is over at once`() {
        signs.clockSays(rings = true, now = at(0))
        signs.look(at(0))
        assertTrue(signs.clockSays(rings = false, now = at(20)))
        assertNull(signs.look(at(20)))
        assertNull(signs.nextLook())
    }

    /** Samsung's says so each time its page comes back to the screen. */
    @Test
    fun `said again, it is the same alarm`() {
        signs.clockSays(rings = true, now = at(0))
        signs.look(at(0))
        assertFalse(signs.clockSays(rings = true, now = at(30)))
        assertEquals(rings(since = 0, heard = true), signs.look(at(30)))
    }

    @Test
    fun `one heard before the clock spoke is the same alarm`() {
        signs.nextAlarm(at(0), now = at(-600))
        soundOn(0)
        signs.look(at(0))
        assertTrue(signs.clockSays(rings = true, now = at(2)))
        assertEquals(rings(since = 0, heard = true), signs.look(at(2)))
    }

    /** Plugged to a monitor, the phone shows an alarm of Samsung's clock with its two buttons. */
    @Test
    fun `one seen before the clock spoke is the same alarm, and counts as heard from then on`() {
        signs.posted(ringing(0))
        assertEquals(rings(since = 0, heard = false), signs.look(at(0)))
        assertTrue(signs.clockSays(rings = true, now = at(2)))
        assertEquals(rings(since = 0, heard = true), signs.look(at(2)))
    }

    /** Its sound fades a moment after its page closed. */
    @Test
    fun `what still sounds when the clock says it is over is no alarm`() {
        signs.nextAlarm(at(0), now = at(-600))
        soundOn(0)
        signs.clockSays(rings = true, now = at(1))
        signs.look(at(1))
        signs.clockSays(rings = false, now = at(20))
        assertNull(signs.look(at(20)))
        assertNull(signs.look(at(21)))
    }

    /** Someone who turned it off right away opens the clock and tries another sound for it. */
    @Test
    fun `nor is what sounds in the half minute after`() {
        signs.nextAlarm(at(0), now = at(-600))
        signs.clockSays(rings = true, now = at(1))
        signs.look(at(1))
        signs.clockSays(rings = false, now = at(3))
        signs.look(at(3))
        soundOn(20)
        assertNull(signs.look(at(20)))
        soundOff(25)
        soundOn(30)
        assertNull(signs.look(at(30)))
    }

    @Test
    fun `an alarm of another app rings as ever after that`() {
        signs.clockSays(rings = true, now = at(1))
        signs.look(at(1))
        signs.clockSays(rings = false, now = at(3))
        signs.look(at(3))
        signs.nextAlarm(at(33), now = at(3))
        soundOn(33)
        assertEquals(rings(since = 33, heard = true), signs.look(at(33)))
    }

    @Test
    fun `nor does the phone's time set back silence it`() {
        signs.clockSays(rings = true, now = at(0))
        signs.look(at(0))
        signs.clockSays(rings = false, now = at(3))
        signs.look(at(3))
        signs.nextAlarm(at(-3_000), now = at(-3_600))
        soundOn(-3_000)
        assertEquals(rings(since = -3_000, heard = true), signs.look(at(-3_000)))
    }

    @Test
    fun `put off, it rings again when the clock says so and not for any sound`() {
        signs.clockSays(rings = true, now = at(0))
        signs.look(at(0))
        signs.clockSays(rings = false, now = at(20))
        signs.look(at(20))
        soundOn(200)
        assertNull(signs.look(at(200)))
        assertTrue(signs.clockSays(rings = true, now = at(320)))
        assertEquals(rings(since = 320, heard = true), signs.look(at(320)))
    }

    /** Android may close the clock in the middle of one. Samsung's rings for five minutes at most. */
    @Test
    fun `a clock that never says it stopped is believed for five minutes`() {
        signs.clockSays(rings = true, now = at(0))
        signs.look(at(0))
        assertEquals(at(300), signs.nextLook())
        assertEquals(rings(since = 0, heard = true), signs.look(at(299)))
        assertEquals(rings(since = 0, heard = true), signs.look(at(300)))
        assertEquals(at(302), signs.nextLook())
        assertNull(signs.look(at(302)))
        assertNull(signs.nextLook(), "it is over for good")
        assertNull(signs.look(at(303)), "what was said long ago begins nothing")
    }

    @Test
    fun `after that it still counts for as long as it sounds`() {
        signs.clockSays(rings = true, now = at(0))
        soundOn(1)
        signs.look(at(1))
        assertEquals(rings(since = 0, heard = true), signs.look(at(400)))
        soundOff(410)
        signs.look(at(410))
        assertNull(signs.look(at(412)))
    }

    /** The phone slept through the end of those five minutes. */
    @Test
    fun `and what the clock says then is of another alarm`() {
        signs.clockSays(rings = true, now = at(0))
        signs.look(at(0))
        assertTrue(signs.clockSays(rings = true, now = at(300)))
        assertEquals(rings(since = 300, heard = true), signs.look(at(300)))
    }

    /** The app may have begun to listen in the middle of it. */
    @Test
    fun `the clock's word ends one it never said had begun`() {
        signs.nextAlarm(at(0), now = at(-600))
        soundOn(0)
        signs.look(at(0))
        assertTrue(signs.clockSays(rings = false, now = at(10)))
        assertNull(signs.look(at(10)))
    }

    @Test
    fun `the end of nothing is no news`() {
        assertFalse(signs.clockSays(rings = false, now = at(0)))
        assertNull(signs.look(at(0)))
    }

    // Its buttons

    @Test
    fun `the buttons are those of the notification that rings`() {
        signs.posted(ringing(0))
        signs.look(at(0))
        assertEquals("ringing", signs.withButton(OFF))
        assertEquals("ringing", signs.withButton(SNOOZE))
    }

    @Test
    fun `an alarm that can't be put off has no such button`() {
        signs.posted(ringing(0, buttons = setOf(OFF)))
        signs.look(at(0))
        assertEquals("ringing", signs.withButton(OFF))
        assertNull(signs.withButton(SNOOZE))
    }

    /** With alarms at 7:00 and 7:30, "next alarm: 7:30" comes at the very moment the first one rings. Its button would turn off the second. */
    @Test
    fun `the button of an alarm still to come is never pressed`() {
        signs.nextAlarm(at(0), now = at(-600))
        soundOn(0)
        signs.posted(AlarmNote("upcoming", at(0), clock = true, buttons = setOf(OFF)))
        signs.look(at(0))
        assertNull(signs.withButton(OFF))
    }

    @Test
    fun `a clock that shows both buttons can be answered`() {
        signs.nextAlarm(at(0), now = at(-600))
        soundOn(0)
        signs.posted(AlarmNote("clock", at(1), clock = true, buttons = setOf(OFF, SNOOZE)))
        signs.look(at(1))
        assertEquals("clock", signs.withButton(SNOOZE))
    }

    /** A timer: its only button stops it. */
    @Test
    fun `so can anything that comes up by itself while it rings`() {
        soundOn(0)
        signs.posted(AlarmNote("timer", at(1), clock = true, fullScreen = true, buttons = setOf(OFF)))
        signs.look(at(1))
        assertEquals("timer", signs.withButton(OFF))
        assertNull(signs.withButton(SNOOZE))
    }

    @Test
    fun `what the clock showed before it rang can't`() {
        signs.posted(AlarmNote("put off", at(-540), clock = true, buttons = setOf(OFF, SNOOZE)))
        signs.posted(AlarmNote("timer", at(-540), clock = true, fullScreen = true, buttons = setOf(OFF)))
        signs.nextAlarm(at(0), now = at(-600))
        soundOn(0)
        assertEquals(rings(since = 0, heard = true), signs.look(at(0)))
        assertNull(signs.withButton(OFF))
        assertNull(signs.withButton(SNOOZE))
    }

    @Test
    fun `the alarm's own buttons come before any other`() {
        signs.posted(ringing(0))
        signs.look(at(0))
        signs.posted(AlarmNote("timer", at(5), clock = true, fullScreen = true, buttons = setOf(OFF)))
        signs.look(at(5))
        assertEquals("ringing", signs.withButton(OFF))
    }

    @Test
    fun `of two alarms the newest is answered`() {
        signs.posted(ringing(0, key = "first"))
        signs.look(at(0))
        signs.posted(ringing(30, key = "second"))
        signs.look(at(30))
        assertEquals("second", signs.withButton(OFF))
    }

    @Test
    fun `once it is over there is nothing to press`() {
        signs.posted(ringing(0))
        soundOn(1)
        signs.look(at(1))
        soundOff(30)
        signs.look(at(30))
        signs.look(at(32))
        assertNull(signs.withButton(OFF))
    }

    // Their names

    @Test
    fun `the names a clock gives its buttons`() {
        val off = listOf("Dismiss", "DISMISS", "Stop", "Turn off", "Dispensar", "Descartar", "Desativar", "Desligar", "Parar", "Pare", "Encerrar", "Interromper", "Ignorar", "Desligar alarme")
        val snooze = listOf("Snooze", "SNOOZE (10 MIN)", "Soneca", "Adiar", "Adiar por 5 min", "Suspender", "Ativar soneca")
        off.forEach { assertEquals(OFF, alarmButton(it), it) }
        snooze.forEach { assertEquals(SNOOZE, alarmButton(it), it) }
    }

    @Test
    fun `any other name is neither`() {
        listOf("+1 min", "Adicionar 1 min", "Ir para o alarme", "Desativar soneca", "Turn off snooze", "Cancelar soneca", "Cancel snooze", "Unsnooze", "Undismiss", "Turn on", "Abrir", "Adiado", "Nonstop", "", null)
            .forEach { assertNull(alarmButton(it), "$it") }
    }

    private companion object {
        /** 2026-12-24, seven in the morning in Brasilia. */
        const val SEVEN = 1_798_106_400_000L
    }
}
