package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.NightHabits
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.health.operations
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Two groups of nights side by side on the page Sono, told in words that need no legend. */
class ComparedNightsTest : InTheMorning() {
    private val today get() = LocalDate.now().toEpochDay()

    private fun rate(back: Int, quality: Int, vararg factors: SleepDiaryStore.Factor) =
        SleepDiaryStore.save(app, today - back, SleepDiaryStore.Entry(quality = quality, factors = factors.map { it.key }.toSet()))

    private fun look() {
        open()
        go(Route.Sleep())
        tap("Comparar com outras noites")
    }

    /** Between what the difference told in [text] should be: from the smaller to the larger. */
    private fun assertMargin(text: String) {
        val (least, most) = Regex("A diferença deve ser de (\\d+) a (\\d+) min\\.").find(text)?.destructured ?: throw AssertionError("no margin in $text")
        assertTrue(text, least.toInt() < most.toInt())
    }

    @Test
    fun `four weeks are held against the four before in whole words`() {
        noHolidays()
        for (back in 0..55) {
            if (back < 28) night(back.toLong(), "23:00" to "06:30") else night(back.toLong(), "23:30" to "06:35")
            rate(back, if (back < 28) 4 else 3)
        }
        look()
        assertSees("28 noites nas últimas 4 semanas · 28 noites nas 4 anteriores")
        assertMargin(said("Tempo de sono: 25 min a mais", "7h 30m agora e 7h 05m antes."))
        said("Início do sono: 30 min mais cedo", "23:00 agora e 23:30 antes.")
        said("Nota que você deu ao sono: 1,0 a mais", "4,0 agora e 3,0 antes.")
        assertGone("Nenhuma diferença clara entre os dois períodos")
        assertGone("Contar também as noites atípicas")
        // That they began later before is told above, and is no other thing that changed.
        assertGone("Isto também mudou entre os dois períodos")
    }

    @Test
    fun `what did not change is told as the same and not as a zero`() {
        for (back in 0L..55) night(back, "23:00" to "06:30")
        // One better morning in twenty-eight. The coffees of now have nothing to explain.
        repeat(56) { if (it < 28 && it % 2 == 0) rate(it, if (it == 20) 5 else 4, CAFFEINE) else rate(it, 4) }
        look()
        assertSees("Nenhuma diferença clara entre os dois períodos.")
        assertGone("Isto também mudou entre os dois períodos")
        val alike = said("Sem diferença que dê para notar:", "nota que você deu ao sono")
        for (same in listOf("tempo de sono", "início do sono", "variação do horário de dormir", "oxigênio")) assertTrue("$same in $alike", same in alike)
        val zeros = texts().filter { it.endsWith(": 0m") || it.endsWith(": 0 min") || "0,0" in it }
        assertEquals("a difference of nothing in", emptyList<String>(), zeros)
    }

    /** The same hour of the clock as often before as after it: the middle stays, and what changed is how far from it one goes to bed. */
    @Test
    fun `a steadier bedtime is told as less variation`() {
        noHolidays()
        for (back in 0..55) {
            val off = back * 11 % 13 * 10 - 60
            val bedtime = LocalTime.of(23, 0).plusMinutes(if (back < 28) 0 else off.toLong())
            night(back.toLong(), "$bedtime" to "${bedtime.plusMinutes(450)}")
        }
        look()
        val varies = said("Variação do horário de dormir:", "a menos", "agora e")
        assertTrue(varies, Regex("0 min agora e [23]\\d min antes\\.").containsMatchIn(varies))
        assertGone("Início do sono: ")
    }

    /** Nights of five to nine hours, with or without a reason, can't tell half an hour from none. */
    @Test
    fun `weeks that vary too much to tell say so and not that they are alike`() {
        for (back in 0..55) night(back.toLong(), "23:00" to LocalTime.of(4, 0).plusMinutes(back * 101 % 240L).toString())
        look()
        assertSees("Nenhuma diferença clara entre os dois períodos.")
        said("As noites variam demais para saber:", "tempo de sono")
        assertFalse("${texts()}", said("Sem diferença que dê para notar:").contains("tempo de sono"))
    }

