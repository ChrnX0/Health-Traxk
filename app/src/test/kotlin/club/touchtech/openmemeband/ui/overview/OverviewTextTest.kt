package club.touchtech.openmemeband.ui.overview

import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.Training.Vo2Rating
import club.touchtech.openmemeband.protocol.discovery.Estimate
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.NightSentinel
import club.touchtech.openmemeband.protocol.overview.AreaView
import club.touchtech.openmemeband.protocol.overview.Change
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.Known
import club.touchtech.openmemeband.protocol.overview.Newest
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Place
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.protocol.overview.Urgent
import club.touchtech.openmemeband.ui.RealApp
import club.touchtech.openmemeband.ui.components.countedInTenths
import club.touchtech.openmemeband.ui.settings.otherAppName
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import club.touchtech.openmemeband.ui.today.asNote
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.workouts.whenText
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words of the general health: each number has a name, a unit, a mark and a colour, and a difference is told as large as anybody would notice it. */
class OverviewTextTest : RealApp() {
    /** What [content] tells in a page of the app. */
    private fun <T> told(content: @Composable () -> T): T {
        var told: T? = null
        activity.setContent { OpenMemeBandTheme(reduceMotion = true) { told = content() } }
        settle(100)
        return told!!
    }

    /** With common spaces and without what only says where a line may be broken. */
    private fun String.common() = replace('\u00a0', ' ').replace("\uFEFF", "").replace("\u200B", "")
    private fun List<String>.common() = map { it.common() }

    private fun AreaView.said(vo2: Vo2Rating? = null) = told { told(vo2) }.let { it.figure?.common() to it.line.common() }

    @Test
    fun `every number has a name, a mark, a colour and a unit in both languages`() {
        for (language in listOf("pt-rBR", "en-rUS")) {
            open(language)
            class Row(val kind: NumberKind, val name: String, val value: String, val amount: String, val ink: Color, val icon: Int)
            val rows = told { kinds.map { Row(it, numberName(it), numberText(it, 72.0), amountText(it, 7.0), it.ink(), it.icon) } }
            for ((area, of) in rows.groupBy { it.kind.area }) assertEquals("$language $area", of.size, of.map { it.name }.toSet().size)
            assertTrue(rows.all { it.name.isNotBlank() && it.value.any(Char::isDigit) && it.amount.any(Char::isDigit) && it.ink.alpha == 1f && it.icon != 0 })
            dropScreen()
        }
    }

    @Test
    fun `a number is written as its own page writes it`() {
        open("pt-rBR")
        val wanted = listOf(
            Triple("sleep", 437.0, "7h 17m"), Triple("deep", 88.4, "1h 28m"), Triple("bedtime_off", 35.0, "35 min"), Triple("cpap_use", 401.0, "6h 41m"),
            Triple("bedtime", 1_430.0, "23:50"), Triple("bedtime", 1_450.0, "00:10"), Triple("bedtime", -20.0, "23:40"),
            Triple("until_asleep", 12.0, "12 min"), Triple("moves", 9.0, "9 vezes por hora"), Triple("evening_light", 41.0, "41 lux"),
            Triple("rating", 4.0, "4,0 de 5"), Triple("mood", 3.62, "3,6 de 5"), Triple("sleep_score", 81.6, "82"), Triple("stress", 27.2, "27"),
            Triple("night_low", 47.6, "48 bpm"), Triple("resting_hr", 55.0, "55 bpm"), Triple("hrv", 44.6, "45 ms"), Triple("systolic", 121.4, "121 mmHg"),
            Triple("cpap_events", 2.34, "2,3"), Triple("spo2", 96.0, "96%"), Triple("breathing", 14.5, "14,5 por minuto"), Triple("active", 35.0, "35 min"),
            Triple("standing", 9.0, "9 h"), Triple("effort", 1.0, "1 ponto"), Triple("effort", 12.0, "12 pontos"), Triple("steps", 8_214.0, "8.214"),
            Triple("vo2", 44.4, "44 ml/kg/min"), Triple("protein", 90.0, "90 g"), Triple("water", 1_500.0, "1.500 ml"), Triple("weight", 81.27, "81,3 kg"),
            Triple("symptoms", 3.0, "3 dias"), Triple("alerts", 1.0, "1 dia"),
        )
        assertSame(wanted, told { wanted.map { (key, value) -> numberText(kind(key), value) } })
        assertEquals("another app may tell it to the tenth", "44,4 ml/kg/min", told { numberText(kind("vo2"), 44.4, "com.watch") }.common())
    }

