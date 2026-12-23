package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.toHex
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The formats were read in the program of firmware 3.2.7: no reply of a real band has been seen yet. */
class WidgetsTest {
    private fun widget(id: Int, name: String? = null) = ProtoWriter().uint(1, id).apply { if (name != null) string(2, name) }

    private fun list(vararg widgets: ProtoWriter, limits: Boolean = true): ByteArray = ProtoWriter()
        .apply { widgets.forEach { message(1, it) } }
        .apply { if (limits) uint(2, 0).uint(3, 8) }
        .toByteArray()

    private fun reply(subtype: Int, field: Int, body: ByteArray) =
        ProtoWriter().uint(1, 2).uint(2, subtype).message(4, ProtoWriter().bytes(field, body)).toByteArray()

    private val today = BandWidget(0x130001, "Estatísticas de hoje")
    private val pulse = BandWidget(0x50001, "Frequência cardíaca")
    private val sleep = BandWidget(0xc0001, "Sono")
    private val two = list(widget(0x130001, "Estatísticas de hoje"), widget(0x50001, "Frequência cardíaca"))

    @Test
    fun `both reads carry no body`() {
        assertEquals("08021053", DeviceSettings.request(SettingKind.WIDGETS).toHex())
        assertEquals("08021055", WidgetList.requestCatalogue().toHex())
    }

    @Test
    fun `the widgets come in the band's order, with how many it takes`() {
        val event = Incoming.parse(2, 83, reply(83, 53, two)) as Incoming.Setting
        assertEquals(SettingKind.WIDGETS, event.kind)
        assertEquals(WidgetList(listOf(today, pulse), min = 0, max = 8), WidgetList.read(event.raw))
    }

    @Test
    fun `no widgets at all is a list too`() {
        val event = Incoming.parse(2, 83, reply(83, 53, list())) as Incoming.Setting
        assertEquals(WidgetList(emptyList(), min = 0, max = 8), WidgetList.read(event.raw))
    }

    @Test
    fun `a band that doesn't say how many it takes gets no more than it has`() {
        assertEquals(2, WidgetList.read(list(widget(1), widget(2), limits = false)).max)
        assertNull(WidgetList.read(list(widget(1))).widgets.single().name)
    }

    @Test
    fun `everything it can show comes with the app it is from`() {
        val body = ProtoWriter()
            .message(1, ProtoWriter().uint(1, 0x13).string(2, "Estatísticas").message(3, widget(0x130001, "Estatísticas de hoje")).message(3, widget(0x130007, "Passos hoje")))
            .message(1, ProtoWriter().uint(1, 0xc).message(3, widget(0xc0001, "Sono")))
            .message(1, ProtoWriter().uint(1, 0x99).string(2, "").message(3, widget(0x990003, " ")))
            .toByteArray()
        val event = Incoming.parse(2, 85, reply(85, 54, body)) as Incoming.WidgetCatalogue
        assertEquals(
            listOf(
                BandWidget(0x130001, "Estatísticas de hoje", "Estatísticas"),
                BandWidget(0x130007, "Passos hoje", "Estatísticas"),
                BandWidget(0xc0001, "Sono", null),
                BandWidget(0x990003, null, null),
            ),
            event.widgets,
        )
    }

    @Test
    fun `the band is sent the whole list, and of each widget only its number`() {
        val chosen = WidgetList.read(two).applyTo(two, listOf(sleep, today))
        val sent = DeviceSettings.write(SettingKind.WIDGETS, chosen)
        // 53 { 1 { 1: 0xc0001 }, 1 { 1: 0x130001 } }
        assertEquals("08021054" + "220f" + "aa030c" + "0a0408818030" + "0a040881804c", sent.toHex())
        assertEquals(Incoming.Ack(2, 84, 0), Incoming.parse(2, 84, ProtoWriter().uint(1, 2).uint(2, 84).uint(100, 0).toByteArray()))
    }

    @Test
    fun `none left is sent as an empty list`() {
        val none = WidgetList.read(two).applyTo(two, emptyList())
        assertEquals("08021054" + "2203" + "aa0300", DeviceSettings.write(SettingKind.WIDGETS, none).toHex())
    }

    @Test
    fun `the app's own copy keeps the names, the limits and what it doesn't know`() {
        val raw = two + ProtoWriter().uint(9, 7).toByteArray()
        val chosen = WidgetList.read(raw).applyTo(raw, listOf(sleep, today))
        assertEquals(WidgetList(listOf(sleep, today), min = 0, max = 8), WidgetList.read(chosen))
        assertTrue(chosen.toHex().endsWith("4807"), chosen.toHex())
    }

    @Test
    fun `it takes no more than fit, and none twice`() {
        val eight = (1..8).map { BandWidget(it, null) }
        val list = WidgetList.read(two)
        assertEquals(eight, WidgetList.read(list.applyTo(two, eight)).widgets)
        // A Band 10 says yes to a ninth and keeps the old list.
        assertFailsWith<IllegalArgumentException> { list.applyTo(two, eight + BandWidget(9, null)) }
        assertFailsWith<IllegalArgumentException> { list.applyTo(two, listOf(today, pulse, today)) }
    }

    @Test
    fun `two lists are the same when they show the same, whatever the names`() {
        val unnamed = list(widget(0x130001), widget(0x50001), limits = false)
        assertTrue(SettingValues.same(SettingKind.WIDGETS, two, unnamed))
        assertFalse(SettingValues.same(SettingKind.WIDGETS, two, list(widget(0x50001), widget(0x130001))))
        assertFalse(SettingValues.same(SettingKind.WIDGETS, two, list(widget(0x130001))))
    }
}
