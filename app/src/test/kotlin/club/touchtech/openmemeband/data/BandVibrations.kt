package club.touchtech.openmemeband.data

import java.util.concurrent.CopyOnWriteArrayList

/**
 * The vibrations of a made-up Band 10. The alerts it lists and what it offers each of them are what a real one sent
 * (docs/protocol/spec-vibration.md §9). What it does with a change follows the official app: no band was seen doing it yet.
 */
class BandVibrations {
    /** [rhythm] is written "+200/0 -100/0 +300/2": the motor on or still, for how long, and the strength when one was sent. */
    class Stored(val id: Int, var name: String, val rhythm: String, val event: Int?) {
        override fun toString() = "$id $name $rhythm for $event"
    }

    val stored = CopyOnWriteArrayList<Stored>()

    /** The vibration each kind of alert uses; 0 is the default. */
    val uses = linkedMapOf(1 to 0, 2 to 0, 3 to 0, 4 to 0, 5 to 0, 7 to 0, 8 to 0)
    private val builtIn = mapOf(1 to 12, 3 to 48, 4 to 3)

    var room = 50

    /** The longest name it keeps. It cuts the rest off. */
    var nameLength = Int.MAX_VALUE

    /** What it was told to play: a rhythm, or "event:id" for one it already has. And "stop". */
    val played = CopyOnWriteArrayList<String>()

    /** The answer to 2/46. */
    fun list(): Fields = Fields().message(
        38,
        Fields().apply {
            uses.forEach { (event, id) -> message(1, Fields().int(1, event).int(2, id).apply { builtIn[event]?.let { int(3, it) } }) }
            int(2, room)
            stored.forEach { s -> message(3, Fields().int(1, s.id).text(2, s.name).apply { s.event?.let { int(4, it) } }) }
            int(4, 2)
        },
    )

    /** Takes a 2/47, 2/58, 2/60 or 2/61. Says 0 for done, 1 for no room and [FAILED], also for an id it doesn't have. */
    fun change(subtype: Int, system: Message): Int {
        when (subtype) {
            47 -> system.message(39)!!.let { uses[it.int(1)!!] = it.int(2)!! }
            58 -> {
                if (stored.size >= room) return 1
                val new = system.message(40)!!
                stored += Stored(new.int(1)!!, new.text(2)!!.take(nameLength), written(new.all(3)), new.int(4))
            }
            60 -> {
                val new = system.message(40)!!
                (stored.firstOrNull { it.id == new.int(1) } ?: return FAILED).name = new.text(2)!!.take(nameLength)
            }
            61 -> if (!stored.removeAll { it.id == system.message(42)!!.int(1) }) return FAILED
        }
        return 0
    }

    /** A real one says nothing to these two. */
    fun play(system: Message?) {
        played += system?.message(41)?.let { play -> play.message(2)?.let { "${it.int(1)}:${it.int(2)}" } ?: written(play.all(1)) } ?: "stop"
    }

    private fun written(segments: List<ByteArray>) = segments.map(::Message).joinToString(" ") {
        (if (it.int(1) == 1) "+" else "-") + it.int(2) + (it.int(3)?.let { strength -> "/$strength" } ?: "")
    }

    companion object {
        const val FAILED = 2
    }
}