    @Test
    fun `a difference is as round as anybody would say it, and never none`() {
        open("pt-rBR")
        val wanted = listOf(
            Triple("steps", 2_318.0, "2.300"), Triple("steps", -2_351.0, "2.400"), Triple("steps", 20.0, "100"), Triple("distance", 1_240.0, "1,2 km"),
            Triple("weight", 0.04, "0,1 kg"), Triple("weight", -1.27, "1,3 kg"), Triple("body_fat", 1.3, "1,3 ponto percentual"), Triple("body_fat", 2.0, "2 pontos percentuais"),
            Triple("bedtime", 42.0, "42 min"), Triple("bedtime", -75.0, "1h 15m"), Triple("until_asleep", 4.0, "4 min"),
            // The page of the sleep has the same difference, and rounds a half so.
            Triple("sleep", -12.5, "12 min"), Triple("sleep", 12.5, "13 min"),
            Triple("stress", 1.0, "1 ponto"), Triple("stress", -6.4, "6 pontos"), Triple("rating", 0.52, "0,5"), Triple("resting_hr", 0.2, "1 bpm"),
            Triple("water", 320.0, "300 ml"), Triple("active_kcal", 118.0, "120 kcal"), Triple("breathing", 0.74, "0,7 por minuto"),
        )
        assertSame(wanted, told { wanted.map { (key, value) -> amountText(kind(key), value) } })
    }

    private fun assertSame(wanted: List<Triple<String, Double, String>>, said: List<String>) =
        assertEquals(wanted.joinToString("\n") { (key, value, text) -> "$key $value: $text" }, wanted.zip(said.common()).joinToString("\n") { (of, text) -> "${of.first} ${of.second}: $text" })

    /** In one language, what is said of a [change] on the tab, its margin there, and on the page of its area. */
    private fun saying(change: Change): List<String> = told { listOf(changeText(change), marginText(change), changeSentences(change).joinToString(" ")) }.common()

    @Test
    fun `a change says how far the number went and between what that should be, and never whether it is good`() {
        open("pt-rBR")
        assertEquals(
            listOf("Passos: 2.300 a mais", "A diferença deve ser de 900 a 3.700.", "2.300 a mais que nas 4 semanas anteriores. A diferença deve ser de 900 a 3.700."),
            saying(change("steps", 2_318.0, 912.0, 3_724.0)),
        )
        assertEquals(
            "less, from the least to the most",
            listOf("Estresse: 6 pontos a menos", "A diferença deve ser de 2 a 10 pontos.", "6 pontos a menos que nas 4 semanas anteriores. A diferença deve ser de 2 a 10 pontos."),
            saying(change("stress", -6.0, -10.0, -2.0)),
        )
        assertEquals(
            listOf("Início do sono: 42 min mais tarde", "A diferença deve ser de 20 min a 1h 04m.", "42 min mais tarde que nas 4 semanas anteriores. A diferença deve ser de 20 min a 1h 04m."),
            saying(change("bedtime", 42.0, 20.0, 64.0)),
        )
        assertEquals("Início do sono: 42 min mais cedo", saying(change("bedtime", -42.0, -64.0, -20.0)).first())
        assertEquals(
            "a stage of the sleep, beside nights as long",
            listOf("Sono REM: 20 min a mais para o tamanho da noite", "20 min a mais que em noites do mesmo tamanho das 4 semanas anteriores. A diferença deve ser de 8 a 32 min."),
            saying(change("rem", 20.0, 8.0, 32.0, forLength = true)).let { listOf(it[0], it[2]) },
        )
        assertEquals("20 min a menos que em noites do mesmo tamanho das 4 semanas anteriores.", told { changedBy(change("deep", -20.0, -32.0, -8.0, forLength = true)) }.common())
        assertEquals(
            "a weight goes by its own page: over how many days, and beyond what",
            listOf("Peso: 1,6 kg a menos em 26 dias", "Passa de 0,9 kg, o quanto a água do corpo pode mudar sozinha.", "1,6 kg a menos em 26 dias. Passa de 0,9 kg, o quanto a água do corpo pode mudar sozinha."),
            saying(Change(HealthNumbers.WEIGHT, null, Answer.LOWER, Estimate(-1.6, -2.5, -0.7, 26), 0.9)),
        )
        assertEquals(
            listOf(
                "Gordura corporal: 1,5 ponto percentual a mais em 26 dias", "Passa de 1 ponto percentual, o quanto uma balança de casa pode errar.",
                "1,5 ponto percentual a mais em 26 dias. Passa de 1 ponto percentual, o quanto uma balança de casa pode errar.",
            ),
            saying(Change(HealthNumbers.BODY_FAT, null, Answer.HIGHER, Estimate(1.5, 0.5, 2.5, 26), 1.0)),
        )
        assertEquals(
            "one that isn't told says what alone could make it",
            listOf("Uma diferença de até 0,9 kg pode ser só água do corpo.", "Uma diferença de até 1 ponto percentual pode ser só erro da balança."),
            listOf(
                Change(HealthNumbers.WEIGHT, null, Answer.UNKNOWN, Estimate(-0.4, -1.3, 0.5, 26), 0.9), Change(HealthNumbers.BODY_FAT, null, Answer.UNKNOWN, Estimate(0.4, -0.6, 1.4, 26), 1.0),
            ).map { saying(it).last() },
        )
        assertEquals("Sem diferença que dê para notar.", saying(change("steps", 100.0, -200.0, 400.0, Answer.ALIKE)).last())
        assertEquals("Varia demais para saber se mudou.", saying(change("steps", 900.0, -900.0, 2_700.0, Answer.UNKNOWN)).last())
        dropScreen()
        open("en-rUS")
        assertEquals(
            listOf("Steps: up 2,300", "The difference is likely 900 to 3,700.", "2,300 more than in the 4 weeks before. The difference is likely 900 to 3,700."),
            saying(change("steps", 2_318.0, 912.0, 3_724.0)),
        )
        assertEquals("1.5 percentage points more in 26 days.", told { changedBy(Change(HealthNumbers.BODY_FAT, null, Answer.HIGHER, Estimate(1.5, 0.5, 2.5, 26), 1.0)) }.common())
    }

