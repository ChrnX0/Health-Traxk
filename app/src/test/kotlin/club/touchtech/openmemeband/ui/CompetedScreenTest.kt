package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.withProfile
import club.touchtech.openmemeband.health.CompetedLiftStore
import club.touchtech.openmemeband.health.CompetedLiftStore.Answer
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.protocol.activity.CompetedLifts
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Lift
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** On the page of a squat, a bench press or a deadlift: where the load stands among the people who compete, and which of the three the exercise is. */
class CompetedScreenTest : RealApp() {
    private val today = LocalDate.now()

    private fun noon(daysAgo: Long) = today.minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** A man of 41 who weighs 78 kg, if nothing else is said. No birthday is near. */
    private fun person(age: Long = 41, sex: Int = 1, kg: Float = 78f) =
        app.features.update { it.withProfile(UserProfile(178, kg, today.minusYears(age).minusDays(100), sex, 8_000, 400)) }

    private fun show(exercise: String) {
        open(height = 6000)
        go(Route.StrengthExercise(exercise))
    }

    private fun answer(lift: String) {
        tap(ROW)
        assertSees(ASK)
        tap(lift)
        assertGone(ASK)
    }

    /** The one marked in the sheet, which is left open. */
    private fun marked(): List<String> {
        tap(ROW)
        assertSees(ASK)
        return inFront().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map(::words)
    }

    /** What the row under the records says. */
    private fun row() = texts().filter { it.startsWith("$ROW ") }.map { it.removePrefix("$ROW ") }

    /** The loads of the list, from the first down. */
    private fun rungs() = texts().filter { it.startsWith("Acima d") || it.startsWith("Você ") }.map { it.replace(DAY, " · … ") }

    @Test
    fun `the estimated maximum stands among people of the same sex, age and weight`() {
        app.putSession(noon(40), "Supino reto" to "5x70")
        app.putSession(noon(3), "Supino reto" to "8x60 5x80")
        show("Supino reto")
        assertSees("Entre quem compete")
        assertSees("5 a 13 de cada 100 Levantam menos que você, entre os homens de 40 a 44 anos e de peso parecido com o seu que competem neste exercício.")
        assertEquals(
            listOf("Acima de 90 de cada 100 154 kg", "Acima de 75 de cada 100 138 kg", "Acima da metade 122 kg", "Acima de 25 de cada 100 107 kg", "Acima de 10 de cada 100 93 kg", "Você 1RM estimado · … 90 kg"),
            rungs(),
        )
        assertExactly("Seu peso 78,0 kg")
        assertExactly("Vezes o seu peso 1,2")
        assertSees("levantar menos que metade delas não é fraqueza")
        // The name tells which lift it is, and the row says it.
        assertEquals(listOf("Supino reto com barra"), row())
        val marks = marked()
        assertTrue("$marks", marks.single().startsWith("Supino reto com barra"))
    }

    @Test
    fun `it says how it is worked out, and of whom`() {
        app.putSession(noon(3), "Levantamento terra" to "3x120")
        show("Levantamento terra")
        assertFalse(sees("OpenPowerlifting"))
        explain("Entre quem compete")
        for (part in listOf("185 mil", "OpenPowerlifting", "não são uma tabela oficial", "a carga conta o peso da barra", "Não são metas nem cargas para tentar")) assertSees(part)
    }

    @Test
    fun `an exercise whose name doesn't tell is asked about, and what is said holds`() {
        app.putSession(noon(3), "Supino" to "1x100")
        show("supino")
        assertSees("Toque para dizer qual levantamento é este")
        assertFalse(sees("Entre quem compete"))
        assertEquals("nothing is marked", emptyList<String>(), marked())
        tap("Supino reto com barra")
        assertSees("17 de cada 100 Levantam menos que você")
        assertEquals(listOf("Supino reto com barra"), row())
        answer("Agachamento com barra")
        assertTrue("${row()}", await { row() == listOf("Agachamento com barra") })
        // The page goes on under the sheet, and nothing on it is lost with an answer.
        assertSees("Entre quem compete")
        answer("Nenhum deles")
        assertSees("Não comparar")
        assertGone("Entre quem compete")
        assertEquals(mapOf("supino" to Answer(null)), CompetedLiftStore.said(app))
        val marks = marked()
        assertTrue("$marks", marks.single().startsWith("Nenhum deles"))
    }

    @Test
    fun `an exercise that is none of the three is left alone`() {
        app.putSession(noon(3), "Rosca direta" to "5x40", "Supino inclinado" to "5x60", "Agachamento livre" to "20 25")
        open(height = 6000)
        for (exercise in listOf("Rosca direta", "Supino inclinado", "Agachamento livre")) {
            go(Route.StrengthExercise(exercise))
            assertExactly(exercise)
            assertSees("Músculos")
            assertFalse(exercise, sees("quem compete"))
        }
    }

