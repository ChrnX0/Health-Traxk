package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * An alarm of the phone's that rings on the band too: 17/16, Schedule field 16. The band rings it for a minute, also in Do Not
 * Disturb and off the wrist, with a button to snooze it and one to turn it off, and then says how that ended:
 * [Incoming.PhoneAlarmAnswer]. Read in the program of firmware 3.2.7 and not tried on a band, see
 * docs/protocol/spec-weather-music-schedule.md §3.5.
 */
public object PhoneAlarm {
    /** Rings it, in the place of any alarm that already rings there. [id] comes back in the answer; [at] is when it was for, in seconds. */
    public fun ring(id: Long, at: Long): ByteArray = command(RING, ProtoWriter().uint(1, id).uint(2, at))

    /** Stops it, for it is over on the phone. The band doesn't look at [id]: this stops an alarm of its own just the same. */
    public fun over(id: Long): ByteArray = command(OFF, ProtoWriter().uint(1, id))

    private fun command(action: Int, alarm: ProtoWriter): ByteArray = ProtoWriter()
        .uint(1, Alarms.TYPE).uint(2, SUB)
        .message(Alarms.F_COMMAND, ProtoWriter().message(F_RING, ProtoWriter().uint(1, action).message(2, alarm)))
        .toByteArray()

    internal fun parse(schedule: ProtoMessage?): Incoming.PhoneAlarmAnswer? {
        val ring = schedule?.message(F_RING) ?: return null
        val id = ring.message(2)?.uint(1) ?: return null
        return when (ring.int(1)) {
            OFF -> Incoming.PhoneAlarmAnswer(id, off = true)
            SNOOZED -> Incoming.PhoneAlarmAnswer(id, off = false)
            else -> null
        }
    }

    internal const val SUB = 16
    private const val F_RING = 16
    private const val RING = 0
    private const val OFF = 1
    private const val SNOOZED = 2
}