    /** What a recommendation says of itself: its name, what the person has, what is recommended, where that stands and what more there is to know. */
    private fun saying(standing: Standing): List<String?> = told {
        listOf(standingName(standing), standingValue(standing), standing.goal?.let { stringResource(it) }, stringResource(standing.verdict), standingNote(standing))
    }.map { it?.common() }

    @Test
    fun `each recommendation says what the person has, what is recommended and where that stands`() {
        open("pt-rBR")
        fun days(first: Long, last: Long) = told { dateRange(today.minusDays(first), today.minusDays(last)) }.common()
        assertEquals(listOf("Tempo de sono", "7h 21m", "7 horas ou mais", "Dentro do recomendado", null), saying(Standing.Sleep(Estimate(441.0, 430.0, 452.0, 26), Place.MET)))
        assertEquals("Perto do recomendado", saying(Standing.Sleep(Estimate(412.0, 408.0, 416.0, 26), Place.CLOSE))[3])
        assertEquals(
            listOf("Ainda não dá para saber", "O que foi medido ainda não basta para ter certeza."),
            saying(Standing.Sleep(Estimate(412.0, 380.0, 444.0, 9), Place.UNKNOWN)).drop(3),
        )
        assertEquals(
            listOf("Minutos ativos por semana", "96 min", "150 minutos ou mais", "Abaixo do recomendado", "Média de 4 semanas. Um minuto intenso conta como dois."),
            saying(Standing.Activity(96, 4, Place.MISSED)),
        )
        assertEquals(
            "one day and a half is one in Portuguese",
            listOf("Dias de treino de força por semana", "1,5 dia", "2 dias ou mais", "Abaixo do recomendado", "Média de 4 semanas. Treino que você não registrou não entra na conta."),
            saying(Standing.Strength(1.5, 4, Place.MISSED)),
        )
        assertEquals(
            listOf("Pressão em casa", "136/86 mmHg", "Abaixo de 130/80", "Alta", "Média de 24 medidas em 4 dias (${days(7, 1)}). " + string(R.string.bp_high_sub)),
            saying(pressure(Place.MISSED, readings(4, 136.0, 86.0))),
        )
        assertEquals(listOf("Normal", "Média de 24 medidas em 4 dias (${days(7, 1)})."), saying(pressure(Place.MET, readings(4, 118.0, 74.0))).drop(3))
        assertEquals(
            listOf("Ainda não dá para saber", "Média de 12 medidas em 2 dias (${days(7, 1)}). " + string(R.string.bp_so_far_high)),
            saying(pressure(Place.UNKNOWN, readings(2, 136.0, 86.0))).drop(3),
        )
        assertEquals("Média de 12 medidas em 2 dias (${days(7, 1)}). " + string(R.string.bp_so_far_normal), saying(pressure(Place.UNKNOWN, readings(2, 118.0, 74.0))).last())
        assertEquals(string(R.string.bp_only_one), saying(pressure(Place.UNKNOWN, readings(1, 136.0, 86.0).take(1))).last())
        assertEquals("none that counts", listOf(null, "Ainda não dá para saber", string(R.string.bp_none_counts)), saying(pressure(Place.UNKNOWN, readings(1, 136.0, 126.0))).let { listOf(it[1], it[3], it[4]) })
        assertEquals(
            listOf("Noites com 4 horas ou mais de CPAP", "17 de 30", "7 noites em cada 10", "Abaixo do recomendado", "De 2 noites não há registro."),
            saying(Standing.Cpap(17, 30, 2, Place.MISSED)),
        )
        assertEquals(null, saying(Standing.Cpap(26, 30, 0, Place.MET)).last())
        assertEquals("De 1 noite não há registro. O que foi medido ainda não basta para ter certeza.", saying(Standing.Cpap(20, 30, 1, Place.UNKNOWN)).last())
        assertEquals(
            listOf("Frequência em repouso", "104 bpm", null, "Acima do normal", "Num adulto acordado, o normal vai de 50 a 99 bpm. Se continuar assim, procure um médico."),
            saying(Standing.RestingHr(Estimate(104.0, 102.0, 106.0, 26))),
        )
        assertEquals(
            listOf("Oxigênio no sangue", "88%", null, "Abaixo do normal", "Pessoas saudáveis têm cerca de 96% dormindo. Confira com um oxímetro de dedo e, se continuar baixo, procure um médico."),
            saying(Standing.Oxygen(Estimate(88.0, 87.0, 89.0, 26))),
        )
    }

