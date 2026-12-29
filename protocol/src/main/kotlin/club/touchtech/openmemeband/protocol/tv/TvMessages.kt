package club.touchtech.openmemeband.protocol.tv

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/** What a TV says to a remote it has let in. */
internal sealed interface TvMessage {
    /** The first word: what this TV can do for a remote, one bit each. */
    data class Hello(val features: Int) : TvMessage
    data object SetActive : TvMessage
    data class Ping(val value: Int) : TvMessage
    data class Power(val on: Boolean) : TvMessage
    data class Volume(val level: Int, val max: Int, val muted: Boolean) : TvMessage
    /** Something this app has no use for, such as the keyboard or another speaker. */
    data object Other : TvMessage
}

/** The messages of the remote control itself, on port 6466. Field numbers in docs/protocol/spec-android-tv-remote.md. */
internal object TvMessages {
    /**
     * What this app asks for: to be pinged (1), keys (2), power (32) and volume (64). Left out on purpose: the
     * keyboard (4), because with it the TV also tells which app is open and shows a notice on every text field.
     */
    const val WANTED = 1 or 2 or 32 or 64

    fun decode(bytes: ByteArray): TvMessage {
        val message = ProtoMessage.parse(bytes)
        message.message(1)?.let { return TvMessage.Hello(it.int(1) ?: 0) }
        if (message.has(2)) return TvMessage.SetActive
        message.message(8)?.let { return TvMessage.Ping(it.int(1) ?: 0) }
        // Zero, false and empty are not written: a TV that is off sends this field with nothing in it.
        message.message(40)?.let { return TvMessage.Power(it.bool(1) ?: false) }
        message.message(50)?.let { return TvMessage.Volume(it.int(7) ?: 0, it.int(6) ?: 0, it.bool(8) ?: false) }
        return TvMessage.Other
    }

    /** The same words for every phone: there are places for its model and its maker, and TVs do without them. */
    fun hello(features: Int): ByteArray = ProtoWriter()
        .message(1, ProtoWriter().uint(1, features).message(2, ProtoWriter().uint(3, 1).string(4, "1").string(5, SERVICE).string(6, "1.0.0")))
        .toByteArray()

    fun active(features: Int): ByteArray = ProtoWriter().message(2, ProtoWriter().uint(1, features)).toByteArray()

    fun pong(value: Int): ByteArray = ProtoWriter().message(9, ProtoWriter().uint(1, value)).toByteArray()

    fun key(key: TvKey, press: TvPress): ByteArray =
        ProtoWriter().message(10, ProtoWriter().uint(1, key.code).uint(2, press.direction)).toByteArray()

    const val SERVICE = "atvremote"
}

/** The messages that pair a phone with a TV, on port 6467. */
internal object TvPairingMessages {
    const val REQUEST_ACK = 11
    const val OPTIONS = 20
    const val CONFIGURATION_ACK = 31
    const val SECRET_ACK = 41
    const val OK = 200
    const val BAD_SECRET = 402

    fun request(name: String): ByteArray = step(10, ProtoWriter().string(1, TvMessages.SERVICE).string(2, name))

    fun options(): ByteArray = step(OPTIONS, ProtoWriter().message(1, sixHexDigits()).uint(3, INPUT))

    fun configuration(): ByteArray = step(30, ProtoWriter().message(1, sixHexDigits()).uint(2, INPUT))

    fun secret(secret: ByteArray): ByteArray = step(40, ProtoWriter().bytes(1, secret))

    fun status(message: ProtoMessage): Int = message.int(2) ?: 0

    /** The code is typed on the phone's side, not shown on it. */
    private const val INPUT = 1
    private const val HEXADECIMAL = 3

    private fun sixHexDigits() = ProtoWriter().uint(1, HEXADECIMAL).uint(2, TvPairing.CODE_LETTERS)

    private fun step(field: Int, content: ProtoWriter) = ProtoWriter().uint(1, 2).uint(2, OK).message(field, content).toByteArray()
}
