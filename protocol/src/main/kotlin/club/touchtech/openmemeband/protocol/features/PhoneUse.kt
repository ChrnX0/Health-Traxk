package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * Whether the phone is in use while its owner may be falling asleep (type 23, payload `Command.25`). Someone lying still with a
 * phone in hand looks asleep to a wrist, so the band asks: how the screen is, for as long as it doesn't see its wearer awake, and,
 * while the phone is unlocked, whether it moves. It never replies to an answer: it takes the owner of a phone in use for awake.
 * See docs/protocol/spec-phone-use.md.
 */
public object PhoneUse {
    public const val TYPE: Int = 23

    /** What the band asks. Each comes with a body of zeros that says nothing. */
    public enum class Ask(internal val subtype: Int) {
        /** 23/17: say how the screen is, now and whenever that changes. */
        WATCH(17),

        /** 23/18: no more, the wearer is awake. */
        STOP_WATCHING(18),

        /** 23/20: count how many times the phone moves from now on. */
        TRACE(20),

        /** 23/21: say how many times it moved since [TRACE]. */
        FINISH_TRACE(21),
    }

    public enum class Screen(internal val code: Int) { OFF(0), LOCKED(1), UNLOCKED(2) }

    /**
     * 23/19: how the screen is. The other two fields go as "not known": whether the phone is in a hand, which only Xiaomi's own
     * phones tell, and what kind of app is open.
     */
    public fun state(screen: Screen): ByteArray = command(SUB_STATE, F_STATE, 0, screen.code, 0)

    /**
     * 23/22: how many times the phone moved, see [Trace]. One is enough for a phone in use. The other four numbers, the angle it is
     * held at, its spread and mean, and the light around it, the band only writes in its own log: they go as zeros.
     */
    public fun trace(moves: Int): ByteArray = command(SUB_TRACE, F_TRACE, 0, moves.coerceIn(0, MOST_MOVES), 0, 0, 0)

    /**
     * Counts how many times a phone moved, from what its accelerometer feels. Xiaomi's app counts every new angle in whole degrees
     * instead: a phone at rest between two of them never seems still, and one held level above the face has no angle.
     * For one thread at a time.
     */
    public class Trace {
        private var x = 0f
        private var y = 0f
        private var z = 0f
        private var began = false

        public var moves: Int = 0
            private set

        /** The pull on the phone's three axes, in m/s². The first one only says how it lies. */
        public fun felt(x: Float, y: Float, z: Float) {
            val (dx, dy, dz) = Triple(x - this.x, y - this.y, z - this.z)
            if (began && dx * dx + dy * dy + dz * dz < MOVED * MOVED) return
            if (began) moves++
            began = true
            this.x = x
            this.y = y
            this.z = z
        }
    }

    /** Every field is required by the band's program, so zeros are written too. */
    private fun command(subtype: Int, field: Int, vararg values: Int): ByteArray {
        val body = ProtoWriter()
        values.forEachIndexed { i, value -> body.uint(i + 1, value) }
        return ProtoWriter().uint(1, TYPE).uint(2, subtype).message(F_COMMAND, ProtoWriter().message(field, body)).toByteArray()
    }

    private const val SUB_STATE = 19
    private const val SUB_TRACE = 22
    private const val F_COMMAND = 25
    private const val F_STATE = 16
    private const val F_TRACE = 17

    /** The band keeps the number in 16 bits, one of them for the sign. */
    private const val MOST_MOVES = 0x7FFF

    /** What gravity changes by when a phone tilts 2 degrees, from where Android itself says that a phone moved (its idle mode). */
    private const val MOVED = 0.34f
}