    private fun string(id: Int): String = activity.getString(id).common()

    @Test
    fun `what can't wait says when it was measured, how much it was and what to do now`() {
        open("pt-rBR")
        val at = today.atTime(0, 5).atZone(ZoneId.systemDefault()).toEpochSecond()
        val `when` = told { whenText(at, inside = true) }.common()
        fun saying(urgent: Urgent) = told { listOf(urgentTitle(urgent), urgentSentences(urgent, NightHistory(emptyMap(), emptyList(), emptyMap(), emptyList())).asNote()) }.common()
        assertEquals(listOf(string(R.string.bp_alarm), "Medida de $`when`: 184/96 mmHg. " + string(R.string.bp_alarm_sub)), saying(Urgent.Pressure(at, 184.0, 96.0, null)))
        assertEquals(listOf("Febre", "Medida de $`when`: 38,6 °C. " + string(R.string.ov_fever_sub)), saying(Urgent.Fever(at, 38.6, "com.watch")))
        assertEquals(listOf("Glicose muito baixa", "Medida de $`when`: 51 mg/dL. " + string(R.string.ov_glucose_low_sub)), saying(Urgent.Glucose(at, 51.0, low = true, "com.watch")))
        assertEquals(listOf("Glicose muito alta", "Medida de $`when`: 281 mg/dL. " + string(R.string.ov_glucose_high_sub)), saying(Urgent.Glucose(at, 281.0, low = false, "com.watch")))
        val last = today.toEpochDay()
        val one = Urgent.Night(NightSentinel.Alert(listOf(night(last, 3.4)), last))
        assertEquals(
            "a line for each signal, and none of them ends in a period",
            listOf("Noite fora do normal", "Frequência em repouso: 71 bpm (normal 55)\nRespiração no sono: 18,4 por minuto (normal 14,5)\nVá no seu ritmo hoje"), saying(one),
        )
        assertEquals("2 noites incomuns", saying(Urgent.Night(NightSentinel.Alert(listOf(night(last - 1, 2.4), night(last, 2.6)), last))).first())
    }

