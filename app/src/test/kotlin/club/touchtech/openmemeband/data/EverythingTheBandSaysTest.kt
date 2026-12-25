package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.features.Incoming
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The other side of [EverythingTheAppSaysTest]: all that a Band 10 answers and says by itself, by [BandSays] and
 * docs/protocol/spec-message-formats.md, as the app reads it.
 */
class EverythingTheBandSaysTest {
    /** What the connection reads by itself, while it logs in and right after. */
    private val connection = setOf("1/26", "1/27", "2/1", "2/2")

    /** The band tells one group of its settings or more in these, never none. */
    private val settings = setOf("2/14 4.35", "2/42 4.35")

    /** A yes and a no to each of the commands that have both. */
    private val answers: Map<String, Pair<Fields, Fields>> = mapOf(
        "2/15" to (Fields().message(4, Fields()) to status(3)),
        "2/21" to (status(0) to status(3)),
        "2/30" to (Fields().message(4, Fields().message(10, Fields())) to Fields().message(4, Fields().message(3, Fields().text(1, "").text(2, "")))),
        "2/47" to (vibration(0) to vibration(2)),
        "2/58" to (vibration(0) to vibration(1)),
        "2/60" to (vibration(0) to vibration(2)),
        "2/61" to (vibration(0) to vibration(2)),
        "2/84" to (status(0) to status(3)),
        "4/1" to (Fields().message(6, Fields().bool(4, true)) to Fields().message(6, Fields().bool(4, false))),
        "4/2" to (Fields().message(6, Fields().bool(4, true)) to Fields().message(6, Fields().bool(4, false))),
        "4/4" to (Fields().message(6, Fields().int(5, 0)) to Fields().message(6, Fields().int(5, 3))),
        "4/11" to (face(0) to face(1)),
        "7/12" to (Fields().message(9, Fields().int(11, 0)) to Fields().message(9, Fields().int(11, 2))),
        "8/9" to health(),
        "8/11" to health(),
        "8/26" to (workout(0) to workout(1)),
        "8/62" to health(),
        "8/69" to health(),
        "8/76" to health(),
        "17/1" to (schedule { int(4, 5) } to schedule { int(4, 3) }),
        "17/2" to (schedule { int(4, 5) } to schedule { int(4, 3) }),
        "17/4" to (schedule { } to schedule { message(3, noAlarm()) }),
        "17/5" to (schedule { } to schedule { message(3, noAlarm()) }),
        "17/6" to (status(0) to status(3)),
        "17/11" to (schedule { int(13, 0) } to schedule { int(13, 2) }),
        "17/13" to (schedule { int(13, 0) } to schedule { int(13, 1) }),
        "17/17" to (schedule { int(4, 5) } to schedule { int(8, 1) }),
        "17/18" to (schedule { int(8, 0) } to schedule { int(8, 3) }),
    )

    /** The number that a new or a changed alarm gets, or 3, which one can have too; and an alarm to delete that was gone. The list read again tells. */
    private val toldByTheList = setOf("17/1", "17/2", "17/4")

    @Test
    fun `the app reads all of it`() {
        val lost = BandSays.everything().filter { (way, messages) -> (if (way in settings) messages.take(1) else messages).any { read(it) == null } }.keys
        assertEquals(connection, lost.map { it.substringBefore(' ') }.toSet())
    }

    @Test
    fun `a no is never taken for a yes, nor a yes for a no`() {
        val wrong = answers.mapValues { (command, said) -> said.toList().map { read(whole(command, it))!! } }
            .filterValues { (yes, no) -> refuses(yes) || !refuses(no) }
        assertEquals(wrong.toString(), toldByTheList, wrong.keys)
    }

    @Test
    fun `these are the ways a Band 10 has`() {
        val strange = answers.flatMap { (command, said) ->
            BandSays.strange(whole(command, said.first), no = false) + BandSays.strange(whole(command, said.second), no = true)
        }
        assertEquals(emptyList<String>(), strange)
        assertEquals(emptySet<String>(), BandSays.refusing - answers.keys)
    }

    private fun read(message: ByteArray): Incoming? = Message(message).let { Incoming.parse(it.int(1)!!, it.int(2)!!, message) }

    private fun refuses(said: Incoming): Boolean = when (said) {
        is Incoming.Ack -> said.status != 0
        is Incoming.AlarmsChanged -> (said.status ?: 0) != 0
        is Incoming.TasksChanged -> (said.error ?: 0) != 0
        is Incoming.WorldClocksChanged -> said.status != 0
        is Incoming.VibrationChanged -> said.ack != 0
        is Incoming.FaceAnswer -> !said.ok
        is Incoming.FacePrepared -> said.status != 0
        is Incoming.FaceEdited -> said.code != 0
        is Incoming.Workout -> (said.message as WorkoutMessage.Answer).code != 0
        else -> throw AssertionError("no answer to a change: $said")
    }

    private fun whole(command: String, body: Fields): ByteArray {
        val (type, subtype) = command.split('/').map { it.toInt() }
        return Fields().int(1, type).int(2, subtype).encode() + body.encode()
    }

    private fun status(code: Int) = Fields().int(SimulatedBand.STATUS, code)

    private fun vibration(code: Int) = Fields().message(4, Fields().message(43, Fields().int(1, code)))

    private fun face(code: Int) = Fields().message(6, Fields().message(13, Fields().text(1, "167210065").int(2, code)))

    private fun health() = Fields().message(10, Fields()) to Fields().message(10, Fields().bytes(3, ByteArray(0)))

    private fun workout(code: Int) = Fields().message(10, Fields().message(21, Fields().int(1, code).int(5, 2)))

    private fun schedule(body: Fields.() -> Unit) = Fields().message(19, Fields().apply(body))

    private fun noAlarm() = Fields().int(1, 0).message(2, Fields().message(2, Fields().int(1, 0).int(2, 0)).int(3, 0).bool(5, false))
}
