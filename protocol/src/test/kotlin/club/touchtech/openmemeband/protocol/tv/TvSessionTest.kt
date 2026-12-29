package club.touchtech.openmemeband.protocol.tv

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TvSessionTest {
    private val tv = SimulatedTv(name = "Sala")
    private val phone = TvIdentity.create("Health-Traxk")
    private val known = listOf(TvPairing.start(tv.dial, phone, "Health-Traxk").finish(assertNotNull(tv.code)).key)

    @AfterTest
    fun unplug() = tv.close()

    private fun until(what: String, seconds: Long = 10, happened: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (!happened()) {
            if (System.nanoTime() > end) throw AssertionError("never: $what")
            Thread.sleep(5)
        }
    }

    @Test
    fun keysArriveInOrderAndTheTvTellsWhatChanged() {
        val seen = CopyOnWriteArrayList<TvState>()
        TvSession.open(tv.dial, phone, known).use { session ->
            thread(isDaemon = true) { session.listen { seen += it } }
            until("volume") { session.state.volume == 18 }
            assertEquals(TvState(on = true, volume = 18, volumeTop = 25, muted = false), session.state)
            session.press(TvKey.UP)
            session.press(TvKey.OK, TvPress.HOLD)
            session.press(TvKey.OK, TvPress.LET_GO)
            session.press(TvKey.VOLUME_UP)
            session.press(TvKey.MUTE)
            session.press(TvKey.POWER)
            until("off") { !session.state.on }
            assertEquals(listOf(19 to 3, 23 to 1, 23 to 2, 24 to 3, 164 to 3, 26 to 3), tv.keys.toList())
            assertEquals(TvState(on = false, volume = 19, volumeTop = 25, muted = true), session.state)
            assertEquals(listOf(18, 19, 19, 19), seen.map { it.volume })
        }
        // Neither the keyboard nor the voice: with those the TV would tell what is being watched.
        assertEquals(listOf(1 + 2 + 32 + 64), tv.asked.toList())
    }

    @Test
    fun everyKeyHasTheNumberAndroidGivesIt() {
        assertEquals(
            mapOf(
                "HOME" to 3, "BACK" to 4, "UP" to 19, "DOWN" to 20, "LEFT" to 21, "RIGHT" to 22, "OK" to 23,
                "VOLUME_UP" to 24, "VOLUME_DOWN" to 25, "MUTE" to 164, "POWER" to 26, "PLAY_PAUSE" to 85,
            ),
            TvKey.entries.associate { it.name to it.code },
        )
    }

    @Test
    fun pingsAreAnsweredAndCountAsBeingThere() {
        tv.pingEveryMs = 20
        TvSession.open(tv.dial, phone, known).use { session ->
            thread(isDaemon = true) { session.listen {} }
            until("three answers") { tv.pongs >= 3 }
            assertTrue(session.quietMs() < 2_000)
        }
    }

    /** A TV calls only when nothing was said for a while, so someone who keeps pressing keys hears nothing from it. */
    @Test
    fun aTvIsNotTakenForGoneWhileKeysFollowEachOther() {
        TvSession.open(tv.dial, phone, known).use { session ->
            val ended = CountDownLatch(1)
            thread(isDaemon = true) {
                session.listen(patienceMs = 400) {}
                ended.countDown()
            }
            repeat(12) {
                Thread.sleep(100)
                session.press(TvKey.DOWN)
            }
            until("the last key") { tv.keys.size == 12 }
            assertEquals(1, ended.count)
            // Now nobody says anything, and the TV's call never comes.
            assertTrue(ended.await(10, TimeUnit.SECONDS))
        }
    }

    @Test
    fun aTvThatStopsAnsweringIsNotWaitedForForEver() {
        tv.pingEveryMs = 20
        TvSession.open(tv.dial, phone, known).use { session ->
            val ended = CountDownLatch(1)
            thread(isDaemon = true) {
                session.listen(patienceMs = 300) {}
                ended.countDown()
            }
            until("answers") { tv.pongs > 20 }
            assertEquals(1, ended.count)
            tv.alive = false
            assertTrue(ended.await(10, TimeUnit.SECONDS))
        }
    }

    @Test
    fun aTvInStandbyLetsThePhoneIn() {
        tv.turn(on = false)
        TvSession.open(tv.dial, phone, known).use { assertEquals(false, it.state.on) }
    }

    @Test
    fun listeningEndsWhenEitherSideLeaves() {
        for (leave in listOf<(TvSession) -> Unit>({ it.close() }, { tv.hangUp() })) {
            val session = TvSession.open(tv.dial, phone, known)
            val ended = CountDownLatch(1)
            thread(isDaemon = true) {
                session.listen {}
                ended.countDown()
            }
            Thread.sleep(50)
            leave(session)
            assertTrue(ended.await(10, TimeUnit.SECONDS))
            assertFailsWith<java.io.IOException> { repeat(50) { session.press(TvKey.UP); Thread.sleep(5) } }
        }
    }

    @Test
    fun aTvThatForgotThePhoneIsToldFromOneThatIsAway() {
        tv.forgetPhones()
        for (way in SimulatedTv.Refusal.entries) {
            tv.refusal = way
            assertEquals(TvFault.UNKNOWN_PHONE, assertFailsWith<TvException>("$way") { TvSession.open(tv.dial, phone, known) }.fault, "$way")
        }
        tv.unplug()
        assertEquals(TvFault.AWAY, assertFailsWith<TvException> { TvSession.open(tv.dial, phone, known) }.fault)
    }

    /** Whether a TV shows the same certificate where it pairs and where it takes keys, only a real one can tell. */
    @Test
    fun theKeyOfThisPortIsLearnedRightAfterPairing() {
        val other = ByteArray(32) { it.toByte() }
        TvSession.open(tv.dial, phone, emptyList()).use { assertContentEquals(known.single(), it.key) }
        TvSession.open(tv.dial, phone, listOf(other) + known).use { assertTrue(it.state.on) }
        assertEquals(TvFault.ANOTHER_TV, assertFailsWith<TvException> { TvSession.open(tv.dial, phone, listOf(other)) }.fault)
    }

    @Test
    fun anotherTvAtTheSameAddressGetsNoKeys() {
        SimulatedTv(name = "Quarto").use { other ->
            for (way in SimulatedTv.Refusal.entries) {
                other.refusal = way
                assertEquals(TvFault.ANOTHER_TV, assertFailsWith<TvException>("$way") { TvSession.open(other.dial, phone, known) }.fault, "$way")
            }
        }
    }
}