    private fun night(day: Long, strain: Double) = NightSentinel.Night(
        day, strain, listOf(NightMetric.RESTING_HR to (71.0 to 55.0), NightMetric.BREATHING to (18.4 to 14.5)).map { (metric, of) -> NightSentinel.Signal(metric, of.first, Estimate(of.second, of.second - 1, of.second + 1, 40), strain) },
    )

    @Test
    fun `the headline names up to three parts that need attention, and says so when none does or it is too soon to tell`() {
        open("pt-rBR")
        fun saying(overview: Overview) = told { headline(overview) }.common()
        val moves = Standing.Activity(96, 4, Place.MISSED)
        val high = pressure(Place.MISSED, readings(4, 136.0, 86.0))
        val cpap = Standing.Cpap(17, 30, 2, Place.MISSED)
        val racing = known("resting_hr", 104.0, 27)
        assertEquals("Movimento pede atenção", saying(joined(standings = listOf(moves))))
        assertEquals("Pressão arterial e movimento pedem atenção", saying(joined(standings = listOf(moves, high))))
        assertEquals("Coração, pressão arterial e movimento pedem atenção", saying(joined(racing, standings = listOf(moves, high))))
        assertEquals("4 áreas pedem atenção", saying(joined(racing, standings = listOf(moves, high, cpap))))

        val at = today.atTime(0, 5).atZone(ZoneId.systemDefault()).toEpochSecond()
        val last = today.toEpochDay()
        assertEquals(
            "what of the area it is, where its name says more than that",
            listOf("Recuperação pede atenção", "Temperatura corporal pede atenção", "Glicose no sangue pede atenção", "Pressão arterial pede atenção", "Movimento, recuperação e temperatura corporal pedem atenção"),
            listOf(
                listOf(Urgent.Night(NightSentinel.Alert(listOf(night(last, 3.4)), last))), listOf(Urgent.Fever(at, 38.6, null)), listOf(Urgent.Glucose(at, 51.0, low = true, null)),
                listOf(Urgent.Pressure(at, 184.0, 96.0, null)),
            ).map { saying(joined(urgent = it)) } +
                saying(joined(standings = listOf(moves), urgent = listOf(Urgent.Night(NightSentinel.Alert(listOf(night(last, 3.4)), last)), Urgent.Fever(at, 38.6, null)))),
        )

        assertEquals("Nada pede atenção", saying(joined(known("resting_hr", 55.0, 20))))
        assertEquals("Ainda são poucos dias para concluir", saying(joined(known("resting_hr", 55.0, 4))))
        dropScreen()
        open("en-rUS")
        assertEquals("Movement needs attention", saying(joined(standings = listOf(moves))))
        assertEquals("Heart, blood pressure, and movement need attention", saying(joined(racing, standings = listOf(moves, high))))
        assertEquals("4 areas need attention", saying(joined(racing, standings = listOf(moves, high, cpap))))
    }

    @Test
    fun `under the headline stands of how many parts something is known, and how many changed`() {
        open("pt-rBR")
        val steps = known("steps", 8_214.0, 26)
        val pulse = known("resting_hr", 55.0, 26)
        val more = change("steps", 2_318.0, 912.0, 3_724.0)
        val further = change("distance", 1_900.0, 700.0, 3_100.0)
        val slower = Change(kind("resting_hr"), null, Answer.LOWER, Estimate(-6.0, -8.0, -4.0, 26), 2.0)
        val same = Change(kind("resting_hr"), null, Answer.ALIKE, Estimate(-1.0, -1.5, 0.5, 26), 2.0)
        assertEquals(
            listOf("2 de 11 áreas com dados", "2 de 11 áreas com dados · 1 mudou", "2 de 11 áreas com dados · 2 mudaram"),
            // Of one part, however many of its numbers changed. One that is as it was didn't.
            listOf(listOf(same), listOf(same, more, further), listOf(slower, more)).map { given -> told { knownParts(joined(steps, pulse, known("distance", 5_900.0, 26), given = given)) }.common() },
        )
        assertEquals("the second change of a part is one of the whole, too", 2, joined(steps, pulse, known("distance", 5_900.0, 26), given = listOf(same, more, further)).changes.count { it.told })
    }

