package club.touchtech.openmemeband.protocol.tv

import club.touchtech.openmemeband.protocol.wire.ProtoException
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/** What a TV told about itself. */
public data class TvState(
    val on: Boolean,
    /** Null until the TV says it. The number and its top are the TV's own: 18 of 25, 40 of 100. */
    val volume: Int? = null,
    val volumeTop: Int? = null,
    val muted: Boolean = false,
)

/**
 * A TV under command. [open] returns once the TV has let this phone in; then one thread stays in [listen], and any
 * other may [press]. The TV never says that it got a key: whoever presses looks at [quietMs] first.
 */
public class TvSession private constructor(private val link: TvLink) : AutoCloseable {
    @Volatile
    public var state: TvState = TvState(on = false)
        private set

    /** What proves, on this port, that it is this TV and no other. */
    public val key: ByteArray get() = TvLink.keyOf(link.tv)

    /** When either side last said something. */
    @Volatile
    private var spoken = System.nanoTime()

    @Volatile
    private var closed = false

    /**
     * How long neither side has said anything. A TV calls 5 seconds after the last word, whoever said it, so much more
     * than that means that it is gone. While keys follow each other it says nothing, and only the network can tell.
     */
    public fun quietMs(): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - spoken)

    /** Throws when the connection has ended. */
    @Throws(IOException::class)
    public fun press(key: TvKey, press: TvPress = TvPress.TAP) {
        link.write(TvMessages.key(key, press))
        spoken = System.nanoTime()
    }

    /** Answers the TV and tells each change of [state], until the connection ends, is closed, or is quiet for [patienceMs]. */
    public fun listen(patienceMs: Int = PATIENCE_MS, onState: (TvState) -> Unit) {
        try {
            while (!closed) {
                val before = state
                val message = try {
                    next(patienceMs / 4)
                } catch (_: SocketTimeoutException) {
                    if (quietMs() >= patienceMs) break else continue
                }
                take(message)
                if (state != before) onState(state)
            }
        } catch (_: IOException) {
            // The TV went away, or this side closed. Either way there is nothing more to hear.
        } finally {
            close()
        }
    }

    override fun close() {
        closed = true
        link.close()
    }

    private fun next(timeoutMs: Int): TvMessage {
        val bytes = link.read(timeoutMs) ?: throw IOException("hung up")
        spoken = System.nanoTime()
        return try {
            TvMessages.decode(bytes)
        } catch (_: ProtoException) {
            TvMessage.Other
        }
    }

    private fun take(message: TvMessage) {
        when (message) {
            is TvMessage.Hello -> {
                features = message.features and TvMessages.WANTED
                link.write(TvMessages.hello(features))
            }
            TvMessage.SetActive -> link.write(TvMessages.active(features))
            is TvMessage.Ping -> link.write(TvMessages.pong(message.value))
            is TvMessage.Power -> state = state.copy(on = message.on)
            is TvMessage.Volume -> if (message.max > 0) state = state.copy(volume = message.level, volumeTop = message.max, muted = message.muted)
            TvMessage.Other -> Unit
        }
    }

    private var features = TvMessages.WANTED

    public companion object {
        public const val PORT: Int = 6466

        /** Each word of the greeting may take this long, and all of it twice as long. */
        private const val GREETING_MS = 5_000

        private const val AT_ONCE_MS = 1_000L

        /** Three of the TV's calls missed. */
        private const val PATIENCE_MS = 16_000

        /**
         * Connects to the TV that has one of the keys in [known]; only right after pairing may that be empty, to learn
         * the [key] it shows here. Blocks for up to some seconds. When the TV cuts the talk short instead of saying no,
         * its pairing port tells a TV that forgot this phone from one that is going away.
         */
        public fun open(dial: TvDial, identity: TvIdentity, known: List<ByteArray>): TvSession {
            val from = System.nanoTime()
            var link: TvLink? = null
            try {
                link = TvLink.open(dial, PORT, identity, known)
                return TvSession(link).also { it.greet() }
            } catch (e: IOException) {
                link?.close()
                if (e is TvException && e.fault != TvFault.AWAY) throw e
                if (refusal(e)) throw TvException(TvFault.UNKNOWN_PHONE, "refused", e)
                // Turned away at the door, a phone may not even count itself as connected. An address where nobody is takes longer.
                val atOnce = System.nanoTime() - from < TimeUnit.MILLISECONDS.toNanos(AT_ONCE_MS)
                throw if (e is TvException && !atOnce) e else secondOpinion(dial, identity, known, e)
            }
        }

        /** Whether the TV said no, in so many words: "alert" is TLS's own name for it, and every library passes it on. */
        private fun refusal(e: IOException): Boolean =
            generateSequence<Throwable>(e) { it.cause }.take(5).any { it.message.orEmpty().contains("alert", ignoreCase = true) }

        private fun secondOpinion(dial: TvDial, identity: TvIdentity, known: List<ByteArray>, first: IOException): TvException = try {
            TvLink.open(dial, TvPairing.PORT, identity, known).close()
            TvException(TvFault.UNKNOWN_PHONE, "pairs, but does not let in", first)
        } catch (e: TvException) {
            e
        } catch (_: IOException) {
            TvException(TvFault.AWAY, "cut off", first)
        }
    }

    /** Until the TV says whether it is on, which is the last thing it does before it takes keys. */
    private fun greet() {
        val from = System.nanoTime()
        while (true) {
            val message = try {
                next(GREETING_MS)
            } catch (e: SocketTimeoutException) {
                throw TvException(TvFault.AWAY, "silent greeting", e)
            }
            take(message)
            if (message is TvMessage.Power) return
            if (System.nanoTime() - from > TimeUnit.MILLISECONDS.toNanos(2L * GREETING_MS)) throw TvException(TvFault.AWAY, "endless greeting")
        }
    }
}