    /** The card is there for the choice about the unusual nights, with no night to tell of before them. */
    @Test
    fun `weeks with too few nights are told so and not with a dash`() {
        for (back in 0L..9) night(back, "23:00" to "06:30")
        rate(3, 2, SleepDiaryStore.Factor.ATYPICAL)
        look()
        assertSees("9 noites nas últimas 4 semanas · 0 noites nas 4 anteriores")
        assertSees("Para comparar, cada período precisa de pelo menos 10 noites.")
        assertGone("Nenhuma diferença clara entre os dois períodos")
        assertEquals("a dash for a number in", emptyList<String>(), texts().filter { "—" in it && it.any { c -> c.isDigit() } })
        tap("Contar também as noites atípicas")
        assertSees("10 noites nas últimas 4 semanas · 0 noites nas 4 anteriores")
        assertSees("Para comparar, cada período precisa de pelo menos 10 noites.")
        tap("Deixar de fora as noites atípicas")
        assertSees("9 noites nas últimas 4 semanas · 0 noites nas 4 anteriores")
    }

    /** A month off after one with no free day: the nights are there, and yet none is of the same kind. */
    @Test
    fun `weeks of other kinds of day are told so and not as few nights`() {
        noHolidays()
        WorkWeekStore.change(app) { emptySet() }
        DaysOffStore.save(app, DaysOffStore.Own("trip", "Férias", MarkedDays(LocalDate.now().minusDays(27), LocalDate.now(), works = false, everyYear = false)))
        for (back in 0L..55) night(back, "23:00" to "06:30")
        look()
        assertSees("28 noites nas últimas 4 semanas · 28 noites nas 4 anteriores")
        assertSees("As noites dos dois períodos caem em tipos de dia diferentes (trabalho ou folga), e por isso não são comparadas.")
        assertGone("cada período precisa de pelo menos")
    }

    /** The late coffees came with the shorter nights, and yet they don't have to be the reason. */
    @Test
    fun `what else changed between the weeks is told beside the difference`() {
        noHolidays()
        for (back in 0..55) {
            night(back.toLong(), "23:00" to if (back < 28) "05:50" else "06:30")
            if (back < 28 && back % 2 == 0) rate(back, 4, CAFFEINE) else rate(back, 4)
        }
        look()
        said("Tempo de sono: 40 min a menos", "6h 50m agora e 7h 30m antes.")
        assertSees("Isto também mudou entre os dois períodos e pode explicar a diferença:")
        assertSees("Cafeína tarde: 50% das noites agora, 0% antes")
    }

    /** Six weeks. After a late coffee, every third day, the night is 40 minutes shorter and worth a point less. */
    private fun coffees() {
        daysOff(5, 6)
        for (back in 0..41) {
            val late = back % 3 == 0
            night(back.toLong(), "23:00" to if (late) "05:50" else "06:30")
            if (late) rate(back, 3, CAFFEINE) else if (back % 4 == 1) rate(back, 4, NAP) else rate(back, 4)
        }
    }

    /** The diary of the morning, further up, can have a chip with the same name. */
    private fun choose(habit: String) = explain("Comparar noites com e sem", habit)

    @Test
    fun `what goes along with a habit is told with its numbers, and that habit comes first`() {
        coffees()
        look()
        assertSees("Comparar noites com e sem")
        assertSees("14 noites com · 28 noites sem")
        assertMargin(said("Tempo de sono: 40 min a menos", "6h 50m com e 7h 30m sem."))
        said("Nota que você deu ao sono: 1,0 a menos", "3,0 com e 4,0 sem.")
        assertTrue("${texts()}", said("Sem diferença que dê para notar:").contains("início do sono"))
        assertGone("Nenhuma diferença clara até agora")
        // The habit that changes something is ahead of the one that doesn't, each under its own words. The diary of the morning, above, has both.
        val order = listOf("Com diferença", "Cafeína tarde", "Sem diferença até agora", "Cochilo").map { texts().lastIndexOf(it) }
        assertEquals("${texts()}", order.sorted(), order)
        assertFalse("${texts()}", -1 in order)
        assertEquals(listOf("Cafeína tarde"), chosen())
        choose("Cochilo")
        assertSees("Nenhuma diferença clara até agora.")
        assertGone("40 min a menos")
        assertEquals(listOf("Cochilo"), chosen())
    }

