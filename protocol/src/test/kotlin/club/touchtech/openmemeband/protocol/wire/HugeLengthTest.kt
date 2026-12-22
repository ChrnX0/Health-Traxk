package club.touchtech.openmemeband.protocol.wire

import club.touchtech.openmemeband.protocol.hex
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** A field that claims to be almost Long.MAX_VALUE bytes long: adding that to the position overflows. */
class HugeLengthTest {
    private val huge = hex("08 01 12 ff ff ff ff ff ff ff ff 7f 00")

    @Test
    fun `parsing reports a broken message`() {
        assertFailsWith<ProtoException> { ProtoMessage.parse(huge) }
    }

    @Test
    fun `patching reports a broken message`() {
        assertFailsWith<ProtoException> { ProtoPatch(huge).uint(1, 2).toByteArray() }
    }

    @Test
    fun `dumping never fails`() {
        ProtoDump.describe(huge)
    }
}
