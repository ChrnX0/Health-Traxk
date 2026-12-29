package club.touchtech.openmemeband.omron

import club.touchtech.openmemeband.protocol.omron.OmronCall
import club.touchtech.openmemeband.protocol.omron.OmronModel
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

/** What can go wrong with one thing asked of the pretend device. */
internal enum class Mishap {
    /** It doesn't answer. */
    SILENCE,

    /** The last piece of its answer isn't heard. */
    LOST_PIECE,

    /** A bit of its answer changed on the way. */
    SPOILED,

    /** Its answer comes twice: once for each time that it heard the question. */
    TWICE,

    /** It says no. */
    REFUSAL,

    /** It goes away before it answers. */
    GONE,
}

/**
 * An Omron scale or blood pressure monitor for a test. It behaves as hass-omron and omron-viva say that the real ones do: it opens to the last key
 * that it was given and to no other, takes a new one only while its "P" blinks, answers in pieces of 16 bytes over four channels, and a scale that
 * is spoken to in another order than the one of the official app doesn't answer and ends on "Err". Paulo's own devices were never read.
 */
internal class PretendOmron(val model: OmronModel, val mac: String = if (model == OmronModel.SCALE) "00:5F:BF:12:34:56" else "28:FF:B2:65:43:21") {
    /** The key that it was last given, by any app. */
    @Volatile var key: ByteArray? = null

    /** Its "P" blinks: somebody held its button. */
    @Volatile var waitsForApp = false

    /** What it calls itself to whoever is near. */
    @Volatile var airName: String? = (if (model == OmronModel.SCALE) "BLEsmart_00010109" else "BLEsmart_0000011F") + mac.replace(":", "")

    /** Somebody set its clock. */
    @Volatile var clockSet = true

    /** Its call has the form that the projects describe. */
    @Volatile var plainCall = true

    /** What it says that its model is. */
    @Volatile var name: String? = if (model == OmronModel.SCALE) "HBF-222T_LA" else "HEM-6232T_LA"
    @Volatile var battery: Int? = 80

    /** What its clock shows, on a monitor. */
    @Volatile var clock: LocalDateTime? = null

    /** What its display shows at the end: "OK", "Err", or nothing. */
    @Volatile var shows = ""

    /** What goes wrong with what it is asked, by the words that are kept in [asked]. */
    @Volatile var mishap: (String) -> Mishap? = { null }

    /** What the lock says in place of what it would say, by the words that are kept in [asked]. Empty: nothing. */
    @Volatile var lockSays: (String) -> ByteArray? = { null }

    /** All that was done to it, oldest first. */
    val asked = CopyOnWriteArrayList<String>()

    /** Set by the link: how it speaks, and how it hangs up. */
    var speak: (OmronEar, ByteArray) -> Unit = { _, _ -> }
    var hangUp: () -> Unit = {}

    /** Set by the link: it hangs up by itself some seconds after a scale was told that this is all. */
    var hangUpLater: () -> Unit = {}

    /** Set by a test: something happens just after the phone hangs up. */
    @Volatile var left: () -> Unit = {}

    val memory = ByteArray(0x2000) { -1 }
    private val ears = linkedSetOf<OmronEar>()
    private var open = false
    private var begun = false

    /** It was spoken to in the wrong order, and answers nothing more. */
    private var lost = false

    // --- what people do with it ---

    private val recordSize = if (model == OmronModel.SCALE) 32 else 14
    private val starts = if (model == OmronModel.SCALE) listOf(0x02C0, 0x06A0, 0x0A80, 0x0E60) else listOf(0x02E8, 0x0860)
    private val measured = IntArray(4)

    init {
        (0 until model.people).forEach(::forgetAll)
    }

