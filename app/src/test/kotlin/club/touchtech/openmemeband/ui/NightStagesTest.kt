package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Each stage of a night against what is usual in one as long, on the Sleep page and in what Hoje says stood out. */
class NightStagesTest : InTheMorning() {
    /** The night that ended at seven, [back] days ago, with these minutes of each stage. */
    private fun slept(back: Long, asleep: Int = 420, deep: Int = 75, rem: Int = 100, awake: Int? = 25, oxygen: Int? = 96, nap: Boolean = false) {
        val light = asleep - deep - rem
        val end = at("07:00", back)
        var from = end - (asleep + (awake ?: 0)) * 60L
        val stages = listOf(SleepStage.LIGHT to light, SleepStage.DEEP to deep, SleepStage.AWAKE to (awake ?: 0), SleepStage.REM to rem).filter { it.second > 0 }
            .map { (stage, minutes) -> HealthStore.Stage(from, from + minutes * 60L, stage).also { from = it.end } }
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds
        store.putSleep(HealthStore.Sleep(stages.first().start, end, offset, deep, light, rem, awake, null, 55, oxygen, nap), stages, "night$back")
    }

    private fun resting(back: Long, bpm: Int) =
        store.putSummary(DailySummary(at("00:00", back), ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds, restingHr = bpm), Instant.now().epochSecond)

    /** Nights of 6 to 8 hours with more REM the longer they are, and none quite like the one before. */
    private fun nights(back: LongRange = 1L..42L, oxygen: Int? = 96) = back.forEach { n ->
        val asleep = 360 + (n * 37 % 121).toInt()
        slept(n, asleep, deep = 63 + (n % 5 * 6).toInt(), rem = (asleep - 120) / 3 + (n % 7 * 5).toInt() - 15, awake = 20 + (n % 6 * 3).toInt(), oxygen)
    }

    private fun page() {
        open(height = 9000)
        go(Route.Sleep())
    }

    /** What the tile of [stage] says under its name. */
    private fun tile(stage: String): List<String> {
        fun found() = texts().let { all ->
            all.indices.filter { all[it] == stage }.map { all.subList(it + 1, minOf(it + 4, all.size)) }
                .firstOrNull { after -> after.any { SHARE in it } }?.let { after -> after.take(after.indexOfFirst { SHARE in it } + 1) }
        }
        await { found() != null }
        return found() ?: throw AssertionError("no tile of $stage: ${texts().distinct().take(120)}")
    }

    private fun assertTile(stage: String, vararg says: String) {
        await { tile(stage) == says.toList() }
        assertEquals(stage, says.toList(), tile(stage))
    }

    @Test
    fun `each stage stands beside what is usual in a night as long`() {
        nights()
        slept(0)
        page()
        assertTile("Profundo", "1h 15m", "No seu normal: 59 min a 1h 31m", "17% da noite")
        assertTile("Leve", "4h 05m", "No seu normal: 3h 43m a 4h 28m", "55% da noite")
        assertTile("REM", "1h 40m", "No seu normal: 1h 19m a 2h 00m", "22% da noite")
        assertTile("Acordado", "25 min", "No seu normal: 17 min a 37 min", "6% da noite")
        assertSees("Os outros números da noite ficaram no seu normal.")
        assertFalse(sees("O que destoou"))
        explain(ONE_AS_LONG)
        assertSees("Uma noite curta tem menos REM")
    }

    @Test
    fun `a short night isn't told as one with too little REM`() {
        nights()
        slept(0, asleep = 300, rem = 60)
        page()
        assertTile("REM", "1h 00m", "No seu normal: 34 min a 1h 20m", "18% da noite")
        assertSees("Os outros números da noite ficaram no seu normal.")
    }

    @Test
    fun `a stage out of its usual is told first on the page of the night and on Hoje`() {
        nights()
        slept(0, rem = 40)
        page()
        assertTile("REM", "40 min", "Abaixo do seu normal: 1h 19m a 2h 00m", "9% da noite")
        assertTile("Leve", "5h 05m", "Acima do seu normal: 3h 43m a 4h 28m", "68% da noite")
        assertNotEquals("the stages out, in the colour that says so", colour("No seu normal: 17 min a 37 min"), colour("Abaixo do seu normal: 1h 19m a 2h 00m"))
        assertSees("O que destoou: Sono REM abaixo do seu normal, 40 min.")
        assertFalse("it only fills the place of the REM", sees("Sono leve"))
        assertFalse(sees("Os outros números da noite"))
        back()
        assertSees("O que destoou: Sono REM abaixo do seu normal, 40 min.")
        assertFalse(sees("Os outros números da noite"))
    }

