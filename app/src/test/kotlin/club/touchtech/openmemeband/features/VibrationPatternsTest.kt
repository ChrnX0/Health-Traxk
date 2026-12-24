package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.BandVibrations
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.VibrationSegment
import club.touchtech.openmemeband.protocol.features.VibrationStrength
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The vibrations the band keeps: made, used, renamed, deleted and brought back. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class VibrationPatternsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()
    private val band = BandVibrations()
    private val ended = mutableListOf<Pair<ListEdit, SettingOutcome>>()

    /** Changes the band says yes to and doesn't make, those it says no to, and those it says it has no room for. */
    private var ignores = emptySet<Int>()
    private var refuses = emptySet<Int>()
    private var noRoomFor = emptySet<Int>()

    /** The band has nothing to say, or won't once it has taken this change. */
    private var silent = false
    private var silentAfter: Int? = null

    private val rhythm = listOf(VibrationSegment(200), VibrationSegment(100, null), VibrationSegment(300, VibrationStrength.LIGHT))

    @Before
    fun forget() {
        context.filesDir.listFiles()?.forEach { it.delete() }
    }

    private fun TestScope.patterns() = VibrationPatterns(context, link, backgroundScope) { edit, outcome -> ended += edit to outcome }.also { patterns ->
        link.onSend = { bytes -> reply(Message(bytes))?.let(patterns::onBand) }
        runCurrent()
    }

    private fun reply(command: Message): Incoming? {
        if (silent) return null
        val subtype = command.int(2)!!
        if (subtype == silentAfter) silent = true
        val answer = Fields().int(1, 2).int(2, subtype)
        when (subtype) {
            46 -> answer.message(4, band.list())
            47, 58, 60, 61 -> when (subtype) {
                in refuses -> answer.int(100, 1)
                in ignores -> answer.int(100, 0)
                in noRoomFor -> answer.int(100, 0).message(4, Fields().message(43, Fields().int(1, 1)))
                else -> answer.int(100, 0).message(4, Fields().message(43, Fields().int(1, band.change(subtype, command.message(4)!!))))
            }
            else -> {
                band.play(command.message(4))
                return null
            }
        }
        return Incoming.parse(2, subtype, answer.encode())
    }

    /** Long enough for any change here to end. */
    private fun TestScope.wait() = advanceTimeBy(20_000)

    /** [change] gets to the band, which says nothing from then on. */
    private fun TestScope.loseTheAnswerTo(subtype: Int, change: () -> Unit) {
        silentAfter = subtype
        change()
        wait()
    }

    /** The connection was gone and is back. */
    private fun TestScope.comeBack(patterns: VibrationPatterns) {
        silentAfter = null
        silent = false
        patterns.onDisconnected()
        patterns.refresh()
        wait()
    }

    private fun TestScope.deletions(patterns: VibrationPatterns) = mutableListOf<DeletedVibration>().also { list ->
        backgroundScope.launch { patterns.deleted.collect { list += it } }
        runCurrent()
    }

    @Test
    fun `a rhythm made here is stored, checked and only then used`() = runTest {
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        assertEquals(listOf("2/46", "2/58", "2/46", "2/47", "2/46"), link.commands)
        assertEquals("[1 Corrida +200/0 -100/0 +300/2 for 4]", band.stored.toString())
        assertEquals(1, band.uses[4])
        assertEquals(VibrationStatus.IDLE, patterns.status.value)
        assertEquals(listOf(ListEdit.SAVE to SettingOutcome.CONFIRMED), ended)
        assertEquals(mapOf("Corrida" to rhythm), patterns.rhythms.value)
    }

    @Test
    fun `a rhythm can be stored before any alert uses it`() = runTest {
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = null)
        wait()
        assertEquals(1, band.stored.size)
        assertEquals(setOf(0), band.uses.values.toSet())
        assertEquals(VibrationStatus.IDLE, patterns.status.value)
    }

    @Test
    fun `whoever made it hears how it ended`() = runTest {
        val patterns = patterns()
        val saved = patterns.create("Corrida", rhythm, eventType = 4)!!
        wait()
        assertEquals(VibrationStatus.IDLE, saved.await())
        ignores = setOf(58)
        val lost = patterns.create("Sono", rhythm, eventType = 4)!!
        wait()
        assertEquals(VibrationStatus.NOT_SAVED, lost.await())
    }

    @Test
    fun `the phone remembers a rhythm after the app is closed`() = runTest {
        patterns().create("Corrida", rhythm, eventType = 4)
        wait()
        assertEquals(mapOf("Corrida" to rhythm), patterns().rhythms.value)
    }

    @Test
    fun `a name the band cuts short is how the phone knows it too`() = runTest {
        band.nameLength = 6
        val patterns = patterns()
        patterns.create("Corrida longa", rhythm, eventType = 4)
        wait()
        assertEquals(1, band.uses[4])
        assertEquals(setOf("Corrid"), patterns.rhythms.value.keys)
    }

    @Test
    fun `a rhythm the band didn't keep isn't used nor remembered`() = runTest {
        ignores = setOf(58)
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        assertEquals(listOf("2/46", "2/58", "2/46"), link.commands)
        assertEquals(VibrationStatus.NOT_SAVED, patterns.status.value)
        assertEquals(listOf(ListEdit.SAVE to SettingOutcome.KEPT_OTHER), ended)
        assertTrue(patterns.rhythms.value.isEmpty())
    }

    @Test
    fun `a full band is asked nothing more`() = runTest {
        band.room = 0
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        assertEquals(listOf("2/46"), link.commands)
        assertEquals(VibrationStatus.FULL, patterns.status.value)
    }

    @Test
    fun `a band that says it is full is believed over its own list`() = runTest {
        noRoomFor = setOf(58)
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        assertEquals(VibrationStatus.FULL, patterns.status.value)
    }

    @Test
    fun `a band that doesn't answer is told apart from one that didn't keep the change`() = runTest {
        silent = true
        val patterns = patterns()
        val saved = patterns.create("Corrida", rhythm, eventType = 4)!!
        wait()
        assertEquals(VibrationStatus.NO_ANSWER, saved.await())
        assertEquals(VibrationStatus.NO_ANSWER, patterns.status.value)
        assertEquals(listOf(ListEdit.SAVE to SettingOutcome.NO_REPLY), ended)
    }

    @Test
    fun `trying again after the band kept the rhythm but not its use stores no second copy`() = runTest {
        ignores = setOf(47)
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        assertEquals(VibrationStatus.NOT_SAVED, patterns.status.value)
        ignores = emptySet()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        assertEquals(VibrationStatus.IDLE, patterns.status.value)
        assertEquals("[1 Corrida +200/0 -100/0 +300/2 for 4]", band.stored.toString())
        assertEquals(1, band.uses[4])
    }

    @Test
    fun `trying again after a silence finds the rhythm the band had kept`() = runTest {
        val patterns = patterns()
        loseTheAnswerTo(58) { patterns.create("Corrida", rhythm, eventType = 4) }
        assertEquals(VibrationStatus.NO_ANSWER, patterns.status.value)
        comeBack(patterns)
        assertEquals("the phone knows it now", mapOf("Corrida" to rhythm), patterns.rhythms.value)
        assertFalse("it is the one being saved", patterns.taken("Corrida", rhythm = rhythm))
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        assertEquals(1, band.stored.size)
        assertEquals(1, band.uses[4])
    }

    @Test
    fun `a name the band already has isn't stored again for another rhythm`() = runTest {
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = null)
        wait()
        patterns.create("Corrida", listOf(VibrationSegment(900)), eventType = 4)
        wait()
        assertEquals(VibrationStatus.NOT_SAVED, patterns.status.value)
        assertEquals("[1 Corrida +200/0 -100/0 +300/2 for 4]", band.stored.toString())
        assertEquals(0, band.uses[4])
        assertEquals(mapOf("Corrida" to rhythm), patterns.rhythms.value)
    }

    @Test
    fun `a new name whose answer was lost shows once the band is back`() = runTest {
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        loseTheAnswerTo(60) { patterns.rename(1, "Pulo") }
        assertEquals(VibrationStatus.NO_ANSWER, patterns.status.value)
        comeBack(patterns)
        assertEquals(mapOf("Pulo" to rhythm), patterns.rhythms.value)
        link.sent.clear()
        patterns.rename(1, "Pulo")
        wait()
        assertEquals("there is nothing left to do", listOf("2/46"), link.commands)
        assertEquals(VibrationStatus.IDLE, patterns.status.value)
    }

    @Test
    fun `a deletion whose answer was lost can still be undone once the band is back`() = runTest {
        val patterns = patterns()
        val deleted = deletions(patterns)
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        loseTheAnswerTo(61) { patterns.delete(1) }
        assertEquals(VibrationStatus.NO_ANSWER, patterns.status.value)
        assertTrue("nobody knows yet", deleted.isEmpty())
        assertEquals(setOf("Corrida"), patterns.rhythms.value.keys)
        comeBack(patterns)
        assertEquals(listOf(DeletedVibration("Corrida", rhythm, listOf(4))), deleted)
        assertTrue(patterns.rhythms.value.isEmpty())
        link.sent.clear()
        patterns.delete(1)
        wait()
        assertEquals("there is nothing left to do", listOf("2/46"), link.commands)
        assertEquals(VibrationStatus.IDLE, patterns.status.value)
        assertEquals("it was deleted once", 1, deleted.size)
    }

    @Test
    fun `losing the band halfway ends the change and says so`() = runTest {
        val patterns = patterns()
        val saved = patterns.create("Corrida", rhythm, eventType = 4)!!
        runCurrent()
        assertEquals(listOf("2/46", "2/58"), link.commands)
        patterns.onDisconnected()
        wait()
        assertEquals(VibrationStatus.NO_ANSWER, saved.await())
        assertEquals(listOf("2/46", "2/58"), link.commands)
        assertEquals(VibrationStatus.IDLE, patterns.status.value)
        assertNull(patterns.settings.value)
        assertEquals(listOf(ListEdit.SAVE to SettingOutcome.NO_REPLY), ended)
    }

    @Test
    fun `a list without the kinds of alert doesn't replace the whole one`() = runTest {
        val patterns = patterns()
        patterns.refresh()
        wait()
        patterns.onBand(Incoming.parse(2, 46, Fields().int(1, 2).int(2, 46).message(4, Fields().message(38, Fields().int(2, 50))).encode())!!)
        assertEquals(7, patterns.settings.value!!.assignments.size)
    }

    @Test
    fun `spaces around a name are left out`() = runTest {
        val patterns = patterns()
        patterns.create(" Corrida ", rhythm, eventType = null)
        wait()
        assertEquals("Corrida", band.stored.single().name)
        patterns.rename(1, " Pulo ")
        wait()
        assertEquals("Pulo", band.stored.single().name)
        assertEquals(setOf("Pulo"), patterns.rhythms.value.keys)
    }

    @Test
    fun `a change asked for while the list is being read waits for it`() = runTest {
        silent = true
        val patterns = patterns()
        patterns.refresh()
        runCurrent()
        silent = false
        patterns.create("Corrida", rhythm, eventType = 4)
        runCurrent()
        assertEquals(listOf("2/46"), link.commands)
        wait()
        assertEquals(1, band.stored.size)
        assertEquals(VibrationStatus.IDLE, patterns.status.value)
    }

    @Test
    fun `only one change at a time`() = runTest {
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        assertNull(patterns.create("Corrida", rhythm, eventType = 4))
        wait()
        assertEquals(1, band.stored.size)
    }

    @Test
    fun `out of reach nothing is promised`() = runTest {
        link.isReady = false
        assertNull(patterns().create("Corrida", rhythm, eventType = 4))
    }

    @Test
    fun `a rhythm made here serves another alert without a second copy`() = runTest {
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        patterns.choose(3, "Corrida")
        wait()
        assertEquals(1, band.stored.size)
        assertEquals(1, band.uses[3])
    }

    @Test
    fun `on a band that never had it the rhythm is stored first`() = runTest {
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        band.stored.clear()
        band.uses[4] = 0
        patterns.choose(3, "Corrida")
        wait()
        assertEquals("[1 Corrida +200/0 -100/0 +300/2 for 3]", band.stored.toString())
        assertEquals(1, band.uses[3])
    }

    @Test
    fun `one of the app's own whose name the band cut is found again`() = runTest {
        band.nameLength = 6
        val patterns = patterns()
        patterns.choose(4, VibrationPreset.HEARTBEAT)
        wait()
        patterns.choose(1, VibrationPreset.HEARTBEAT)
        wait()
        assertEquals("[1 HT Hea +120 -100 +250 -500 +120 -100 +250 for 4]", band.stored.toString())
        assertEquals(1, band.uses[4])
        assertEquals(1, band.uses[1])
    }

    @Test
    fun `a new name goes to the band and to the phone`() = runTest {
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        link.sent.clear()
        patterns.rename(1, "Pulo")
        wait()
        assertEquals(listOf("2/46", "2/60", "2/46"), link.commands)
        assertEquals("Pulo", band.stored.single().name)
        assertEquals(mapOf("Pulo" to rhythm), patterns.rhythms.value)
        assertEquals(VibrationStatus.IDLE, patterns.status.value)
    }

    @Test
    fun `a new name the band turns down leaves the old one`() = runTest {
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        refuses = setOf(60)
        patterns.rename(1, "Pulo")
        wait()
        assertEquals(VibrationStatus.REFUSED, patterns.status.value)
        assertEquals(setOf("Corrida"), patterns.rhythms.value.keys)
        assertEquals(ListEdit.SAVE to SettingOutcome.REFUSED, ended.last())
        // An old "no" isn't the answer to a new try.
        refuses = emptySet()
        ignores = setOf(60)
        patterns.rename(1, "Pulo")
        wait()
        assertEquals(VibrationStatus.NOT_SAVED, patterns.status.value)
    }

    @Test
    fun `a vibration in use is let go of before it is deleted`() = runTest {
        val patterns = patterns()
        val deleted = deletions(patterns)
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        band.uses[1] = 1
        link.sent.clear()
        patterns.delete(1)
        wait()
        assertEquals(listOf("2/46", "2/47", "2/46", "2/47", "2/46", "2/61", "2/46"), link.commands)
        assertTrue(band.stored.isEmpty())
        assertEquals(setOf(0), band.uses.values.toSet())
        assertTrue(patterns.rhythms.value.isEmpty())
        assertEquals(ListEdit.DELETE to SettingOutcome.CONFIRMED, ended.last())
        assertEquals(listOf(DeletedVibration("Corrida", rhythm, listOf(1, 4))), deleted)
    }

    @Test
    fun `what was deleted comes back where it was used`() = runTest {
        val patterns = patterns()
        val deleted = deletions(patterns)
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        patterns.choose(1, "Corrida")
        wait()
        patterns.delete(1)
        wait()
        patterns.restore(deleted.single())
        wait()
        assertEquals("[1 Corrida +200/0 -100/0 +300/2 for 1]", band.stored.toString())
        assertEquals(1, band.uses[1])
        assertEquals(1, band.uses[4])
        assertEquals(setOf("Corrida"), patterns.rhythms.value.keys)
        assertEquals(ListEdit.RESTORE to SettingOutcome.CONFIRMED, ended.last())
    }

    @Test
    fun `an Undo tapped the moment the vibration is gone waits for the deletion to end`() = runTest {
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        // By then the deletion still has things to write down on the phone.
        var undone: Deferred<VibrationStatus>? = null
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { patterns.deleted.collect { undone = patterns.restore(it) } }
        patterns.delete(1)
        wait()
        assertEquals(VibrationStatus.IDLE, undone?.await())
        assertEquals(1, band.uses[4])
        assertEquals(setOf("Corrida"), patterns.rhythms.value.keys)
        assertEquals(listOf(ListEdit.DELETE to SettingOutcome.CONFIRMED, ListEdit.RESTORE to SettingOutcome.CONFIRMED), ended.takeLast(2))
    }

    @Test
    fun `an Undo waits for whatever else is being saved`() = runTest {
        val patterns = patterns()
        val deleted = deletions(patterns)
        patterns.create("Corrida", rhythm, eventType = null)
        wait()
        patterns.delete(1)
        wait()
        val other = patterns.create("Pulo", listOf(VibrationSegment(500)), eventType = 4)!!
        val undone = patterns.restore(deleted.single())
        assertNull("one Undo doesn't open the way for the rest", patterns.create("Terceira", rhythm, eventType = null))
        wait()
        assertEquals(VibrationStatus.IDLE, other.await())
        assertEquals(VibrationStatus.IDLE, undone?.await())
        assertEquals(listOf("Pulo", "Corrida"), band.stored.map { it.name })
    }

    @Test
    fun `an Undo and what it waits for end together when the band leaves`() = runTest {
        val patterns = patterns()
        val deleted = deletions(patterns)
        patterns.create("Corrida", rhythm, eventType = null)
        wait()
        patterns.delete(1)
        wait()
        val other = patterns.create("Pulo", listOf(VibrationSegment(500)), eventType = 4)!!
        val undone = patterns.restore(deleted.single())
        runCurrent()
        ended.clear()
        link.sent.clear()
        patterns.onDisconnected()
        runCurrent()
        assertEquals(setOf(ListEdit.SAVE to SettingOutcome.NO_REPLY, ListEdit.RESTORE to SettingOutcome.NO_REPLY), ended.toSet())
        wait()
        assertEquals(VibrationStatus.NO_ANSWER, other.await())
        assertEquals(VibrationStatus.NO_ANSWER, undone?.await())
        assertEquals(VibrationStatus.IDLE, patterns.status.value)
        assertEquals(emptyList<String>(), link.commands)
    }

    @Test
    fun `one made elsewhere is deleted without a way back`() = runTest {
        band.stored += BandVibrations.Stored(4, "vibrate4", "+500", 4)
        val patterns = patterns()
        val deleted = deletions(patterns)
        patterns.delete(4)
        wait()
        assertTrue(band.stored.isEmpty())
        assertEquals(listOf(DeletedVibration("vibrate4", null, emptyList())), deleted)
    }

    @Test
    fun `one of the app's own can be brought back too`() = runTest {
        val patterns = patterns()
        val deleted = deletions(patterns)
        patterns.choose(4, VibrationPreset.SHORT)
        wait()
        patterns.delete(1)
        wait()
        assertEquals(listOf(VibrationSegment(150)), deleted.single().rhythm)
        // It isn't one the person made.
        patterns.restore(deleted.single())
        wait()
        assertEquals(1, band.uses[4])
        assertTrue(patterns.rhythms.value.isEmpty())
    }

    @Test
    fun `nothing is deleted while an alert still uses it`() = runTest {
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        refuses = setOf(47)
        link.sent.clear()
        patterns.delete(1)
        wait()
        assertFalse("2/61" in link.commands)
        assertEquals(1, band.stored.size)
        assertEquals(VibrationStatus.REFUSED, patterns.status.value)
        assertEquals(setOf("Corrida"), patterns.rhythms.value.keys)
    }

    @Test
    fun `a deletion the band turns down gives the alerts back what they used`() = runTest {
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = 4)
        wait()
        patterns.choose(1, "Corrida")
        wait()
        refuses = setOf(61)
        patterns.delete(1)
        wait()
        assertEquals(1, band.uses[1])
        assertEquals(1, band.uses[4])
        assertEquals(VibrationStatus.REFUSED, patterns.status.value)
    }

    @Test
    fun `a vibration that stayed on the band stays on the phone`() = runTest {
        val patterns = patterns()
        val deleted = deletions(patterns)
        patterns.create("Corrida", rhythm, eventType = null)
        wait()
        ignores = setOf(61)
        patterns.delete(1)
        wait()
        assertEquals(VibrationStatus.NOT_SAVED, patterns.status.value)
        assertEquals(setOf("Corrida"), patterns.rhythms.value.keys)
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun `the band's own vibrations are never renamed or deleted`() = runTest {
        band.stored += listOf(BandVibrations.Stored(255, "Wave", "", null), BandVibrations.Stored(128, "None", "", null))
        val patterns = patterns()
        patterns.delete(255)
        wait()
        patterns.rename(128, "Pulo")
        wait()
        assertEquals(listOf("2/46", "2/46"), link.commands)
    }

    @Test
    fun `a rhythm kept only by the phone can be forgotten, and taken back`() = runTest {
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = null)
        wait()
        patterns.forget("Corrida")
        runCurrent()
        assertTrue(patterns.rhythms.value.isEmpty())
        patterns.keep("Corrida", rhythm)
        runCurrent()
        assertEquals(mapOf("Corrida" to rhythm), patterns.rhythms.value)
    }

    @Test
    fun `trying a rhythm stores nothing, and it can be stopped`() = runTest {
        val patterns = patterns()
        assertTrue(patterns.play(rhythm))
        assertTrue(patterns.stop())
        assertTrue("one the band has, as for an alarm", patterns.playStored(3, 251))
        assertEquals(listOf("+200/0 -100/0 +300/2", "stop", "3:251"), band.played)
        assertTrue(band.stored.isEmpty())
        link.isReady = false
        assertFalse(patterns.play(rhythm))
    }

    @Test
    fun `two vibrations can't share a name`() = runTest {
        band.stored += BandVibrations.Stored(4, "Sono", "+500", 4)
        val patterns = patterns()
        patterns.create("Corrida", rhythm, eventType = null)
        wait()
        assertTrue(patterns.taken(" corrida "))
        assertTrue(patterns.taken("SONO"))
        assertTrue(patterns.taken("HT Short"))
        assertFalse(patterns.taken("Pulo"))
        assertFalse("its own name", patterns.taken("corrida", except = "Corrida"))
        assertFalse("the same rhythm under the same name", patterns.taken("Corrida", rhythm = rhythm))
        assertTrue(patterns.taken("Corrida", rhythm = listOf(VibrationSegment(900))))
        assertTrue(patterns.taken("Sono", rhythm = rhythm))
    }

    /** What keeps a rhythm runs on several threads: one that was read before another was kept must not undo it. */
    @Test
    fun `rhythms kept at the same moment are all there`() {
        val names = List(40) { "Ritmo $it" }
        val ready = CountDownLatch(1)
        names.map { name ->
            thread {
                ready.await()
                RhythmLibrary.keep(context, name, rhythm)
            }
        }.also { ready.countDown() }.forEach { it.join() }
        assertEquals(names.toSet(), RhythmLibrary.all(context).keys)
    }
}
