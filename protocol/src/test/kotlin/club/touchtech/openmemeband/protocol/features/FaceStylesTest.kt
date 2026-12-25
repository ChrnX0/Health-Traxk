package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/** Choosing the style of a face from the phone: 4/0, 4/11 and the styles inside a face file. */
class FaceStylesTest {
    private val slots = listOf(FaceSlot("3", "17", 1), FaceSlot("4", "18", null))

    private fun face(style: String?, colour: Int? = null) =
        WatchFace("120917355543", "Classic", current = false, canRemove = true, FaceLook(editable = true, style, slots, colour))

    // ------------------------------------------------------------ What the band says

    @Test
    fun `the list tells what is chosen on each face`() {
        val one = ProtoWriter().string(1, "120917355543").string(2, "Classic").bool(3, false).bool(4, true).bool(6, true).string(9, "样式2")
            .message(13, ProtoWriter().string(1, "3").string(2, "17").uint(3, 1))
            .message(13, ProtoWriter().string(1, "4").string(2, "18"))
            .uint(15, 2)
        val list = ProtoWriter().uint(1, 4).uint(2, 0).message(6, ProtoWriter().message(1, ProtoWriter().message(1, one))).toByteArray()
        assertEquals(Incoming.FaceList(listOf(face("样式2", colour = 2))), Incoming.parse(4, 0, list))
    }

    @Test
    fun `the answer to an edit says which face and what came of it`() {
        fun answer(body: ProtoWriter) = ProtoWriter().uint(1, 4).uint(2, 11).message(6, ProtoWriter().message(13, body)).toByteArray()
        assertEquals(Incoming.FaceEdited("120917355543", 0), Incoming.parse(4, 11, answer(ProtoWriter().string(1, "120917355543").uint(2, 0))))
        assertEquals(Incoming.FaceEdited("120917355543", 3), Incoming.parse(4, 11, answer(ProtoWriter().string(1, "120917355543").uint(2, 3))))
    }

    // ------------------------------------------------------------ What we ask for

    private fun edit(face: WatchFace, style: FaceStyle): ProtoMessage {
        val command = ProtoMessage.parse(Watchfaces.setStyle(face, style))
        assertEquals(4, command.int(1))
        assertEquals(11, command.int(2))
        return assertNotNull(command.message(6)?.message(12))
    }

    @Test
    fun `a style is asked for by its exact name and the slots stay as they were`() {
        val edit = edit(face("样式1"), FaceStyle("样式2"))
        assertEquals("120917355543", edit.string(1))
        assertEquals(true, edit.bool(2), "the face is also put on the wrist")
        assertEquals("样式2", edit.string(6))
        assertEquals(slots, edit.messages(12).map { FaceSlot(it.string(1)!!, it.string(2)!!, it.int(3)) })
    }

    @Test
    fun `no list of photos goes along because the band deletes what a list leaves out`() {
        assertEquals(setOf(1, 2, 6, 12), edit(face("样式1"), FaceStyle("样式2")).fieldNumbers)
    }

    @Test
    fun `the colour chosen before goes along when the new style has it too`() {
        val three = FaceStyle("Bold", colours = listOf(1, 2, 3))
        assertEquals(2, edit(face("Thin", colour = 2), three).int(14))
        assertEquals(null, edit(face("Thin", colour = 3), three).int(14), "a colour the new style doesn't have")
        assertEquals(null, edit(face("Thin"), three).int(14), "the band named no colour")
    }

    // ------------------------------------------------------------ The styles inside a file

    private class Record(val name: String?, val kind: Int = 0, val preview: Int = 0, val colours: List<Int> = emptyList())

    /** A face file with only what tells its styles apart: header, colour table and style records. */
    private fun file(records: List<Record>, version: Int = 0x800, table: Int = 0, groups: Int = 0): ByteArray {
        val out = ByteArrayOutputStream()
        val head = ByteArray(0xA8)
        byteArrayOf(0x5A, 0xA5.toByte(), 0x34, 0x12).copyInto(head)
        le32(head, 0x10, version)
        head[0x18] = groups.toByte()
        head[0x1C] = records.size.toByte()
        head[0x1D] = table.toByte()
        head[0x1E] = 14
        "365001234".toByteArray().copyInto(head, 0x28)
        out.write(head)
        repeat(if (table != 0) table else groups) { out.write(byteArrayOf(1, 2, 3, 4)) }
        for (r in records) {
            val base = ByteArray(if (version == 0x800) 0x58 else 0x68)
            le32(base, 0, if (r.name != null) 0x80000000.toInt() else 0)
            le32(base, 4, r.preview)
            out.write(base)
            if (r.name == null) continue
            val block = ByteArray(0x48)
            r.name.toByteArray().copyInto(block)
            val bits = r.kind or (r.colours.size shl 2)
            block[0x44] = bits.toByte()
            block[0x45] = (bits shr 8).toByte()
            out.write(block)
            for (c in r.colours) out.write(ByteArray(4).also { le32(it, 0, c) })
        }
        return out.toByteArray()
    }

