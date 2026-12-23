package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.toHex
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A workout the phone starts: the bytes below were written by an encoder of their own, from the band's own list of fields. */
class LiveWorkoutTest {
    private val quarterToSix = ZonedDateTime.of(2026, 12, 23, 17, 45, 0, 0, ZoneId.of("America/Sao_Paulo"))

    private fun answer(bytes: String) = (Incoming.parse(8, bytes.split(" ")[3].toInt(16), hex(bytes)) as Incoming.Workout).message

    private fun assertBytes(expected: String, bytes: ByteArray) = assertEquals(hex(expected).toHex(), bytes.toHex())

    @Test
    fun `the four orders differ only in their number`() {
        fun order(number: String) = "08 08 10 1A 52 13 A2 01 10 08 CC E5 B0 D9 06 12 02 08 17 18 08 20 $number 30 03"
        assertBytes(order("00"), LiveWorkout.order(WorkoutOrder.START, 8, quarterToSix))
        assertBytes(order("01"), LiveWorkout.order(WorkoutOrder.PAUSE, 8, quarterToSix))
        assertBytes(order("02"), LiveWorkout.order(WorkoutOrder.RESUME, 8, quarterToSix))
        assertBytes(order("03"), LiveWorkout.order(WorkoutOrder.FINISH, 8, quarterToSix))
    }

    @Test
    fun `an order carries the sport and a zone east of Greenwich with its half hour`() {
        val sameMoment = quarterToSix.withZoneSameInstant(ZoneId.of("Asia/Kolkata"))
        assertBytes("08 08 10 1A 52 14 A2 01 11 08 CC E5 B0 D9 06 12 02 08 2C 18 C6 05 20 01 30 03", LiveWorkout.order(WorkoutOrder.PAUSE, 710, sameMoment))
    }

    @Test
    fun `the band answers an order with a number`() {
        assertEquals(WorkoutMessage.Answer(LiveWorkout.ORDER_DONE), answer("08 08 10 1A 52 07 AA 01 04 08 00 28 02"))
        assertEquals(WorkoutMessage.Answer(LiveWorkout.ORDER_NOT_FROM_PHONE), answer("08 08 10 1A 52 07 AA 01 04 08 01 28 02"))
        assertEquals(WorkoutMessage.Answer(LiveWorkout.ORDER_NONE_RUNNING), answer("08 08 10 1A 52 07 AA 01 04 08 02 28 02"))
        assertEquals(WorkoutMessage.Answer(LiveWorkout.ORDER_NO_SUCH_SPORT), answer("08 08 10 1A 52 07 AA 01 04 08 04 28 02"))
    }

    @Test
    fun `an answer says which results of its own the band sent along`() {
        assertEquals(WorkoutMessage.Answer(LiveWorkout.ORDER_DONE, results = setOf(1, 9)), answer("08 08 10 1A 52 0F AA 01 0C 08 00 28 02 3A 06 08 DD 04 48 83 01"))
    }

    @Test
    fun `a band that does not know the order says so with a status alone`() {
        assertEquals(Incoming.Ack(8, 26, 1), Incoming.parse(8, 26, hex("08 08 10 1A A0 06 01")))
    }

    @Test
    fun `asks what is running with nothing but the question`() {
        assertBytes("08 08 10 1D", LiveWorkout.ask())
    }

    @Test
    fun `the band tells what is running and who started it`() {
        val zone = "1A 17 08 17 10 00 1A 11 41 6D 65 72 69 63 61 2F 53 61 6F 5F 50 61 75 6C 6F"
        assertEquals(
            WorkoutMessage.Running(sport = 1, paused = true, usesGps = true, byPhone = true),
            answer("08 08 10 1D 52 2E C2 01 2B 08 01 10 CC E5 B0 D9 06 $zone 20 00 28 01 30 00 38 02 40 01"),
        )
        assertEquals(
            WorkoutMessage.Running(sport = 8, paused = false, usesGps = false, byPhone = false),
            answer("08 08 10 1D 52 2E C2 01 2B 08 08 10 CC E5 B0 D9 06 $zone 20 00 28 00 30 01 38 02 40 00"),
        )
        assertNull((answer("08 08 10 1D 52 26 C2 01 23 08 00 10 CC E5 B0 D9 06 $zone 20 00") as WorkoutMessage.Running).sport)
    }

    @Test
    fun `tells the wrist every number the phone knows`() {
        assertBytes(
            "08 08 10 31 52 1C CA 02 19 08 DD 04 10 83 01 18 4A 20 C8 0B 28 92 03 30 99 03 38 9A 0D 40 58 48 A7 01",
            LiveWorkout.numbers(
                PhoneNumbers(
                    seconds = 605, heartRate = 131, calories = 74, distanceM = 1480, paceSeconds = 402, averagePaceSeconds = 409,
                    steps = 1690, strideCm = 88, cadence = 167,
                ),
            ),
        )
    }

    @Test
    fun `a kilometre just finished goes with the numbers`() {
        assertBytes(
            "08 08 10 31 52 14 CA 02 11 08 DD 04 10 83 01 18 4A 20 E9 07 60 92 03 68 92 03",
            LiveWorkout.numbers(PhoneNumbers(seconds = 605, heartRate = 131, calories = 74, distanceM = 1001, kilometreSeconds = 402)),
        )
    }

    @Test
    fun `what the phone does not know goes as nought or stays out`() {
        // The band needs the first three; it draws a nought as "--".
        assertBytes("08 08 10 31 52 09 CA 02 06 08 03 10 00 18 00", LiveWorkout.numbers(PhoneNumbers(seconds = 3)))
    }

    @Test
    fun `a number too big for the band's own field does not cost it the whole message`() {
        // 255 bpm and 65535 kcal are the most those fields hold.
        assertBytes("08 08 10 31 52 0C CA 02 09 08 03 10 FF 01 18 FF FF 03", LiveWorkout.numbers(PhoneNumbers(seconds = 3, heartRate = 300, calories = 70_000)))
    }

    @Test
    fun `the band has a list of its own of what it can be told to begin`() {
        assertEquals(160, LiveWorkout.SPORTS.size)
        assertEquals(setOf(1, 9, 16, 308, 627, 10_002), setOf(0, 1, 9, 10, 16, 17, 25, 116, 308, 627, 628, 1_000, 10_002, 10_003) intersect LiveWorkout.SPORTS)
    }
}
