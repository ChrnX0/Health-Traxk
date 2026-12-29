package club.touchtech.openmemeband.tv

import android.content.Context
import club.touchtech.openmemeband.data.SoftwareKeyStore
import java.io.File
import java.security.KeyStore
import java.security.ProviderException
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The TVs this phone may command, and the secret they know it by. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class TvStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val file get() = File(context.filesDir, "tvs.json")
    private val sala = SavedTv("sala", "TV da sala", "192.168.0.20", service = "Sala", mac = "AA:BB:CC:DD:EE:01", keys = listOf("0a", "0b"))
    private val quarto = SavedTv("quarto", "TV do quarto", "192.168.0.21", keys = listOf("0c"))

    @Before
    fun clean() {
        SoftwareKeyStore.install()
        SoftwareKeyStore.broken = false
        file.delete()
    }

    @After
    fun mend() {
        SoftwareKeyStore.broken = false
    }

    @Test
    fun `a paired TV is still there when the app starts again`() {
        TvStore(context).keep(sala)
        assertEquals(Tvs(listOf(sala), sala), TvStore(context).read())
    }

    /** A pairing that is given up goes on by itself while the next one begins, and both ask who this phone is. */
    @Test
    fun `two pairings at once are one and the same to the TVs`() {
        val store = TvStore(context)
        val pool = Executors.newFixedThreadPool(2)
        val together = CyclicBarrier(2)
        val both = List(2) { pool.submit(Callable { together.await(); store.identityForPairing().encoded() }) }.map { it.get() }
        pool.shutdown()
        assertArrayEquals(both[0], both[1])
        assertArrayEquals(both[0], store.identity()!!.encoded())
    }

    @Test
    fun `the TV paired last is the one in use until another is chosen`() {
        val store = TvStore(context)
        store.keep(sala)
        store.keep(quarto)
        assertEquals(Tvs(listOf(sala, quarto), quarto), store.read())
        store.choose("sala")
        assertEquals(sala, store.read().current)
        store.choose("quarto")
        store.choose("one that isn't there")
        assertEquals(quarto, store.read().current)
    }

    @Test
    fun `pairing the same TV again takes the place of the first time`() {
        val store = TvStore(context)
        store.keep(sala)
        store.keep(quarto)
        // After a reset it has the same Bluetooth address and another key.
        store.keep(sala.copy(id = "new", name = "Sala", host = "192.168.0.99", keys = listOf("0d")))
        // Typed in by hand, it is only known by its key.
        store.keep(quarto.copy(id = "newer", host = "192.168.0.98"))
        assertEquals(listOf("192.168.0.99", "192.168.0.98"), store.read().list.map { it.host })
        assertEquals(listOf("sala", "quarto"), store.read().list.map { it.id })
        assertEquals("quarto", store.read().current?.id)
    }

    /** On the wrist, and in the question that removes one, a TV is nothing but its name. */
    @Test
    fun `two TVs of one name are told apart, also once they are paired again`() {
        val store = TvStore(context)
        val names = { store.read().list.map { it.name } }
        store.keep(sala)
        store.keep(quarto.copy(name = "TV da sala"))
        assertEquals(listOf("TV da sala", "TV da sala 2"), names())
        store.keep(sala.copy(id = "new"))
        store.keep(quarto.copy(id = "newer", name = "TV da sala"))
        assertEquals(listOf("TV da sala", "TV da sala 2"), names())
        store.keep(quarto.copy(id = "third", name = "TV da sala", keys = listOf("0d")))
        assertEquals(listOf("TV da sala", "TV da sala 2", "TV da sala 3"), names())
    }

    @Test
    fun `a forgotten TV gives its place to another, and the last one takes the secret with it`() {
        val store = TvStore(context)
        store.identityForPairing()
        store.keep(sala)
        store.keep(quarto.copy(id = "cozinha", name = "TV da cozinha", mac = null, keys = listOf("0d")))
        store.keep(quarto)
        store.forget("cozinha")
        assertEquals("the one in use stays in use", Tvs(listOf(sala, quarto), quarto), store.read())
        store.forget("quarto")
        assertEquals(Tvs(listOf(sala), sala), store.read())
        assertTrue("the secret is still needed", store.identity() != null)
        store.forget("sala")
        assertEquals(Tvs(emptyList(), null), store.read())
        assertNull("nothing left that a TV would know", store.identity())
    }

    @Test
    fun `what is learned of a TV later is kept with it`() {
        val store = TvStore(context)
        store.keep(sala)
        store.keep(quarto)
        store.learned("quarto", host = "192.168.0.50", keys = listOf("0c", "0e"))
        store.learned("gone", host = "192.168.0.51", keys = listOf("0f"))
        assertEquals(listOf(sala, quarto.copy(host = "192.168.0.50", keys = listOf("0c", "0e"))), store.read().list)
    }

    @Test
    fun `the phone is the same to every TV, and its secret is sealed`() {
        val first = TvStore(context).identityForPairing()
        val again = TvStore(context)
        assertArrayEquals(first.encoded(), again.identityForPairing().encoded())
        assertArrayEquals(first.encoded(), again.identity()!!.encoded())
        val written = file.readText()
        val secret = first.encoded()
        // Neither as Base64 nor in hexadecimal, wherever in the file it could begin.
        for (at in 40..42) assertFalse("in the file", android.util.Base64.encodeToString(secret.copyOfRange(at, at + 60), android.util.Base64.NO_WRAP) in written)
        assertFalse("in the file", secret.copyOfRange(40, 100).toHexString() in written)
    }

    @Test
    fun `a phone that can't seal the secret says so and keeps nothing`() {
        SoftwareKeyStore.broken = true
        val store = TvStore(context)
        assertThrows(ProviderException::class.java) { store.identityForPairing() }
        assertFalse(file.exists())
        assertNull(store.identity())
    }

    @Test
    fun `a phone that lost the key to its secret pairs again with a new one`() {
        val store = TvStore(context)
        val lost = store.identityForPairing()
        store.keep(sala)
        // As some phones do after a system update.
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("openmemeband.settings.v1")
        assertNull(store.identity())
        assertFalse(lost.encoded().contentEquals(store.identityForPairing().encoded()))
        assertTrue(store.identity() != null)
        assertEquals("the TV is still known", sala, store.read().current)
    }

    @Test
    fun `a damaged entry costs only itself`() {
        file.writeText("""{"current":"b","tvs":[{"id":"a"},{"id":"b","name":"B","host":"192.168.0.2","keys":["0a"]},7]}""")
        assertEquals(listOf("b"), TvStore(context).read().list.map { it.id })
        file.writeText("not json at all")
        assertEquals(emptyList<SavedTv>(), TvStore(context).read().list)
    }
}
