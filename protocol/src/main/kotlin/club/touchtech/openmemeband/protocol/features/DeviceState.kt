package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * What the band says is happening to it: on the charger, on the body, wearer asleep. Read with
 * 2/78; the band also sends changes on its own (2/79). A null value wasn't in the message.
 * See docs/protocol/spec-band-settings-extra.md §8.
 */
public data class DeviceState(val charging: Boolean?, val worn: Boolean?, val asleep: Boolean?) {
    /** This state with what [update] says on top; values it leaves out stay as they were. */
    public fun with(update: DeviceState): DeviceState =
        DeviceState(update.charging ?: charging, update.worn ?: worn, update.asleep ?: asleep)

    public companion object {
        internal const val SUB_GET = 78
        internal const val SUB_CHANGED = 79
        private const val F_STATE = 48
        private const val F_CHANGE = 49

        /** 2/78: asks for the current state. */
        public fun request(): ByteArray = ProtoWriter().uint(1, Alerts.TYPE_SYSTEM).uint(2, SUB_GET).toByteArray()

        internal fun parse(subtype: Int, system: ProtoMessage?): DeviceState? = when (subtype) {
            // The reply has plain bools: 1 charging, 3 worn, 4 asleep.
            SUB_GET -> system?.message(F_STATE)?.let { DeviceState(it.bool(1), it.bool(3), it.bool(4)) }
            // Changes use 1 yes, 2 no: 1 charging, 2 worn, 3 asleep.
            SUB_CHANGED -> system?.message(F_CHANGE)?.let { DeviceState(yesNo(it.int(1)), yesNo(it.int(2)), yesNo(it.int(3))) }
            else -> null
        }

        private fun yesNo(value: Int?): Boolean? = when (value) {
            1 -> true
            2 -> false
            else -> null
        }
    }
}