    @Test
    fun `what was compared is counted, with what became of those that aren't told`() {
        open("pt-rBR")
        fun saying(vararg changes: Change) = told { compared(changes.toList()) }.common()
        val more = change("steps", 2_318.0, 912.0, 3_724.0)
        val same = change("stress", 0.2, -0.8, 1.2, Answer.ALIKE)
        val varies = change("active", 9.0, -9.0, 27.0, Answer.UNKNOWN)
        assertEquals("Para comparar, cada período precisa de pelo menos 10 dias.", saying())
        assertEquals("1 número comparado", saying(more))
        assertEquals("4 números comparados · 2 sem diferença que dê para notar · 1 em que os dias variam demais para saber", saying(more, same, varies, same))
        assertEquals("Nenhum número mudou com clareza. 2 números comparados · 1 sem diferença que dê para notar · 1 em que os dias variam demais para saber", saying(same, varies))
    }

    /** What answers at once is never told to be on its way: the note would be gone before anybody had read it. */
    @Test
    fun `that the data are being read is told only where it takes a while`() {
        open("pt-rBR")
        val began = DelayClock.now()
        activity.setContent { OpenMemeBandTheme(reduceMotion = true) { Reading() } }
        assertSees("Lendo seus dados…")
        val waited = (DelayClock.now() - began) / 1_000_000
        assertTrue("told after $waited ms", waited >= 400)
    }

    @Test
    fun `a part says at first sight what matters most of it, with the number that this is about`() {
        open("pt-rBR")
        val yesterday = told { dayName(today.minusDays(1), inside = true) }.common()
        assertEquals("the average of what speaks for it", "14,5 por minuto" to "Respiração no sono: média de 9 noites", area(HealthArea.BREATHING, known("breathing", 14.5, 9)).said())
        assertEquals("55 bpm" to "Frequência em repouso: média de 9 noites", area(HealthArea.HEART, known("resting_hr", 55.0, 9)).said())
        assertEquals("one alone is no average", "55 bpm" to "Frequência em repouso · $yesterday", area(HealthArea.HEART, known("resting_hr", 55.0, 1)).said())
        assertEquals("the last one of what nobody measures every day", "81,3 kg" to "Peso · $yesterday", area(HealthArea.BODY, known("weight", 81.3, 1)).said())
        assertEquals("44 ml/kg/min" to "VO₂ máximo · $yesterday", area(HealthArea.FITNESS, known("vo2", 44.0, 1)).said())
        assertEquals("44 ml/kg/min" to "VO₂ máximo: bom para sua idade", area(HealthArea.FITNESS, known("vo2", 44.0, 1)).said(Vo2Rating.GOOD))
        assertEquals("only days that had one", "3 dias" to "Sintomas: dias em 4 semanas", area(HealthArea.MIND, known("symptoms", 2.0, 3)).said())

        val steps = known("steps", 8_214.0, 26)
        val more = Change(kind("steps"), null, Answer.HIGHER, Estimate(2_318.0, 912.0, 3_724.0, 26), 1_000.0)
        assertEquals("what changed, with the number that it changed to", "8.214" to "Passos: 2.300 a mais", area(HealthArea.MOVEMENT, steps, given = listOf(more)).said())
        assertEquals(
            "a recommendation before a change", "96 min" to "Minutos ativos por semana; recomendado: 150 ou mais",
            area(HealthArea.MOVEMENT, steps, given = listOf(more), standings = listOf(Standing.Activity(96, 4, Place.MISSED))).said(),
        )
        assertEquals(
            "one that decides nothing leaves the word to the number", "8.214" to "Passos: média de 26 dias",
            area(HealthArea.MOVEMENT, steps, standings = listOf(Standing.Strength(1.0, 4, Place.MISSED), Standing.Activity(140, 2, Place.UNKNOWN))).said(),
        )
        val at = today.atTime(0, 5).atZone(ZoneId.systemDefault()).toEpochSecond()
        assertEquals(
            "38,6 °C" to "Temperatura corporal · " + told { whenText(at, inside = true) }.common(),
            area(HealthArea.METABOLISM, known("glucose", 92.0, 20), urgent = listOf(Urgent.Fever(at, 38.6, null))).said(),
        )

        assertEquals("136/86 mmHg" to "Média em casa; alta a partir de 130/80", area(HealthArea.PRESSURE, standings = listOf(pressure(Place.MISSED, readings(4, 136.0, 86.0)))).said())
        assertEquals("118/74 mmHg" to "Média em casa; o normal é abaixo de 130/80", area(HealthArea.PRESSURE, standings = listOf(pressure(Place.MET, readings(4, 118.0, 74.0)))).said())
        assertEquals("136/86 mmHg" to "Média em casa; faltam medidas para concluir", area(HealthArea.PRESSURE, standings = listOf(pressure(Place.UNKNOWN, readings(1, 136.0, 86.0)))).said())
        assertEquals("136/86 mmHg" to "Só uma medida em casa; faltam outras para concluir", area(HealthArea.PRESSURE, standings = listOf(pressure(Place.UNKNOWN, readings(1, 136.0, 86.0).take(1)))).said())
        assertEquals("17 de 30" to "Noites com 4 horas de CPAP; uso regular: 7 em cada 10", area(HealthArea.BREATHING, standings = listOf(Standing.Cpap(17, 30, 2, Place.MISSED))).said())
        assertEquals("7h 21m" to "Média por noite; recomendado: 7 horas ou mais", area(HealthArea.SLEEP, known("sleep", 441.0, 26)).said())
        assertEquals("104 bpm" to "Frequência em repouso; até 99 bpm é normal", area(HealthArea.HEART, known("resting_hr", 104.0, 27)).said())
        assertEquals("88%" to "Oxigênio no sangue; pessoas saudáveis têm cerca de 96% dormindo", area(HealthArea.BREATHING, known("spo2", 88.0, 27)).said())
    }