    @Test
    fun `how it is worked out says from how much on a difference can be noticed`() {
        coffees()
        look()
        val least = "Dá para notar uma diferença a partir de 15 min de sono, 2 bpm em repouso ou 10% da sua VFC noturna, por exemplo."
        for ((opened, card) in listOf("Comparação de 4 semanas", "Comparar noites com e sem").withIndex()) {
            assertEquals("before the one of $card", opened, texts().count { it == least })
            explain(card)
            assertTrue("$card: ${texts()}", await { texts().count { it == least } == opened + 1 })
        }
    }

    /** The habit whose nights the card shows. */
    private fun chosen() = nodes().dropWhile { words(it) != "Comparar noites com e sem" }.filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map(::words)

    /** A screen takes two points off the mark of the night, and a coffee 40 minutes of its sleep: less, for what each of the two usually does. */
    @Test
    fun `habits come by how much changes with them, and then by how many nights had them`() {
        daysOff(5, 6)
        for (back in 0..41) {
            val factors = listOfNotNull(CAFFEINE.takeIf { back % 3 == 0 }, SCREEN.takeIf { back % 4 == 1 }, NAP.takeIf { back % 7 == 2 }, SleepDiaryStore.Factor.NOISE.takeIf { back % 5 == 4 })
            night(back.toLong(), "23:00" to if (CAFFEINE in factors) "05:50" else "06:30")
            rate(back, if (SCREEN in factors) 2 else 4, *factors.toTypedArray())
        }
        look()
        assertSees("Comparar noites com e sem")
        val order = listOf("Com diferença", "Tela à noite", "Cafeína tarde", "Sem diferença até agora", "Barulho", "Cochilo").map { texts().lastIndexOf(it) }
        assertEquals("${texts()}", order.sorted(), order)
        assertFalse("${texts()}", -1 in order)
    }

    @Test
    fun `a habit with few nights says how many it takes, and one nobody marked isn't offered`() {
        daysOff(5, 6)
        for (back in 0..29) night(back.toLong(), "23:00" to "06:30")
        repeat(30) { if (it in 3..6) rate(it, 4, CAFFEINE) else rate(it, 4) }
        look()
        assertSees("4 noites com · 26 noites sem")
        assertSees("Para comparar, são precisas pelo menos 5 noites com e 4 noites sem, do mesmo tipo de dia (trabalho ou folga) e a no máximo 6 semanas umas das outras.")
        assertGone("Sem diferença que dê para notar")
        assertGone("Tela à noite")
        assertGone("Treinou no dia")
        // The only habit there is needs no words to set it apart, and two nights of the weeks before are nothing to hold four weeks against.
        assertGone("Sem diferença até agora")
        waitForReaders()
        assertGone("Comparação de 4 semanas")
    }

    /** Nights that differ by an hour or more from one to the next hide what a coffee does: that isn't the same as nothing. */
    @Test
    fun `nights that can't tell say so and not that they are alike`() {
        daysOff(5, 6)
        for (back in 0..29) {
            night(back.toLong(), "23:00" to "0${5 + back * 7 % 3}:${10 + back * 11 % 40}")
            if (back % 4 == 0) rate(back, 4, CAFFEINE) else rate(back, 4)
        }
        look()
        assertTrue("${texts()}", said("Ainda não dá para saber:").contains("tempo de sono"))
        assertFalse("${texts()}", said("Sem diferença que dê para notar:").contains("tempo de sono"))
    }

    /** A coffee, a screen and a nap on the same days: each could be the reason, and only a draw can tell which. */
    @Test
    fun `what else goes along is told, and what one can choose leads to the trial`() {
        daysOff(5, 6)
        for (back in 0..41) {
            val late = back % 3 == 0
            night(back.toLong(), "23:00" to if (late) "05:50" else "06:30")
            if (late) rate(back, 4, CAFFEINE, SCREEN, NAP) else rate(back, 4)
        }
        look()
        assertSees("Estes pontos também mudam entre os dois grupos e podem explicar o resultado:")
        assertSees("Tela à noite: 100% das noites com, 0% das noites sem")
        assertSees("Cochilo: 100% das noites com, 0% das noites sem")
        assertGone("Isso não prova a causa")
        assertSees("Para testar, use o Teste em mim, em Descobertas")
        tap("Abrir Descobertas")
        // Its own title, and not the sentence that sent here.
        assertExactly("Teste em mim")
    }

