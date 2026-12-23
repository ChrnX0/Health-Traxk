package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import club.touchtech.openmemeband.protocol.wire.wireFields

/** One of the band's widgets, each a screen of its own beside the watch face. [id] is the band's number for it, [app] the name of the band's app it is from. */
public data class BandWidget(val id: Int, val name: String?, val app: String? = null)

/**
 * System.53 (2/83 read, 2/84 write): the widgets on the band, in the order they come. It takes from [min] to [max] of them.
 * The format was read in the program of firmware 3.2.7: see docs/protocol/spec-widgets.md.
 */
public data class WidgetList(val widgets: List<BandWidget>, val min: Int, val max: Int) {
    /** [raw], the bytes this list was read from, with [shown] in place of its widgets. A band says yes to more than fit and keeps the old list, so that stops here. */
    public fun applyTo(raw: ByteArray, shown: List<BandWidget>): ByteArray {
        require(shown.size in min..max) { "${shown.size} widgets where $min to $max fit" }
        require(shown.distinctBy { it.id }.size == shown.size) { "The same widget twice" }
        val list = ProtoWriter()
        for (w in shown) list.message(F_WIDGET, ProtoWriter().uint(1, w.id).apply { w.name?.let { string(2, it) } })
        return wireFields(raw).filter { it.number != F_WIDGET }.fold(list.toByteArray()) { all, field -> all + field.encoded() }
    }

    public companion object {
        internal const val SUB_CATALOGUE = 85
        private const val F_CATALOGUE = 54
        private const val F_WIDGET = 1

        public fun read(raw: ByteArray): WidgetList {
            val m = ProtoMessage.parse(raw)
            val widgets = m.messages(F_WIDGET).map { widget(it, app = null) }
            return WidgetList(widgets, min = m.int(2) ?: 0, max = m.int(3) ?: widgets.size)
        }

        /** 2/85: asks for every widget the band can show. */
        public fun requestCatalogue(): ByteArray = ProtoWriter().uint(1, Alerts.TYPE_SYSTEM).uint(2, SUB_CATALOGUE).toByteArray()

        internal fun parseCatalogue(system: ProtoMessage?): List<BandWidget> = system?.message(F_CATALOGUE)?.messages(1).orEmpty().flatMap { app ->
            app.messages(3).map { widget(it, app.string(2)) }
        }

        /** What the band is sent of [raw]: the number of each widget and nothing else, as the official app does. */
        internal fun numbers(raw: ByteArray): ProtoWriter =
            ProtoWriter().apply { read(raw).widgets.forEach { message(F_WIDGET, ProtoWriter().uint(1, it.id)) } }

        private fun widget(m: ProtoMessage, app: String?) = BandWidget(m.int(1) ?: 0, m.string(2)?.takeIf { it.isNotBlank() }, app?.takeIf { it.isNotBlank() })
    }
}
