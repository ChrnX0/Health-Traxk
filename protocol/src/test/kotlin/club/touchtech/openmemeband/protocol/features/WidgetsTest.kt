package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.toHex
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Built from the format in the official app, not from a capture: no Band 10 reply has been seen yet. */
class WidgetsTest {
    private fun reply(subtype: Int, system: ProtoWriter?) = ProtoWriter().uint(1, 2).uint(2, subtype)
        .apply { if (system != null) message(4, system) }.toByteArray()

    private fun item(size: Int, function: Int, subtype: Int, name: String? = null) =
        ProtoWriter().uint(1, size).uint(2, function).uint(3, subtype).apply { if (name != null) string(4, name) }

    /** Field 9 stands for something we don't model. */
    private fun screen(sequence: Int, layout: Int, vararg items: ProtoWriter) =
        ProtoWriter().uint(1, sequence).uint(2, layout).apply { items.forEach { message(3, it) } }.uint(9, 7)

    private fun list(vararg screens: ProtoWriter, min: Int = 1, max: Int = 6) = ProtoWriter()
        .apply { screens.forEach { message(1, it) } }.message(3, ProtoWriter().uint(1, min).uint(2, max).uint(3, 511))

    private fun parsed(list: ProtoWriter): WidgetScreens =
        (Incoming.parse(2, 51, reply(51, ProtoWriter().message(28, list))) as Incoming.WidgetList).screens!!

    private val two = list(screen(1, 256, item(1, 5, 0, "Pulse"), item(1, 6, 0)), screen(2, 512, item(3, 16, 2)))

    @Test
    fun `reads carry no body`() {
        assertEquals("08021033", WidgetScreens.request().toHex())
        assertEquals("08021035", WidgetScreens.requestCatalogue().toHex())
        assertEquals("08021053", WidgetScreens.requestV3().toHex())
    }

    @Test
    fun `parses screens, limits and catalogue`() {
        val s = parsed(two)
        assertEquals(1..6, s.allowed)
        assertEquals(listOf(1, 2), s.screens.map { it.sequence })
        assertEquals(WidgetKey(3, 16, 2, 0), s.screens[1].widgets.single().key)
        assertEquals("Pulse", s.screens[0].widgets[0].name)
        val c = Incoming.parse(2, 53, reply(53, ProtoWriter().message(29, ProtoWriter().message(1, item(1, 9, 0, "Steps"))))) as Incoming.WidgetCatalogue
        assertEquals("Steps", c.widgets.single().name)
    }

    @Test
    fun `an answer without a list and limits that make no sense`() {
        assertNull((Incoming.parse(2, 51, reply(51, null)) as Incoming.WidgetList).screens)
        val s = parsed(list(screen(1, 128, item(4, 1, 0)), min = 0, max = 0))
        assertNull(s.allowed)
        assertFailsWith<IllegalArgumentException> { s.writeAll(s.screens) }
    }

    @Test
    fun `the whole list keeps unknown fields and the limits, and counts places from 1`() {
        val s = parsed(two)
        val expected = ProtoWriter()
            .message(1, screen(1, 512, item(3, 16, 2)))
            .message(1, screen(2, 256, item(1, 5, 0, "Pulse"), item(1, 6, 0)))
            .bool(2, true)
            .message(3, ProtoWriter().uint(1, 1).uint(2, 6).uint(3, 511))
        assertEquals(reply(52, ProtoWriter().message(28, expected)).toHex(), s.writeAll(s.screens.reversed()).toHex())
        assertFailsWith<IllegalArgumentException> { s.writeAll(emptyList()) }
    }

    @Test
    fun `replacing a widget sends only its screen`() {
        val s = parsed(two)
        val steps = (Incoming.parse(2, 53, reply(53, ProtoWriter().message(29, ProtoWriter().message(1, item(1, 9, 0, "Steps").uint(5, 3))))) as Incoming.WidgetCatalogue).widgets.single()
        val expected = ProtoWriter().message(
            1,
            ProtoWriter().uint(1, 1).uint(2, 256).message(3, item(1, 5, 0)).message(3, item(1, 9, 0).uint(5, 3)),
        )
        assertEquals(reply(52, ProtoWriter().message(28, expected)).toHex(), s.writeReplaced(s.screens[0], 1, steps).toHex())
        // Another size wouldn't fit the layout.
        assertFailsWith<IllegalArgumentException> { s.writeReplaced(s.screens[1], 0, steps) }
    }

    @Test
    fun `the write is acknowledged`() {
        assertEquals(Incoming.Ack(2, 52, 0), Incoming.parse(2, 52, reply(52, null)))
    }
}