    /** The workouts are there without a diary. */
    @Test
    fun `a day with a workout is held against the others with nothing noted`() {
        daysOff(5, 6)
        for (back in 0..41) {
            night(back.toLong(), "23:00" to if (back % 3 == 0) "07:10" else "06:30")
            // At two in the afternoon it is the same day in Brazil, wherever nine in the morning is now. Every other one is a walk.
            if (back % 3 == 0) store.putDone(at("14:00", back.toLong()), sport = if (back % 6 == 0) INDOOR_WALKING else 1, seconds = 1_800, metres = 5_000)
        }
        look()
        choose("Treinou no dia")
        assertSees("14 noites com · 28 noites sem")
        said("Tempo de sono: 40 min a mais", "8h 10m com e 7h 30m sem.")
        assertSees("Vem dos treinos registrados.")
        // A walk is a workout: that one goes along with the other explains nothing.
        assertGone("Estes pontos também mudam")
        assertSees("Isso não prova a causa: outra coisa dos mesmos dias pode explicar.")
        assertGone("Abrir Descobertas")
        assertGone("Cafeína tarde")
        tap("Ver as noites usadas")
        for ((title, length) in listOf("Noites com (14)" to "8h 10m", "Noites sem (28)" to "7h 30m")) {
            assertSees(title)
            val lines = written().dropWhile { it != title }.drop(1).takeWhile { ": " in it }.map { it.substringAfter(": ") }
            assertEquals(title, listOf(length), lines.distinct())
            assertEquals(title, "Noites \\w+ \\((\\d+)\\)".toRegex().find(title)!!.groupValues[1].toInt(), lines.size)
        }
        choose("Registrou caminhada no dia")
        assertSees("7 noites com · 35 noites sem")
    }

    /** The page said how long one slept before each kind of morning, two averages with no word of how much nights differ anyway. */
    @Test
    fun `the nights one woke up rested from are told from those one woke up tired from`() {
        daysOff(5, 6)
        for (back in 0..41) {
            val waking = back % 3
            night(back.toLong(), "23:00" to listOf("07:10", "06:50", "06:30")[waking])
            val screen = setOfNotNull(SCREEN.key.takeIf { waking == 2 })
            SleepDiaryStore.save(app, today - back, SleepDiaryStore.Entry(quality = 4, energy = listOf(4, 3, 2)[waking], factors = screen))
        }
        look()
        choose("Acordou com disposição")
        assertSees("14 noites com disposição ao acordar · 14 noites com cansaço")
        assertMargin(said("Tempo de sono: 40 min a mais", "8h 10m com disposição e 7h 30m com cansaço."))
        assertSees("Tela à noite: 0% das noites com disposição, 100% das noites com cansaço")
        assertSees("Vem da sua resposta de como acordou. “Mais ou menos” fica de fora.")
        assertGone("Abrir Descobertas")
        tap("Ver as noites usadas")
        assertSees("Noites com disposição ao acordar (14)")
        assertSees("Noites com cansaço ao acordar (14)")
    }

    /** What one can write down is still asked for: how one woke up is no habit. */
    @Test
    fun `a morning that was answered with nothing else still says what to mark`() {
        daysOff()
        for (back in 0..5) {
            night(back.toLong(), "23:00" to "06:30")
            SleepDiaryStore.update(app, today - back) { it.copy(energy = if (back < 4) 4 else 2) }
        }
        look()
        assertSees("Acordou com disposição")
        assertSees("4 noites com disposição ao acordar · 2 noites com cansaço")
        assertSees("Para comparar, são precisas pelo menos 5 noites de um grupo e 4 noites do outro")
        assertSees("O que só você sabe, como café tarde ou álcool, marque no diário matinal desta página para comparar também.")
    }

    @Test
    fun `with nothing to compare, the card says what there could be and what to mark`() {
        for (back in 0L..9) night(back, "23:00" to "06:30")
        repeat(10) { rate(it, 4) }
        look()
        assertSees("Comparar noites com e sem")
        assertSees("Ainda não há o que comparar. O app compara sozinho as noites depois de um treino, de um cochilo ou de um dia com mais passos ou estresse")
        assertSees("O que só você sabe, como café tarde ou álcool, marque no diário matinal desta página para comparar também.")
        assertGone("noites com ·")
        assertGone("Ver as noites usadas")
    }

