package club.touchtech.openmemeband.protocol.backup

import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PhoneTransferTest {
    private val secret = ByteArray(TransferCode.SECRET) { (it * 23 + 7).toByte() }
    private val loopback = InetAddress.getByName("127.0.0.1")

    @Test
    fun codeReadsBackHoweverItIsTyped() {
        val code = TransferCode(byteArrayOf(192.toByte(), 168.toByte(), 1, 77), TransferCode.PORTS.last, secret)
        val text = code.written()
        assertEquals(TransferCode.LETTERS + 5, text.length)
        for (typed in listOf(text, text.lowercase(), text.replace("-", " "), text.replace('0', 'o').replace('1', 'l'))) {
            val back = assertNotNull(TransferCode.read(typed))
            assertContentEquals(code.address, back.address)
            assertEquals(code.port, back.port)
            assertContentEquals(code.token, back.token)
            assertContentEquals(code.password, back.password)
        }
        assertFalse(String(code.password).startsWith(code.token.joinToString("") { "%02x".format(it) }))
    }

    @Test
    fun wrongCodesAreRefused() {
        val text = TransferCode(byteArrayOf(10, 0, 0, 5), TransferCode.PORTS.first, secret).written()
        assertNull(TransferCode.read(""))
        assertNull(TransferCode.read(text.dropLast(1)))
        assertNull(TransferCode.read(text.dropLast(1) + "U"))
        val typos = text.indices.filter { text[it] != '-' }.count { i ->
            TransferCode.read(text.replaceRange(i, i + 1, if (text[i] == '7') "8" else "7")) == null
        }
        // Four check bits catch about 15 of 16.
        assert(typos >= 18) { "$typos" }
    }

    @Test
    fun deliversOnceAfterAWrongTry() = withFile(Random(4).nextBytes(300_000)) { source, target ->
        PhoneTransfer.Sender(loopback, source, secret).use { sender ->
            val pool = Executors.newSingleThreadExecutor()
            val sent = pool.submit(Callable { sender.serve(System.currentTimeMillis() + 20_000) })
            val other = TransferCode(loopback.address, sender.code.port, ByteArray(TransferCode.SECRET))
            assertFailsWith<IOException> { PhoneTransfer.receive(other, target, 1_000_000) }
            PhoneTransfer.receive(assertNotNull(TransferCode.read(sender.code.written())), target, 1_000_000)
            assertEquals(PhoneTransfer.Sent.DELIVERED, sent.get(20, TimeUnit.SECONDS))
            assertContentEquals(source.readBytes(), target.readBytes())
            pool.shutdownNow()
        }
    }

    @Test
    fun stopsAfterWrongCodesTimeOrClosing() = withFile(ByteArray(10)) { source, target ->
        val pool = Executors.newSingleThreadExecutor()
        PhoneTransfer.Sender(loopback, source, secret).use { assertEquals(PhoneTransfer.Sent.TIMED_OUT, it.serve(System.currentTimeMillis() + 50)) }
        PhoneTransfer.Sender(loopback, source, secret).use { sender ->
            val sent = pool.submit(Callable { sender.serve(System.currentTimeMillis() + 20_000) })
            repeat(5) {
                val bad = TransferCode(loopback.address, sender.code.port, ByteArray(TransferCode.SECRET) { _ -> it.toByte() })
                assertFailsWith<IOException> { PhoneTransfer.receive(bad, target, 100) }
            }
            assertEquals(PhoneTransfer.Sent.TOO_MANY_WRONG_CODES, sent.get(20, TimeUnit.SECONDS))
        }
        val sender = PhoneTransfer.Sender(loopback, source, secret)
        val sent = pool.submit(Callable { sender.serve(System.currentTimeMillis() + 20_000) })
        Thread.sleep(100)
        sender.close()
        assertEquals(PhoneTransfer.Sent.CLOSED, sent.get(20, TimeUnit.SECONDS))
        pool.shutdownNow()
    }

    @Test
    fun aDroppedConnectionLeavesTheCodeWorking() = withFile(ByteArray(2_000_000)) { source, target ->
        PhoneTransfer.Sender(loopback, source, secret).use { sender ->
            val pool = Executors.newSingleThreadExecutor()
            val sent = pool.submit(Callable { sender.serve(System.currentTimeMillis() + 20_000) })
            Socket().use { it.connect(InetSocketAddress(loopback, sender.code.port)) }
            assertFailsWith<IOException> { PhoneTransfer.receive(sender.code, target, 1_000) } // Bigger than this phone takes.
            PhoneTransfer.receive(sender.code, target, 3_000_000)
            assertEquals(PhoneTransfer.Sent.DELIVERED, sent.get(20, TimeUnit.SECONDS))
            pool.shutdownNow()
        }
    }

    @Test
    fun onlyNearbyAddresses() {
        val code = TransferCode(byteArrayOf(8, 8, 8, 8), TransferCode.PORTS.first, secret)
        assertFailsWith<IOException> { PhoneTransfer.receive(code, File("unused"), 100) }
    }

    private fun withFile(content: ByteArray, test: (File, File) -> Unit) {
        val source = File.createTempFile("send", null)
        val target = File.createTempFile("get", null)
        try {
            source.writeBytes(content)
            test(source, target)
        } finally {
            source.delete()
            target.delete()
        }
    }
}