    @Test
    fun `what the comparison lacks is told in its place`() {
        app.putSession(noon(3), "Supino reto" to "5x80", "Agachamento livre" to "12x80")
        show("Supino reto")
        assertSees("5 a 13 de cada 100")
        person(age = 17)
        assertSees("A comparação só vale dos 18 aos 74 anos, pela sua idade no dia do recorde.")
        assertFalse(sees("de cada 100"))
        person(kg = 200f)
        assertSees("A comparação só vale para quem pesa de 57 a 165 kg, na sua idade e no seu sexo. Fora disso, poucas pessoas competem.")
        app.features.update { it.copy(profile = null) }
        assertSees("Com o seu perfil, o app mostra onde a sua carga fica entre quem compete neste exercício.")
        tap("Preencher o perfil")
        assertEquals(Route.SettingsSub(SettingsPage.PROFILE), ViewModelProvider(activity)[Navigator::class.java].stack.last())
        go(Route.StrengthExercise("Agachamento livre"))
        assertSees("A comparação precisa de uma série de até 10 repetições com a sua maior carga.")
    }

    @Test
    fun `women stand among women, by the weight that a scale told before the record`() {
        app.putSession(noon(3), "Agachamento livre" to "1x100")
        open(height = 6000)
        person(age = 24, sex = 2, kg = 80f)
        app.features.health.store.putExternal(listOf(5L to 58.0, 1L to 60.5).map { (ago, kg) -> ExternalRow("w$ago", "weight", noon(ago), noon(ago), null, kg, app = "com.scale") }, 1)
        app.features.health.store.notifyChanged()
        go(Route.StrengthExercise("Agachamento livre"))
        assertSees("Levantam menos que você, entre as mulheres de 20 a 24 anos e de peso parecido com o seu")
        assertEquals(listOf("144 kg", "129 kg", "114 kg", "100 kg", "99 kg", "85 kg"), rungs().map { KILOS.find(it)?.value })
        assertTrue("${texts()}", texts().any { it.startsWith("Seu peso 58,0 kg ") })
        assertExactly("Vezes o seu peso 1,7")
    }

    /** Fewer than 5 in 100 and more than 95 are all that the numbers tell at the ends. */
    @Test
    fun `at the ends it says no more than what is known`() {
        fun place(lift: Lift, kg: Double, reps: Int = 1) = CompetedLifts.people(lift, sex = 1, ageYears = 41, weightKg = 78.0)!!.place(kg, reps, lifted = kg)
        app.putSession(noon(3), "Agachamento livre" to "1x40", "Levantamento terra" to "1x400", "Supino reto" to "10x65")
        assertEquals(CompetedLifts.Place(0, 0) to CompetedLifts.Place(100, 100), place(Lift.SQUAT, 40.0) to place(Lift.DEADLIFT, 400.0))
        open(height = 6000)
        person()
        go(Route.StrengthExercise("Agachamento livre"))
        assertSees("Menos de 5 de cada 100 Levantam menos que você")
        go(Route.StrengthExercise("Levantamento terra"))
        assertSees("Mais de 95 de cada 100 Levantam menos que você")
        assertEquals("Você", rungs().first().substringBefore(' '))
        go(Route.StrengthExercise("Supino reto"))
        // 10 repetitions with 65 kg make 87 kg, and may be off by a tenth.
        assertTrue("${texts()}", await { texts().any { Regex("Até \\d+ de cada 100 Levantam menos que você.*").matches(it) } })
        app.putSession(noon(2), "Agachamento livre" to "10x170")
        go(Route.StrengthExercise("Agachamento livre"))
        assertTrue("${texts()}", await { texts().any { Regex("\\d+ ou mais de cada 100 Levantam menos que você.*").matches(it) } })
        // Whoever stands over half of them needs no such word.
        assertFalse(sees("não é fraqueza"))
    }

    @Test
    fun `the sheet stays open as the phone turns`() {
        app.putSession(noon(3), "Supino" to "1x100")
        show("Supino")
        tap(ROW)
        assertSees(ASK)
        rotate()
        assertSees(ASK)
        tap("Supino reto com barra")
        assertGone(ASK)
        assertEquals(mapOf("supino" to Answer(Lift.BENCH_PRESS)), CompetedLiftStore.said(app))
    }

    private companion object {
        const val ROW = "Comparar com quem compete"
        const val ASK = "Qual destes levantamentos é este exercício?"

        /** " · ter. 21 dez. " */
        val DAY = Regex(" · (hoje|ontem|\\p{Ll}{3}\\. \\d+ \\p{L}{3,4}\\.( \\d{4})?) ")
        val KILOS = Regex("\\d+ kg$")
    }
}
