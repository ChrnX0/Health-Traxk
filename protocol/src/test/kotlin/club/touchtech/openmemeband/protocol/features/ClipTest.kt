package club.touchtech.openmemeband.protocol.features

import kotlin.test.Test
import kotlin.test.assertEquals

class ClipTest {
    @Test
    fun `an emoji on the limit is left out whole`() {
        assertEquals("ab", "ab\uD83C\uDF89".clip(3))
        assertEquals("ab\uD83C\uDF89", "ab\uD83C\uDF89c".clip(4))
        assertEquals("abc", "abc".clip(3))
        assertEquals("abc", "abcd".clip(3))
        assertEquals("", "\uD83C\uDF89".clip(1))
        assertEquals("", "abc".clip(0))
    }
}