    @Test
    fun `just past the edge is told by the number itself, and isn't what stood out`() {
        nights()
        for (back in 3L..42L) resting(back, 50 + (back % 11).toInt())
        resting(2, 55)
        resting(1, 62)
        resting(0, 55)
        slept(0, deep = 56)
        page()
        assertTile("Profundo", "56 min", "Abaixo do seu normal: 59 min a 1h 31m", "13% da noite")
        assertSees(NEAR)
        assertFalse(sees("O que destoou"))
        back()
        assertSees(NEAR)
        tap("Dia anterior")
        assertSees("Acima do seu normal")
        assertSees(NEAR)
        assertFalse(sees("O que destoou"))
        tap("Dia anterior")
        assertSees("Os outros números da noite ficaram no seu normal.")
        resting(2, 66)
        store.notifyChanged()
        assertSees("O que destoou: Coração em repouso acima do seu normal, 66 bpm.")
        assertGone(NEAR)
    }

    @Test
    fun `each stage is told by its name when it is what stood out, also with nothing known of the body`() {
        nights(oxygen = null)
        slept(2, deep = 20, oxygen = null)
        slept(1, deep = 60, rem = 80, oxygen = null)
        slept(0, awake = 95, oxygen = null)
        open()
        assertSees("O que destoou: Tempo acordado acima do seu normal, 1h 35m.")
        tap("Dia anterior")
        assertSees("O que destoou: Sono leve acima do seu normal, 4h 40m.")
        tap("Dia anterior")
        assertSees("O que destoou: Sono profundo abaixo do seu normal, 20 min.")
    }

    @Test
    fun `what the band measured of the body goes before the stages, which it works out, and the furthest first`() {
        nights()
        for (back in 1L..42L) resting(back, 50 + (back % 11).toInt())
        resting(0, 70)
        slept(0, rem = 40, oxygen = 88)
        page()
        assertSees("O que destoou: Sono REM")
        assertEquals(
            listOf(
                "O que destoou: Oxigênio dormindo abaixo do seu normal, 88%.",
                "O que destoou: Coração em repouso acima do seu normal, 70 bpm.",
                "O que destoou: Sono REM abaixo do seu normal, 40 min.",
            ),
            texts().filter { it.startsWith("O que destoou") }.distinct(),
        )
        back()
        assertSees("O que destoou: Oxigênio dormindo abaixo do seu normal, 88%.")
        assertEquals("only the first of them on Hoje", 1, texts().filter { "O que destoou" in it }.distinct().size)
    }

    @Test
    fun `until enough nights are known the stages say when their usual comes`() {
        nights(1L..6L)
        slept(0, rem = 10)
        page()
        assertTile("REM", "10 min", "2% da noite")
        assertSees("Seu normal aparece depois de 7 noites medidas.")
        settle(600)
        assertFalse(sees(ONE_AS_LONG))
        assertFalse("nothing is known of what is usual", sees("Os outros números da noite") || sees("O que destoou"))
        slept(7)
        store.notifyChanged()
        assertSees(ONE_AS_LONG)
        assertSees("O que destoou: Sono REM abaixo do seu normal, 10 min.")
        assertGone("Seu normal aparece depois de")
        assertTrue(tile("REM").toString(), tile("REM")[1].startsWith("Abaixo do seu normal: "))
    }

    @Test
    fun `the nights of an illness are usual until they are marked`() {
        nights(8L..42L)
        slept(0)
        page()
        val usual = tile("REM")
        assertTrue("$usual", usual[1].startsWith("No seu normal: "))
        for (back in 1L..7) slept(back, rem = 5)
        store.notifyChanged()
        assertTrue("seven nights with hardly any REM count", await { tile("REM") != usual })
        for (back in 1L..7) SleepDiaryStore.save(app, LocalDate.now().toEpochDay() - back, SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        assertTile("REM", *usual.toTypedArray())
    }

    @Test
    fun `what a night doesn't tell isn't held against anything`() {
        nights()
        slept(0, awake = null)
        page()
        assertTile("REM", "1h 40m", "No seu normal: 1h 19m a 2h 00m", "24% da noite")
        assertTile("Acordado", "0 min", "0% da noite")
    }

    @Test
    fun `a nap isn't held against the nights`() {
        nights()
        slept(0, asleep = 60, deep = 10, rem = 0, awake = 5, nap = true)
        page()
        assertTile("REM", "0 min", "0% da noite")
        assertFalse(sees(ONE_AS_LONG))
        assertFalse(sees("Seu normal aparece depois de"))
    }

    private companion object {
        const val SHARE = "% da noite"
        const val NEAR = "Os outros números da noite ficaram perto do seu normal."
        const val ONE_AS_LONG = "O seu normal aqui é o de noites do tamanho desta."
    }
}
