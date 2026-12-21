package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoPatch
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/** What a widget shows and how big it is; two widgets with the same key are the same choice. */
public data class WidgetKey(val size: Int, val function: Int, val subtype: Int, val sport: Int)

/** One widget, on a screen or in the band's catalogue. [raw] is as the band sent it. */
public class Widget internal constructor(public val key: WidgetKey, public val name: String?, internal val raw: ByteArray)

/** One widget screen. [layout] says which widget sizes it holds, in order. */
public class WidgetScreen internal constructor(
    public val sequence: Int,
    public val layout: Int,
    public val widgets: List<Widget>,
    internal val raw: ByteArray,
) {
    /** What's on the screen, without its place in the list. */
    public val content: Pair<Int, List<WidgetKey>> get() = layout to widgets.map { it.key }
}

/**
 * The band's widget screens (2/51 read, 2/52 write, 2/53 the widgets it can show). Field numbers
 * come from the official app; not yet seen on a Band 10. See docs/protocol/spec-widgets.md.
 */
public class WidgetScreens internal constructor(
    public val screens: List<WidgetScreen>,
    /** How many screens the band allows; null when it didn't say. */
    public val allowed: IntRange?,
    private val config: ByteArray?,
) {
    /** Whether the list may be written back with [count] screens. */
    public fun allows(count: Int): Boolean = allowed != null && count in allowed

    /**
     * 2/52 with the whole list, in the order of [order]: moves and removes screens. Each screen
     * keeps its bytes except its place, which counts from 1.
     */
    public fun writeAll(order: List<WidgetScreen>): ByteArray {
        require(allows(order.size)) { "${order.size} screens not allowed" }
        val list = ProtoWriter()
        order.forEachIndexed { i, s -> list.bytes(F_SCREEN, ProtoPatch(s.raw).uint(1, i + 1).toByteArray()) }
        list.bool(F_WHOLE_LIST, true)
        config?.let { list.bytes(F_CONFIG, it) }
        return command(SUB_SET, ProtoWriter().message(F_LIST, list))
    }

    /** 2/52 with only [screen], its widget at [index] replaced by [by], which must be the same size. */
    public fun writeReplaced(screen: WidgetScreen, index: Int, by: Widget): ByteArray {
        require(screen.widgets[index].key.size == by.key.size) { "Widget sizes differ" }
        val body = ProtoWriter().uint(1, screen.sequence).uint(2, screen.layout)
        screen.widgets.forEachIndexed { i, w ->
            val key = if (i == index) by.key else w.key
            val item = ProtoWriter().uint(1, key.size).uint(2, key.function).uint(3, key.subtype)
            if (key.sport != 0) item.uint(5, key.sport)
            body.message(3, item)
        }
        return command(SUB_SET, ProtoWriter().message(F_LIST, ProtoWriter().message(F_SCREEN, body)))
    }

    public companion object {
        internal const val SUB_GET = 51
        internal const val SUB_SET = 52
        internal const val SUB_CATALOGUE = 53

        /** Newer bands may use another set of commands; its read is 2/83. */
        private const val SUB_GET_V3 = 83

        private const val F_LIST = 28
        private const val F_CATALOGUE = 29
        private const val F_SCREEN = 1
        private const val F_WHOLE_LIST = 2
        private const val F_CONFIG = 3

        public fun request(): ByteArray = command(SUB_GET, null)

        public fun requestCatalogue(): ByteArray = command(SUB_CATALOGUE, null)

        /** Only to learn whether the band answers it: the reply isn't decoded, just logged. */
        public fun requestV3(): ByteArray = command(SUB_GET_V3, null)

        internal fun parse(system: ProtoMessage?): WidgetScreens? {
            val raw = system?.bytes(F_LIST) ?: return null
            val config = ProtoMessage.parse(raw).bytes(F_CONFIG)
            val allowed = config?.let {
                val m = ProtoMessage.parse(it)
                val min = m.int(1) ?: 0
                val max = m.int(2) ?: 0
                (min..max).takeIf { min > 0 && max >= min }
            }
            val screens = RawFields.repeated(raw, F_SCREEN).map { b ->
                val m = ProtoMessage.parse(b)
                WidgetScreen(m.int(1) ?: 0, m.int(2) ?: 0, RawFields.repeated(b, 3).map(::widget), b)
            }
            return WidgetScreens(screens, allowed, config)
        }

        internal fun parseCatalogue(system: ProtoMessage?): List<Widget> =
            system?.bytes(F_CATALOGUE)?.let { RawFields.repeated(it, 1).map(::widget) }.orEmpty()

        private fun widget(raw: ByteArray): Widget {
            val m = ProtoMessage.parse(raw)
            return Widget(WidgetKey(m.int(1) ?: 0, m.int(2) ?: 0, m.int(3) ?: 0, m.int(5) ?: 0), m.string(4)?.takeIf { it.isNotBlank() }, raw)
        }

        private fun command(subtype: Int, system: ProtoWriter?): ByteArray = ProtoWriter()
            .uint(1, Alerts.TYPE_SYSTEM)
            .uint(2, subtype)
            .apply { if (system != null) message(Alerts.F_COMMAND_SYSTEM, system) }
            .toByteArray()
    }
}