    fun weigh(
        person: Int, at: LocalDateTime, kg: Double, fat: Double? = 28.1, muscle: Double? = 31.9, visceral: Int? = 11, bmr: Int? = 1700, bmi: Double? = 27.0,
    ) {
        val number = ++measured[person]
        keep(person, bits(256) {
            put(0, 12, (kg * 20).roundToInt())
            put(16, 10, fat.tenths())
            put(27, 5, visceral ?: 0)
            put(32, 12, bmr ?: 0)
            put(48, 10, muscle.tenths())
            put(58, 6, at.year - 2000)
            put(64, 10, bmi.tenths())
            put(74, 6, at.minute)
            put(92, 4, at.monthValue)
            put(96, 5, at.dayOfMonth)
            put(101, 5, at.hour)
            put(192, 16, number)
            put(208, 12, (kg * 20).roundToInt())
        })
    }

    fun press(person: Int, at: LocalDateTime, systolic: Int, diastolic: Int, pulse: Int, moved: Boolean = false, irregular: Boolean = false, cuffWell: Boolean = true, wristWell: Boolean = true) {
        ++measured[person]
        keep(person, bits(112) {
            put(0, 8, diastolic)
            put(8, 8, systolic - 25)
            put(18, 6, at.year - 2000)
            put(24, 8, pulse)
            put(32, 1, if (moved) 1 else 0)
            put(33, 1, if (irregular) 1 else 0)
            put(34, 4, at.monthValue)
            put(38, 5, at.dayOfMonth)
            put(43, 5, at.hour)
            put(48, 2, if (wristWell) 0 else 1)
            put(51, 1, if (cuffWell) 1 else 0)
            put(52, 6, at.minute)
            put(58, 6, at.second)
        })
    }

    /** What was measured stays written, as on the real ones: only the index forgets it. */
    fun forgetAll(person: Int) {
        measured[person] = 0
        index(person, 0)
    }

    private fun keep(person: Int, record: ByteArray) {
        val place = (measured[person] - 1) % model.kept
        record.copyInto(memory, starts[person] + place * recordSize)
        index(person, place + 1)
    }

    private fun index(person: Int, next: Int) {
        if (model == OmronModel.SCALE) {
            // The highest bit makes the number of bits even, so that 0x80 can only mean that nothing is kept.
            memory[0x01A0 + person] = (if (next == 0) 0x80 else next or (next.countOneBits() % 2 shl 7)).toByte()
            memory[0x01A4 + person] = (0x80 or measured[person].coerceAtMost(model.kept)).toByte()
        } else {
            word(0x0260 + 2 * person, 0x8000 or next)
            word(0x0264 + 2 * person, 0x8000 or measured[person].coerceAtMost(model.kept))
            word(0x0268 + 4 * person, measured[person])
            word(0x026A + 4 * person, 0x8000)
        }
    }

    private fun word(address: Int, value: Int) {
        memory[address] = (value shr 8).toByte()
        memory[address + 1] = value.toByte()
    }

    /** Where in its memory a [place] of a [person] begins. */
    fun address(person: Int, place: Int) = starts[person] + place * recordSize

    // --- what a phone does with it ---

    fun connected() {
        ears.clear()
        open = false
        begun = false
        lost = false
        shows = if (waitsForApp) "P" else ""
        clock?.let {
            listOf(it.monthValue, it.year - 2000, it.hour, it.dayOfMonth, it.second, it.minute).forEachIndexed { i, part -> memory[0x0294 + i] = part.toByte() }
        }
    }

    fun listen(ear: OmronEar, on: Boolean) {
        asked += (if (on) "listen " else "leave ") + ear.name.lowercase()
        if (on) ears += ear else ears -= ear
        if (on && model == OmronModel.SCALE && !open && ear != OmronEar.FIRST && ear != OmronEar.LOCK) lost = true
    }