    @Test
    fun `a part with nothing of these weeks tells the last there is, or that nothing is there`() {
        open("pt-rBR")
        val long = told { dayName(today.minusDays(75), inside = true) }.common()
        assertEquals("700 ml" to "Água · $long", area(HealthArea.FOOD, known("water", 700.0, 1, "com.watch", before = 75)).said())
        assertEquals("a day that isn't over is called so", "1.240" to "Passos: hoje até agora", area(HealthArea.MOVEMENT, known("steps", 1_240.0, 1, before = 0)).said())
        assertEquals(null to "Só alguns dias por enquanto", area(HealthArea.MOVEMENT).said())
    }

    @Test
    fun `a list has one and, and it is that of its last name where that has one`() {
        open("pt-rBR")
        assertEquals(listOf("", "sono", "sono e coração", "sono, coração e pressão", "humor, meditação e respiração", "meditação e respiração"), told {
            listOf(emptyList(), listOf("sono"), listOf("sono", "coração"), listOf("sono", "coração", "pressão"), listOf("humor", "meditação e respiração"), listOf("meditação e respiração")).map { listed(it) }
        }.common())
        dropScreen()
        open("en-rUS")
        assertEquals(listOf("sleep and heart", "sleep, heart, and pressure", "mood, meditation and breathing"), told {
            listOf(listOf("sleep", "heart"), listOf("sleep", "heart", "pressure"), listOf("mood", "meditation and breathing")).map { listed(it) }
        }.common())
    }

    @Test
    fun `a count to the tenth is one or several as the language has it`() {
        open("pt-rBR")
        val counts = listOf(0.0, 0.5, 1.0, 1.5, 1.96, 2.0, 2.3)
        assertEquals(listOf("0 dias", "0,5 dia", "1 dia", "1,5 dia", "2 dias", "2 dias", "2,3 dias"), told { counts.map { countedInTenths(R.plurals.ov_u_days, it) } }.common())
        dropScreen()
        open("en-rUS")
        assertEquals(listOf("0 days", "0.5 days", "1 day", "1.5 days", "2 days", "2 days", "2.3 days"), told { counts.map { countedInTenths(R.plurals.ov_u_days, it) } }.common())
    }