    /** The day of an illness isn't a usual one, and yet it is what the illness is held against the others by. */
    @Test
    fun `marked days count only for what marks them`() {
        daysOff(5, 6)
        for (back in 0..41) {
            val ill = back in 14..20
            night(back.toLong(), "23:00" to if (ill) "05:30" else "06:30")
            rate(back, 4, *listOfNotNull(SCREEN.takeIf { back % 3 == 0 }, SleepDiaryStore.Factor.ILLNESS.takeIf { ill }).toTypedArray())
        }
        look()
        assertSees("7 noites com · 35 noites sem")
        said("Tempo de sono: 1h 00m a menos", "6h 30m com e 7h 30m sem.")
        choose("Tela à noite")
        // Of its 14 nights, two were ill ones.
        assertSees("12 noites com · 23 noites sem")
        assertSees("Nenhuma diferença clara até agora.")
    }

    /** The diary of the morning is on the same page, and the band can bring a night of before while it is read. */
    @Test
    fun `the cards follow what is noted and what arrives while the page is open`() {
        daysOff()
        for (back in 0L..55) if (back != 5L) night(back, "23:00" to "06:30")
        repeat(56) { if (it % 3 == 0) rate(it, 4, CAFFEINE) else rate(it, 4) }
        look()
        assertSees("27 noites nas últimas 4 semanas · 28 noites nas 4 anteriores")
        assertSees("19 noites com · 36 noites sem")
        night(5, "23:00" to "06:30")
        store.notifyChanged()
        assertSees("28 noites nas últimas 4 semanas · 28 noites nas 4 anteriores")
        assertSees("19 noites com · 37 noites sem")
        rate(6, 4)
        assertSees("18 noites com · 38 noites sem")
        rate(7, 4, SleepDiaryStore.Factor.ATYPICAL)
        assertSees("27 noites nas últimas 4 semanas · 28 noites nas 4 anteriores")
        assertSees("18 noites com · 37 noites sem")
    }

    @Test
    fun `a year of nights is read only once the group is open`() {
        for (back in 0L..9) night(back, "23:00" to "06:30")
        open()
        go(Route.Sleep())
        assertSees("Comparar com outras noites")
        waitForReaders()
        fun asked(read: () -> Unit): Long {
            val before = store.operations()
            read()
            return store.operations() - before
        }
        fun habits() = asked { NightHabits.upTo(app, store, LocalDate.now(), ZoneId.systemDefault()) }
        fun lately() = asked { NightHabits.lately(app, store, LocalDate.now(), ZoneId.systemDefault(), everyNight = false) }
        assertTrue("the habits were read with the group closed", habits() > 0)
        assertTrue("the weeks were read with the group closed", lately() > 0)
        store.notifyChanged()
        tap("Comparar com outras noites")
        assertSees("Comparar noites com e sem")
        waitForReaders()
        assertEquals("read once for the page", 0L to 0L, habits() to lately())
    }

    @Test
    fun `the page tells the night as the morning notice does`() {
        for (back in 0L..7) night(back, "23:00" to "06:30")
        look()
        assertSees("Você dormiu 7h 30m, dentro do seu normal (7h 09m a 7h 51m).")
        assertSees("A pulseira registrou 100% da noite.")
        assertGone("Trechos sem registro: 0")
    }

    @Test
    fun `a night that nothing broke says so, and one with no stages says nothing of it`() {
        night(0, "23:00" to "06:00")
        open()
        go(Route.Sleep())
        tap("Leituras da noite")
        assertSees("Estágios do sono: registrados em 100% da noite.")
        assertSees("Interrupções da noite")
        assertSees("Nenhuma interrupção registrada nesta noite.")
        assertGone("Vezes que você acordou")
    }

    private companion object {
        val CAFFEINE = SleepDiaryStore.Factor.CAFFEINE
        val NAP = SleepDiaryStore.Factor.NAP
        val SCREEN = SleepDiaryStore.Factor.SCREEN
        const val INDOOR_WALKING = 333
    }
}
