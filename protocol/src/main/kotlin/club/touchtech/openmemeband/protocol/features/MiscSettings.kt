package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * The band's general settings: how alerts use the screen, do-not-disturb sync and how the band is
 * worn. Read one group at a time with 2/14, written with 2/15; the band also reports its own
 * changes with 2/42. A null value wasn't in the message.
 * See docs/protocol/spec-notifications-calls-find.md §5.2.
 */
public data class MiscSettings(
    val wakeScreen: Boolean? = null,
    val onlyWhenLocked: Boolean? = null,
    val onlyWhenWorn: Boolean? = null,
    val dndSync: Boolean? = null,
    /** 0 wrist, 1 clip, 2 necklace. */
    val wearingMode: Int? = null,
    /** Whether the band shows what an alert says while the wrist is down. Null too on a band without the option. */
    val whenWristDown: Boolean? = null,
) {
    /** These values with what [update] says on top; values it leaves out stay as they were. */
    public fun with(update: MiscSettings): MiscSettings = MiscSettings(
        wakeScreen = update.wakeScreen ?: wakeScreen,
        onlyWhenLocked = update.onlyWhenLocked ?: onlyWhenLocked,
        onlyWhenWorn = update.onlyWhenWorn ?: onlyWhenWorn,
        dndSync = update.dndSync ?: dndSync,
        wearingMode = update.wearingMode ?: wearingMode,
        whenWristDown = update.whenWristDown ?: whenWristDown,
    )

    public companion object {
        internal const val SUB_GET = 14
        internal const val SUB_SET = 15
        internal const val SUB_FROM_BAND = 42

        /** What [request] can ask for. */
        public const val NOTIFICATIONS: Int = 1
        public const val DND_SYNC: Int = 2
        public const val WEARING_MODE: Int = 4

        /** The wearing modes the app offers. */
        public val WEARING_MODES: List<Int> = listOf(0, 1, 2)

        private const val F_GET = 34
        private const val F_SETTINGS = 35
        private const val F_NOTIFICATIONS = 1
        private const val F_DND_SYNC = 2
        private const val F_WEARING_MODE = 3

        /** 2/14: asks for one group, e.g. [NOTIFICATIONS]. */
        public fun request(group: Int): ByteArray = command(SUB_GET, F_GET, ProtoWriter().uint(1, group))

        /**
         * 2/15: sets the options for alerts that aren't null in [settings]. Of the others, the first
         * two go as 0, "leave it"; the last two have no such value, so they are left out.
         */
        public fun writeNotifications(settings: MiscSettings): ByteArray {
            val body = ProtoWriter().uint(1, onOff(settings.wakeScreen)).uint(2, onOff(settings.onlyWhenLocked))
            settings.onlyWhenWorn?.let { body.uint(3, onOff(it)) }
            settings.whenWristDown?.let { body.uint(4, onOff(it)) }
            return command(SUB_SET, F_SETTINGS, ProtoWriter().message(F_NOTIFICATIONS, body))
        }

        /** 2/15: sets how the band is worn, one of [WEARING_MODES]. */
        public fun writeWearingMode(mode: Int): ByteArray {
            require(mode in WEARING_MODES) { "Unknown wearing mode $mode" }
            return command(SUB_SET, F_SETTINGS, ProtoWriter().message(F_WEARING_MODE, ProtoWriter().uint(1, mode)))
        }

        /** The settings in a 2/14 reply or a 2/42 report; null when there are none. */
        internal fun parse(system: ProtoMessage?): MiscSettings? {
            val m = system?.message(F_SETTINGS) ?: return null
            val n = m.message(F_NOTIFICATIONS)
            return MiscSettings(
                wakeScreen = yesNo(n?.int(1)),
                onlyWhenLocked = yesNo(n?.int(2)),
                onlyWhenWorn = yesNo(n?.int(3)),
                whenWristDown = yesNo(n?.int(4)),
                dndSync = m.message(F_DND_SYNC)?.let { it.bool(1) ?: false },
                // A left-out mode is 0, the wrist.
                wearingMode = m.message(F_WEARING_MODE)?.let { it.int(1) ?: 0 },
            ).takeIf { it != MiscSettings() }
        }

        private fun command(subtype: Int, field: Int, body: ProtoWriter) = ProtoWriter()
            .uint(1, Alerts.TYPE_SYSTEM)
            .uint(2, subtype)
            .message(Alerts.F_COMMAND_SYSTEM, ProtoWriter().message(field, body))
            .toByteArray()

        private fun onOff(value: Boolean?): Int = when (value) {
            null -> 0
            true -> 1
            false -> 2
        }

        private fun yesNo(value: Int?): Boolean? = when (value) {
            1 -> true
            2 -> false
            else -> null
        }
    }
}