    fun knock(letter: ByteArray, confirmed: Boolean) {
        val word = when (letter[0].toInt()) {
            0 -> "new key"
            1 -> "open"
            else -> "may I give a key"
        } + if (confirmed) "" else ", unconfirmed"
        asked += word
        val given = letter.copyOfRange(1, letter.size)
        val answer = lockSays(word) ?: when (letter[0].toInt()) {
            0 -> if (waitsForApp) {
                key = given
                byteArrayOf(0x80.toByte(), 0)
            } else {
                byteArrayOf(0x80.toByte(), 1)
            }
            1 -> {
                open = key?.contentEquals(given) == true
                byteArrayOf(0x81.toByte(), if (open) 0 else 1)
            }
            else -> byteArrayOf(0x82.toByte(), if (waitsForApp) 0 else 0x0F)
        }
        if (answer.isNotEmpty()) say(OmronEar.LOCK, answer)
    }

    /** Opens whatever the lock says: some models say yes in other words. */
    fun openAnyway() {
        open = true
    }

    fun ask(message: ByteArray) {
        val from = (message[3].toInt() and 0xFF shl 8) or (message[4].toInt() and 0xFF)
        val word = when (message[1].toInt()) {
            0 -> "begin"
            1 -> "read %04x %d".format(from, message[5])
            0x0F -> if (message[2].toInt() == 0) "end" else "give up"
            else -> error("The app never asks for this: ${message.joinToString(" ") { "%02x".format(it) }}")
        }
        asked += word
        check(message.fold(0) { sum, byte -> sum xor byte.toInt() } and 0xFF == 0) { "$word doesn't add up" }
        val wrong = mishap(word)
        if (wrong == Mishap.GONE) return hangUp()
        val answer = when {
            word == "end" || word == "give up" -> {
                shows = if (begun && word == "end") "OK" else "Err"
                begun = false
                if (model == OmronModel.SCALE) hangUpLater()
                frame(0x8F00, 0, 0, byteArrayOf())
            }
            // A scale wants the lock left alone before it begins.
            lost || !open || model == OmronModel.SCALE && OmronEar.LOCK in ears -> {
                shows = "Err"
                return
            }
            word == "begin" -> {
                begun = true
                frame(0x8000, 0, 16, ByteArray(16) { it.toByte() })
            }
            !begun -> return
            wrong == Mishap.REFUSAL -> frame(0x8100, from, message[5].toInt(), byteArrayOf(), code = 0x0D)
            else -> frame(0x8100, from, message[5].toInt(), memory.copyOfRange(from, from + message[5]))
        }
        if (wrong == Mishap.SILENCE) return
        if (wrong == Mishap.SPOILED) answer[answer.size - 3] = (answer[answer.size - 3].toInt() xor 4).toByte()
        val pieces = answer.toList().chunked(16).map { it.toByteArray() }
        repeat(if (wrong == Mishap.TWICE) 2 else 1) {
            pieces.dropLast(if (wrong == Mishap.LOST_PIECE) 1 else 0).forEachIndexed { i, piece -> say(OmronEar.entries[i], piece) }
        }
    }

    private fun say(ear: OmronEar, bytes: ByteArray) {
        if (ear in ears) speak(ear, bytes)
    }

    private fun frame(kind: Int, address: Int, size: Int, bytes: ByteArray, code: Int = 0): ByteArray {
        val head = intArrayOf(bytes.size + 8, kind shr 8, kind and 0xFF, address shr 8, address and 0xFF, size).map(Int::toByte).toByteArray()
        val all = head + bytes + code.toByte()
        return all + all.fold(0) { sum, byte -> sum xor byte.toInt() }.toByte()
    }

    private class Bits(size: Int) {
        val bytes = ByteArray(size / 8)

        /** The first bit of all is the highest one of the first byte. */
        fun put(from: Int, size: Int, value: Int) {
            require(value ushr size == 0) { "$value doesn't fit in $size bits" }
            for (i in 0 until size) if (value shr size - 1 - i and 1 == 1) {
                bytes[(from + i) / 8] = (bytes[(from + i) / 8].toInt() or (0x80 shr (from + i) % 8)).toByte()
            }
        }
    }

    private fun bits(size: Int, fill: Bits.() -> Unit) = Bits(size).apply(fill).bytes

    private fun Double?.tenths() = this?.let { (it * 10).roundToInt() } ?: 0
}