    private fun le32(b: ByteArray, at: Int, v: Int) {
        for (i in 0 until 4) b[at + i] = (v shr (8 * i)).toByte()
    }

    private val two = listOf(Record("Gold", preview = 0x1000), Record("Gold", kind = 1), Record("Blue", preview = 0x2000), Record("Blue", kind = 1))

    @Test
    fun `the styles of a file come in order without the always-on ones`() {
        val expected = listOf(FaceStyle("Gold", 0x1000), FaceStyle("Blue", 0x2000))
        assertEquals(expected, FaceStyles.read(file(two)))
        assertEquals(expected, FaceStyles.read(file(two, version = 0x900)), "the newer format has longer records")
        assertEquals(expected, FaceStyles.read(file(two, version = 0x903)))
    }

    @Test
    fun `a table of colours before the styles is skipped`() {
        val expected = listOf(FaceStyle("Gold", 0x1000), FaceStyle("Blue", 0x2000))
        assertEquals(expected, FaceStyles.read(file(two, table = 3)))
        assertEquals(expected, FaceStyles.read(file(two, groups = 2)), "with no size of its own it has one colour for each group")
    }

    @Test
    fun `the colours of a style are its own and move the next one along`() {
        val many = (1..70).toList()
        val file = file(listOf(Record("Gold", colours = many), Record("Gold", kind = 1, colours = listOf(9)), Record("Blue", preview = 7)))
        assertEquals(listOf(FaceStyle("Gold", 0, many), FaceStyle("Blue", 7)), FaceStyles.read(file))
    }

    @Test
    fun `of two styles with one name only the first can be asked for`() {
        val file = file(listOf(Record("Gold", preview = 1), Record("Gold", preview = 2), Record("Blue", preview = 3)))
        assertEquals(listOf(FaceStyle("Gold", 1), FaceStyle("Blue", 3)), FaceStyles.read(file))
    }

    @Test
    fun `a file without named styles has none to choose`() {
        assertEquals(emptyList(), FaceStyles.read(file(listOf(Record(null), Record(null)))))
        assertEquals(emptyList(), FaceStyles.read(file(two, version = 0x700)), "a format the band doesn't read")
        assertEquals(emptyList(), FaceStyles.read(ByteArray(0x200)), "not a face")
        val whole = file(two)
        for (size in listOf(3, 0x20, 0xA8, 0x100, whole.size - 1)) assertEquals(emptyList(), FaceStyles.read(whole.copyOf(size)), "cut at $size")
    }

    // ------------------------------------------------------------ The faces the band comes with

    @Test
    fun `the faces of the band have their styles by heart`() {
        assertEquals(listOf("样式1", "样式2"), FaceStyles.builtIn("120917355544").map { it.name })
        assertEquals(8, FaceStyles.builtIn("120917355543").size)
        assertEquals(1, FaceStyles.builtIn("120917355454").size, "one with nothing to choose")
        assertEquals(emptyList(), FaceStyles.builtIn("365001234"), "not one of the band's own")
    }

    @Test
    fun `a face of the band is known from one that was installed`() {
        for (id in listOf("120917353403", "120917355454", "120917367690")) assertTrue(FaceStyles.isBuiltIn(id), id)
        assertFalse(FaceStyles.isBuiltIn("365001234"))
    }

    @Test
    fun `the styles of the band's own faces have colours to tell them by`() {
        assertEquals(listOf(0x000000, 0x79A8F2, 0xFE7A39), FaceStyles.builtIn("120917353510").first().tones)
        for (id in listOf("120917353403", "120917353507", "120917353510", "120917355454", "120917355543", "120917355544", "120917355545", "120917355829", "120917367690")) {
            val tones = FaceStyles.builtIn(id).map { it.tones }
            assertTrue(tones.all { it.size in 1..3 }, "$id: $tones")
            // The second half of this one is the first with the dial turned.
            assertEquals(if (id == "120917355543") tones.size / 2 else tones.size, tones.toSet().size, "$id: two look the same")
        }
    }

    @Test
    fun `a face of the band looks like the style it has on`() {
        fun now(id: String, style: String?) = FaceStyles.tones(WatchFace(id, "", current = true, canRemove = true, FaceLook(editable = true, style)))
        assertEquals(listOf(0x2B2B2B), now("120917355544", "样式2"))
        assertEquals(emptyList(), now("120917355544", "look2"), "a style that this app doesn't know")
        assertEquals(0x000000, now("120917367690", null).firstOrNull(), "it has only one, named by the band or not")
        assertEquals(emptyList(), now("365001234", "样式1"), "not one of the band's own")
    }

    // ------------------------------------------------------------ The ones that left the band's list

    private val own = listOf("120917353403", "120917353507", "120917353510", "120917355454", "120917355543", "120917355544", "120917355545", "120917355829")
    private val ofAnEdition = "120917367690"

