package club.touchtech.openmemeband.protocol.intake

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IntakeTextTest {
    private val now = LocalDateTime.of(2026, 12, 29, 21, 10)

    private fun read(text: String) = IntakeText.read(text, now)

    private fun today(hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, 29, hour, minute)

    @Test
    fun coffeeNow() = assertEquals(listOf(ReadIntake(IntakeKind.COFFEE, today(21, 10))), read("Café agora"))

    @Test
    fun twoBeersAtEightAreOfTheEvening() = assertEquals(listOf(ReadIntake(IntakeKind.DRINK, today(20), 2)), read("duas cervejas às 8"))

    @Test
    fun medicineByItsName() {
        assertEquals(listOf(ReadIntake(IntakeKind.MEDICINE, today(8), 1, "losartana")), read("tomei o losartana às 8"))
        assertEquals(listOf(ReadIntake(IntakeKind.MEDICINE, today(8), 1, "")), read("tomei o remédio às 8"))
    }

    @Test
    fun breakfastIsAMealAndNoCoffee() = assertEquals(IntakeKind.MEAL, read("café da manhã às 7h30").single().kind)

    @Test
    fun severalAtOnceShareTheTime() {
        val all = read("jantar e um café às 19:45")
        assertEquals(listOf(IntakeKind.MEAL, IntakeKind.COFFEE), all.map { it.kind })
        assertTrue(all.all { it.at == today(19, 45) })
    }

    @Test
    fun agoAndYesterday() {
        assertEquals(today(20, 40), read("2 coffees 30 min ago").single().at)
        assertEquals(2, read("2 coffees 30 min ago").single().count)
        assertEquals(today(19, 10), read("cerveja há 2 horas").single().at)
        assertEquals(LocalDateTime.of(2026, 12, 28, 22, 0), read("vinho ontem às 22h").single().at)
    }

    @Test
    fun aTimeStillToComeWasYesterday() = assertEquals(LocalDateTime.of(2026, 12, 28, 23, 0), read("café às 23h").single().at)

    @Test
    fun whatSaysNothingIsLeftOut() {
        assertEquals(emptyList(), read("dormi bem"))
        assertEquals(emptyList(), read(""))
    }

    @Test
    fun onlyWhatWasNotedTellsOfTheNight() {
        val bed = 100_000L
        fun coffee(at: Long) = Intake(1, IntakeKind.COFFEE, at)
        assertNull(IntakeNights.lateCoffee(emptyList(), bed))
        assertEquals(true, IntakeNights.lateCoffee(listOf(coffee(bed - 3600)), bed))
        assertEquals(false, IntakeNights.lateCoffee(listOf(coffee(bed - 10 * 3600)), bed))
        assertNull(IntakeNights.drank(listOf(coffee(bed - 3600)), bed))
        // Bed at 23:00 in UTC: a lunch at 12:00 says nothing of dinner, a dinner at 19:00 is early, one at 21:00 late.
        val night = 23 * 3600L
        fun meal(hour: Int) = listOf(Intake(1, IntakeKind.MEAL, hour * 3600L))
        assertNull(IntakeNights.lateMeal(meal(12), night, 0))
        assertEquals(false, IntakeNights.lateMeal(meal(19), night, 0))
        assertEquals(true, IntakeNights.lateMeal(meal(21), night, 0))
    }

    @Test
    fun energyDrinksAreCaffeineAndNoAlcohol() {
        val one = read("two energy drinks").single()
        assertEquals(IntakeKind.COFFEE to 2, one.kind to one.count)
        assertEquals(IntakeKind.DRINK, read("two drinks").single().kind)
    }
}