/** The link with a [device] that is near, with nothing of Android between them. [asking]: Android asks the person whether to pair, and says so here. */
internal class PretendOmronLink(val device: PretendOmron, private val scope: CoroutineScope, private var asking: ((Boolean) -> Unit)? = null) : OmronLink {
    override val heard = Channel<OmronHeard>(Channel.UNLIMITED)
    override var up = true
        private set

    init {
        device.speak = { ear, bytes -> heard.trySend(OmronHeard(ear, bytes)) }
        device.hangUp = ::end
        device.hangUpLater = {
            scope.launch {
                delay(3_000)
                end()
            }
        }
        device.connected()
    }

    private fun end() {
        up = false
        heard.close()
    }

    override fun close() {
        end()
        device.left()
    }

    /** Each thing takes the radio a moment. */
    private suspend fun near(what: String = "") {
        delay(15)
        if (device.mishap(what) == Mishap.GONE) end()
        if (!up) throw OmronError(OmronTrouble.LOST, "the pretend device hung up")
    }

    override suspend fun listen(ear: OmronEar, on: Boolean) {
        near()
        asking?.let { tell ->
            asking = null
            tell(true)
            delay(5_000)
            tell(false)
        }
        device.listen(ear, on)
    }

    override suspend fun knock(letter: ByteArray, confirmed: Boolean) {
        near()
        device.knock(letter, confirmed)
    }

    override suspend fun ask(message: ByteArray) {
        near()
        device.ask(message)
    }

    override suspend fun model(): String? {
        near()
        device.asked += "model"
        return device.name
    }

    override suspend fun battery(): Int? {
        near("battery")
        device.asked += "battery"
        return device.battery
    }
}

/** The air around the phone, where a device is heard while it is among those [calling]: somebody pressed its button. */
internal class PretendAir(private val scope: CoroutineScope) : OmronAir {
    val calling = CopyOnWriteArrayList<PretendOmron>()

    /** Why the phone can't listen. */
    @Volatile var trouble: OmronTrouble? = null

    /** Android has to pair with whoever is called, and asks the person first. */
    @Volatile var asks = false

    /** How many times somebody began to listen. */
    @Volatile var listened = 0
    val links = CopyOnWriteArrayList<PretendOmronLink>()

    /** What for, of each connection. */
    val errands = CopyOnWriteArrayList<OmronErrand>()

    /** The address that Android listens for with the app closed, by the kind of device. */
    val waits = ConcurrentHashMap<OmronModel, String>()

    /** How many times it was told to. */
    @Volatile var waited = 0
    override val radio = MutableStateFlow(true)

    override fun calls(): Flow<OmronNear> = flow {
        listened++
        while (true) {
            trouble?.let { throw OmronError(it, "the test wants it so") }
            for (device in calling) emit(OmronNear(device.mac, device.airName, OmronCall(device.waitsForApp, device.clockSet, 1).takeIf { device.plainCall }))
            delay(250)
        }
    }

    override fun waitFor(model: OmronModel, address: String) {
        waits -= model
        if (!radio.value) throw OmronError(OmronTrouble.BLUETOOTH_OFF, "Bluetooth is off")
        trouble?.let { throw OmronError(it, "the test wants it so") }
        waits[model] = address
        waited++
    }

    override fun stopWaiting(model: OmronModel) {
        waits -= model
    }

    /** Whoever turns Bluetooth off or on also ends what Android listens for. */
    fun turn(on: Boolean) {
        waits.clear()
        radio.value = on
    }

    override suspend fun connect(address: String, errand: OmronErrand, asking: (Boolean) -> Unit): OmronLink {
        errands += errand
        delay(400)
        val device = calling.firstOrNull { it.mac == address } ?: throw OmronError(OmronTrouble.LOST, "it went away")
        check(links.none { it.up && it.device === device }) { "two links with one device, whose answers would mix" }
        return PretendOmronLink(device, scope, asking.takeIf { asks }).also { links += it }
    }
}