    /** A face that came with the band, as 4/0 tells of it. */
    private fun told(id: String, style: String = "样式1", editable: Boolean = id != ofAnEdition, version: Int = if (id == ofAnEdition) 65537 else 65536) =
        WatchFace(id, "Clock", current = false, canRemove = true, FaceLook(editable, style), version)

    private val installed = WatchFace("365001234", "Mine", current = true, canRemove = true, version = 7)

    @Test
    fun `a face of the band that its list doesn't have can be asked back`() {
        val shown = own.filter { it != "120917355544" }.map { told(it) } + told(ofAnEdition) + installed
        val gone = FaceStyles.missing(shown, "3.2.7").single()
        assertEquals("120917355544", gone.id)
        assertEquals(65536, gone.version, "the band only gives it back to a file of this version")
        assertEquals(FaceLook(editable = true, style = "样式1"), gone.look)
        assertEquals(listOf(0xD5D5D5), FaceStyles.tones(gone), "what it looks like is known without it")
        assertEquals(emptyList(), FaceStyles.missing(own.map { told(it) } + told(ofAnEdition), "3.2.7"), "it has them all")
    }

    @Test
    fun `the face of one edition is missing on the others`() {
        val gone = FaceStyles.missing(own.map { told(it) }, "3.2.7").single()
        assertEquals(ofAnEdition, gone.id)
        assertEquals(65537, gone.version)
        assertFalse(gone.look.editable)
        assertTrue(FaceStyles.hidesItself(gone.id), "the band takes it away again when it starts")
        for (id in own) assertFalse(FaceStyles.hidesItself(id), id)
    }

    @Test
    fun `no face is missed on a band that may have come with others`() {
        val shown = own.drop(1).map { told(it) }
        assertEquals(emptyList(), FaceStyles.missing(shown, "3.3.0"))
        assertEquals(emptyList(), FaceStyles.missing(shown, null), "not told yet")
        assertEquals(emptyList(), FaceStyles.missing(listOf(installed), "3.2.7"), "none of those that this app knows")
        assertEquals(emptyList(), FaceStyles.missing(emptyList(), "3.2.7"))
        val others = own.drop(1).map { told(it, version = 65538) }
        assertEquals(emptyList(), FaceStyles.missing(others, "3.2.7"), "the ones that this app knows are of another version")
    }

    @Test
    fun `the face of the band is told from another put in its place`() {
        assertTrue(FaceStyles.isOriginal(told("120917355544", style = "样式2")))
        assertTrue(FaceStyles.isOriginal(told(ofAnEdition)))
        assertFalse(FaceStyles.isOriginal(told("120917355544", style = "样式3")), "it has only two styles")
        assertFalse(FaceStyles.isOriginal(told("120917355544", editable = false)))
        assertFalse(FaceStyles.isOriginal(told("120917355544", version = 65537)))
        assertFalse(FaceStyles.isOriginal(installed))
    }

    /** The faces inside a firmware image, unpacked as `<id>/resource.bin`: read in place, never copied here. */
    @Test
    fun `the list by heart is what the firmware has`() {
        val dir = File(System.getenv("OMB_BUILT_IN_FACES") ?: return)
        val faces = dir.listFiles().orEmpty().filter { File(it, "resource.bin").isFile && it.name.length == 12 }
        assumeTrue(faces.isNotEmpty(), "no firmware faces on this machine")
        for (f in faces) {
            val bytes = File(f, "resource.bin").readBytes()
            val read = FaceStyles.read(bytes)
            val byHeart = FaceStyles.builtIn(f.name)
            assertEquals(read.map { it.name }, byHeart.map { it.name }, f.name)
            val asked = FaceStyles.missing(own.filter { it != f.name }.map { told(it) }, "3.2.7").first { it.id == f.name }
            assertEquals(BandFilesFormat.face(bytes)!!.version, asked.version, f.name)
            assertEquals(bytes[0x1E].toInt() and 2 != 0, asked.look.editable, f.name)
            for ((style, known) in read.zip(byHeart)) {
                val seen = FacePreview.decodeBlock(bytes, style.preview)!!.argb.filter { it ushr 24 > 128 }
                for (tone in known.tones) assertTrue(seen.count { near(it, tone) } > seen.size / 125, "${f.name} ${style.name}: little of ${"%06X".format(tone)}")
            }
        }
    }

    private fun near(a: Int, b: Int) = listOf(0, 8, 16).all { abs((a shr it and 0xFF) - (b shr it and 0xFF)) <= 28 }

    @Test
    fun `a name that is only a number isn't one`() {
        assertEquals(null, FaceStyle("样式2").ownName)
        assertEquals(null, FaceStyle("Style 12").ownName)
        assertEquals(null, FaceStyle("  ").ownName)
        assertEquals("Gold", FaceStyle(" Gold ").ownName)
        assertEquals("Style Noir", FaceStyle("Style Noir").ownName)
    }
}