    /** What stands under the figure of a number: who measured it and what the figure is of. */
    @Test
    fun `each figure says who measured it, and of how many days or of when it is`() {
        open("pt-rBR")
        fun of(area: HealthArea, known: Known, period: HomePressure.Period? = null) = area(area, known).numbers.single().let { told { it.origin(period) } }.common()
        val yesterday = told { dayName(today.minusDays(1), inside = true) }.common()
        assertEquals("Pulseira · média de 26 noites", of(HealthArea.SLEEP, known("sleep", 441.0, 26)))
        assertEquals("one alone is no average", "Pulseira · $yesterday", of(HealthArea.MOVEMENT, known("steps", 8_000.0, 1)))
        assertEquals("CPAP ResMed · média de 20 noites", of(HealthArea.BREATHING, known("cpap_use", 300.0, 20)))
        assertEquals("Do seu diário · últimas 4 semanas", of(HealthArea.MIND, known("symptoms", 1.0, 2)))
        assertEquals("Do seu diário · média de 5 noites", of(HealthArea.MIND, known("energy", 4.0, 5)))
        assertEquals("Deste app · média de 5 dias", of(HealthArea.MIND, known("mindfulness", 4.0, 5)))
        assertEquals("a weight that was typed", "Do seu perfil · $yesterday", of(HealthArea.BODY, known("weight", 81.3, 1)))
        assertEquals("Do seu perfil · $yesterday", of(HealthArea.BODY, known("height", 178.0, 1)))
        assertEquals("one of the scale", told { otherAppName("omron:scale") }.common() + " · $yesterday", of(HealthArea.BODY, known("weight", 81.3, 1, app = "omron:scale")))
        assertEquals("com.watch · média de 12 dias", of(HealthArea.MOVEMENT, known("steps", 8_000.0, 12, "com.watch")))
        val readings = readings(4, 118.0, 74.0)
        val omron = told { otherAppName("omron:monitor") }.common()
        assertEquals("$omron · média de 24 medidas em 4 dias", of(HealthArea.PRESSURE, known("systolic", 118.0, 4, app = "omron:monitor"), HomePressure.period(readings, today.minusDays(1))))
        assertEquals("$omron · $yesterday", of(HealthArea.PRESSURE, known("systolic", 118.0, 4, app = "omron:monitor"), HomePressure.period(readings.take(1), today.minusDays(1))))
        assertEquals("Pulseira: hoje até agora", told { known("steps", 1_240.0, 1, before = 0).origin() }.common())
        assertEquals("com.watch · " + told { dayName(today.minusDays(75), inside = true) }.common(), told { known("water", 700.0, 1, "com.watch", before = 75).origin() }.common())
    }

    @Test
    fun `a last value is put down to who gave it, and not to whoever gave the days before it`() {
        open("pt-rBR")
        fun said(app: String?) = told {
            val known = Known(HealthNumbers.WEIGHT, "com.gym", emptyList(), Newest(0, today.minusDays(5).toEpochDay(), 80.0, app))
            known.origin() to sourceName(known.kind, app, app)
        }
        for (app in listOf(null, "com.other", "com.gym")) {
            val (under, name) = said(app)
            assertTrue("$app: $under", under.common().startsWith("${name.common()} ·"))
        }
    }

    /** "Band · mon, Dec 21": only the first word of a phrase of ours goes without its capital, and never the name of a day. */
    @Test
    fun `in English the day under a figure keeps its capital`() {
        open("en-rUS")
        fun of(area: HealthArea, known: Known) = area(area, known).numbers.single().let { told { it.origin() } }.common()
        val day = told { dayName(today.minusDays(5), inside = true) }.common()
        assertTrue(day, day.first().isUpperCase())
        assertEquals("From your profile · $day", of(HealthArea.BODY, known("weight", 81.3, 1, before = 5)))
        assertEquals("Band · average of 26 nights", of(HealthArea.SLEEP, known("sleep", 441.0, 26)))
        assertEquals("From your diary · last 4 weeks", of(HealthArea.MIND, known("symptoms", 1.0, 2)))
    }

    @Test
    fun `one day of a number is told by itself, and the dashed line by what it is`() {
        open("pt-rBR")
        assertEquals(
            listOf("7h 21m", "2 sintomas", "1 sintoma", "3 avisos", "1h 30m"),
            told { listOf("sleep" to 441.0, "symptoms" to 2.0, "symptoms" to 1.0, "alerts" to 3.0, "planned" to 90.0).map { (key, value) -> ofDay(kind(key), value, null) } }.common(),
        )
        assertEquals(
            listOf("Linha tracejada: 7 horas, o mínimo recomendado", "Linha tracejada: 4 horas, o mínimo recomendado", "Linha tracejada: 90%, onde o app avisa", "Linha tracejada: 130 mmHg, onde acaba o normal"),
            told { listOf("sleep" to 420.0, "cpap_use" to 240.0, "spo2" to 90.0, "systolic" to 130.0).map { (key, limit) -> limitText(kind(key), limit) } }.common(),
        )
    }
}
