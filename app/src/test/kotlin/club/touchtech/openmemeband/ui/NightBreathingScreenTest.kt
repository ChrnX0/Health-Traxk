package club.touchtech.openmemeband.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.health.HealthIngest
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepAdjustmentsStore
import club.touchtech.openmemeband.health.nightFile
import club.touchtech.openmemeband.health.putBreaths
import club.touchtech.openmemeband.health.putHrv
import club.touchtech.openmemeband.health.putOldBreathing
import club.touchtech.openmemeband.health.putRaw
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** How fast one breathed over the night, on the Sleep page. */
class NightBreathingScreenTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val day = LocalDate.now().minusDays(1)
    private val asleep = bed(day)
    private val up = asleep + 8 * 3_600
    private val store get() = app.features.health.store

    private fun bed(date: LocalDate) = date.minusDays(1).atTime(23, 0).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    /**
     * The band's own file of a night from 23:00 to 7:00. The wrist moves at 0:00, at half a minute past it, at 2:00, at 5:00 and at 6:50: four
     * long stretches still, and a short one with an odd number in it.
     */
    private fun night(moves: List<Int> = listOf(3_600, 3_630, 10_800, 21_600, 28_200)) {
        val file = nightFile(asleep, minutes = 480, moves = moves) { still ->
            when (still.first - asleep) {
                0L, 21_602L -> 14
                3_602L -> 22
                3_632L -> 12
                else -> 16
            }
        }
        store.putRaw(file)
        HealthIngest(store).ingest(file)
    }

    private fun sleep(from: Long) =
        store.putSleep(HealthStore.Sleep(from, from + 8 * 3_600, offset(from), 0, 480, 0, 0, null, null, null, false), emptyList(), "file$from")

    /** As wide as a Galaxy S25+, which is narrower than most. */
    private fun show(fontScale: Float = 1f, language: String = "pt-rBR") {
        open(language, height = 9000, fontScale = fontScale, width = 384)
        go(Route.Sleep(day))
        tap(if (language == "pt-rBR") "Leituras da noite" else "The night's readings")
    }

    /** Most cards of the page have one of these: this opens the one of the breathing. */
    private fun explain(title: String = "Respiração no sono", label: String = "Como é calculado") {
        assertSees(title)
        nodes().dropWhile { words(it) != title }.first { label in words(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
            .config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
    }

    private val chart = "Respirações por minuto em cada trecho parado"

    /** What the chart says when it is touched [part] of the way across. */
    private fun touched(part: Float): String? {
        assertSees(chart)
        fun plot() = nodes().last { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty().isNotEmpty() && it.children.any { inside -> words(inside) == chart } }
        val at = plot().boundsInRoot
        val view = plot().root as View
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val now = SystemClock.uptimeMillis()
            MotionEvent.obtain(now, now, action, at.left + at.width * part, at.center.y, 0).let {
                view.dispatchTouchEvent(it)
                it.recycle()
            }
        }
        settle(240)
        return plot().config.getOrNull(SemanticsProperties.StateDescription)?.replace('\u00a0', ' ')
    }

    @Test
    fun `every long stretch still has its breaths, and a short one doesn't count`() {
        night()
        show()
        assertSees("Respiração no sono")
        assertSees("14,3 por minuto")
        assertSees("De 12 no trecho mais lento a 16 no mais rápido.")
        assertEquals("the number above and the card", 2, texts().count { it == "Bem medido: 97% coberto" })
        assertEquals(
            listOf("14 por minuto · 23:00 – 00:00 · 1h 00m", "12 por minuto · 00:00 – 02:00 · 2h 00m", "16 por minuto · 02:00 – 05:00 · 3h 00m", "14 por minuto · 05:00 – 06:50 · 1h 50m"),
            tips(chart),
        )
        assertSees("Seu normal aparece depois de 14 noites medidas.")
        explain()
        assertSees("A pulseira conta a respiração enquanto o braço está parado")
        assertSees("O selo diz quanto do sono esses trechos cobrem.")
        assertSees("Este número ainda não foi conferido com outro aparelho.")
        assertFalse("nothing to call usual yet", sees("Seu normal é onde caem"))
    }

    @Test
    fun `a finger picks the stretch under it, though another has its middle nearer`() {
        night()
        show()
        // At 2:10, with the stretch from 0:00 to 2:00 the shorter of the two. Then at 6:58, after the last one.
        assertEquals("16 por minuto · 02:00 – 05:00 · 3h 00m", touched(11_400f / 28_800))
        assertEquals("14 por minuto · 05:00 – 06:50 · 1h 50m", touched(28_680f / 28_800))
    }

    @Test
    fun `a night with the same breath throughout has no slowest and no fastest`() {
        val file = nightFile(asleep, minutes = 480, moves = listOf(10_800, 28_200))
        store.putRaw(file)
        HealthIngest(store).ingest(file)
        show()
        assertSees("14,0 por minuto")
        assertEquals(2, tips(chart).size)
        assertFalse(sees("no trecho mais lento"))
    }

    @Test
    fun `it stands beside what is usual`() {
        for (i in 1..15) bed(day.minusDays(i.toLong())).let { sleep(it); store.putBreaths(it, it + 8 * 3_600, offset(it), 14 + i % 5 * 0.2) }
        night()
        // Another number of the night, with no usual yet.
        store.putHrv(HealthStore.Hrv(asleep, up, offset(asleep), 41.0, 90, 90), "hrv")
        show()
        assertSees("No seu normal dos últimos 60 dias, de 13,8 a 15,0.")
        assertFalse(sees("Seu normal aparece depois"))
        explain()
        assertSees("Seu normal é onde caem cerca de nove em cada dez noites suas dos últimos 60 dias.")
    }

    @Test
    fun `a night out of the usual says on which side`() {
        for (i in 2..16) bed(day.minusDays(i.toLong())).let { sleep(it); store.putBreaths(it, it + 8 * 3_600, offset(it), 12 + i % 5 * 0.2) }
        bed(day.minusDays(1)).let { sleep(it); store.putBreaths(it, it + 8 * 3_600, offset(it), 9.6) }
        night()
        show()
        assertSees("Acima do seu normal dos últimos 60 dias")
        go(Route.Sleep(day.minusDays(1)))
        tap("Leituras da noite")
        assertSees("Abaixo do seu normal dos últimos 60 dias")
    }

    @Test
    fun `what the band didn't measure stays empty`() {
        night(listOf(3_600, 3_630, 10_800, 21_600))
        show()
        assertSees("Medido em parte: 74% coberto")
        assertEquals("16 por minuto · 02:00 – 05:00 · 3h 00m", tips(chart).last())
    }

    @Test
    fun `only the stretches of the night as the user corrected it are drawn`() {
        night()
        SleepAdjustmentsStore.save(store.context, asleep, up, asleep + 3_700, asleep + 6 * 3_600)
        show()
        assertEquals(listOf("12 por minuto · 00:00 – 02:00 · 2h 00m", "16 por minuto · 02:00 – 05:00 · 3h 00m"), tips(chart))
    }

    @Test
    fun `a night too restless to count breaths in says nothing`() {
        night((40..28_760 step 40).toList())
        show()
        assertSees("Na cama das 23:00 às 07:00")
        assertFalse(sees("Respiração no sono"))
    }

    @Test
    fun `without the band's file the night keeps its number and its seal`() {
        sleep(asleep)
        store.putBreaths(asleep, up, offset(asleep), 14.2)
        show()
        assertSees("14,2 por minuto")
        assertSees("Bem medido: 100% coberto")
        assertFalse(sees(chart))
    }

    @Test
    fun `a night that couldn't be measured again says so and has no seal`() {
        sleep(asleep)
        store.putOldBreathing(asleep, up, 15.6, "gone")
        show()
        assertSees("15,6 por minuto")
        assertSees("Não deu para refazer esta noite pelo arquivo da pulseira.")
        assertFalse(sees("coberto"))
        assertFalse("its extremes were of a few seconds each", sees("no trecho mais lento"))
        assertFalse("no night will be measured that way again", sees("Seu normal aparece depois"))
        assertFalse(sees(chart))
        explain()
        assertSees("não serve para diagnóstico")
        assertFalse(sees("Aqui valem os de 1 minuto ou mais"))
        assertFalse(sees("O selo diz"))
    }

    private fun look(fontScale: Float = 1f, language: String = "pt-rBR") {
        for (i in 1..15) bed(day.minusDays(i.toLong())).let { sleep(it); store.putBreaths(it, it + 8 * 3_600, offset(it), 14 + i % 5 * 0.2) }
        night()
        show(fontScale, language)
        if (language == "pt-rBR") explain() else explain("Breathing during sleep", "How this is worked out")
        assertSees(if (language == "pt-rBR") "ainda não foi conferido com outro aparelho" else "hasn’t been checked against another device")
        assertEquals(emptyList<String>(), cutTexts())
        assertEquals(emptyList<String>(), brokenWords())
        assertEquals(emptyList<String>(), unnamed())
    }

    @Test
    fun `nothing is cut at the usual size`() = look()

    @Test
    fun `nothing is cut with the largest text of Android`() = look(2f)

    @Test
    fun `nothing is cut in English`() = look(1.3f, "en-rUS")
}
