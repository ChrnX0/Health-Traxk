package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.HealthIngest
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepAdjustmentsStore
import club.touchtech.openmemeband.health.breathing
import club.touchtech.openmemeband.health.breathingQuality
import club.touchtech.openmemeband.health.breathingStretches
import club.touchtech.openmemeband.health.nightFile
import club.touchtech.openmemeband.health.putBreathing
import club.touchtech.openmemeband.health.putBreaths
import club.touchtech.openmemeband.health.putHrv
import club.touchtech.openmemeband.health.putRaw
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.BreathingStretch
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How fast one breathed over the night, on the Sleep page. The beats made up for a night change with its date, so the page is held against the store. */
class NightBreathingScreenTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val day = LocalDate.now().minusDays(1)
    private val asleep = bed(day)
    private val up = asleep + 8 * 3_600
    private val store get() = app.features.health.store

    private fun bed(date: LocalDate) = date.minusDays(1).atTime(23, 0).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    /** The band's own file of a night from 23:00 to 7:00, of someone who [breaths] times a minute at each second of it: 13 until 3:00 and 16 from then on. */
    private fun night(breaths: (Long) -> Double = { if (it < asleep + 14_400) 13.0 else 16.0 }) {
        val file = nightFile(asleep, minutes = 480, moves = listOf(10_800), breaths = breaths)
        store.putRaw(file)
        HealthIngest(store).ingest(file)
    }

    private fun kept(): HealthStore.Breathing = store.breathing(asleep, up).single()

    private fun sleep(from: Long) =
        store.putSleep(HealthStore.Sleep(from, from + 8 * 3_600, offset(from), 0, 480, 0, 0, null, null, null, false), emptyList(), "file$from")

    /** Fifteen nights before the last [skipped], breathing [slowest] times a minute or a little more. */
    private fun nightsBefore(slowest: Double, skipped: Int = 0) = (1 + skipped..15 + skipped).forEach { i ->
        bed(day.minusDays(i.toLong())).let { sleep(it); store.putBreaths(it, it + 8 * 3_600, offset(it), slowest + i % 5 * 0.2) }
    }

    /** As wide as a Galaxy S25+, which is narrower than most. */
    private fun show(fontScale: Float = 1f, language: String = "pt-rBR") {
        open(language, height = 9000, fontScale = fontScale, width = 384)
        go(Route.Sleep(day))
        tap(if (language == "pt-rBR") "Leituras da noite" else "The night's readings")
    }

    private val title = "Respiração no sono"
    private val chart = "Respirações por minuto em cada trecho de 5 minutos"

    private fun comma(rate: Double) = String.format(Locale.forLanguageTag("pt-BR"), "%.1f", rate)
    private fun hour(at: Long) = DateTimeFormatter.ofPattern("HH:mm").withZone(zone).format(Instant.ofEpochSecond(at))

    /** What the chart says of [stretch] under a finger. */
    private fun tip(stretch: BreathingStretch) = "${comma(stretch.rate)} por minuto · ${hour(stretch.start)} – ${hour(stretch.end)} · 5 min"

    @Test
    fun `the night has its number, where most of it was, and each stretch that shows the breathing`() {
        night()
        val kept = kept()
        assertEquals(13.0, kept.low, 0.3)
        assertEquals(16.0, kept.high, 0.3)
        show()
        assertSees(title)
        assertSees("${comma(kept.rate)} por minuto")
        assertSees("Na maior parte da noite, de ${comma(kept.low)} a ${comma(kept.high)}.")
        assertSees("Bem medido: ${kept.used * 100 / kept.windows}% coberto")
        assertEquals(store.breathingStretches(kept).map(::tip), tips(chart))
        assertSees("Seu normal aparece depois de 7 noites medidas.")
        explain(title)
        assertSees("Quando você puxa o ar, o coração acelera um pouco; quando solta, desacelera.")
        assertSees("O selo diz quanto do sono os outros cobrem.")
        assertSees("Com a sua pulseira isso ainda não foi conferido.")
        assertFalse("nothing to call usual yet", sees("Seu normal é onde caem"))
    }

    @Test
    fun `a finger where nothing was clear picks the nearest stretch`() {
        night { if (it in asleep + 7_200 until asleep + 14_400) 0.0 else 14.0 }
        val (before, after) = store.breathingStretches(kept()).zipWithNext().maxBy { (one, next) -> next.start - one.end }
        val hole = after.start - before.end
        assertTrue("$before $after", hole >= 1_200)
        show()
        fun under(at: Long) = touched(chart, (at - asleep) / 28_800f)
        assertEquals(tip(before), under(before.end + hole / 4))
        assertEquals(tip(after), under(after.start - hole / 4))
    }

    @Test
    fun `a night at one pace throughout has no range`() {
        sleep(asleep)
        store.putBreathing(HealthStore.Breathing(asleep, up, offset(asleep), 14.0, 14.0, 14.0, windows = 96, used = 90), "file$asleep")
        show()
        assertSees("14,0 por minuto")
        assertFalse(sees("Na maior parte da noite"))
    }

    @Test
    fun `it stands beside what is usual`() {
        nightsBefore(14.0)
        sleep(asleep)
        store.putBreaths(asleep, up, offset(asleep), 14.2)
        // Another number of the night, with no usual yet.
        store.putHrv(HealthStore.Hrv(asleep, up, offset(asleep), 41.0, 90, 90), "hrv")
        show()
        assertSees("No seu normal das últimas 6 semanas, de 13,7 a 15,1.")
        assertFalse(sees("Seu normal aparece depois"))
        explain(title)
        assertSees("Seu normal é onde caem cerca de nove em cada dez noites suas das últimas 6 semanas, sem as que você marcou como atípicas.")
    }

    @Test
    fun `a night out of the usual says on which side`() {
        nightsBefore(12.0, skipped = 1)
        for ((date, rate) in listOf(day.minusDays(1) to 9.6, day to 14.3)) bed(date).let { sleep(it); store.putBreaths(it, it + 8 * 3_600, offset(it), rate) }
        show()
        assertSees("Acima do seu normal das últimas 6 semanas, de 11,7 a 13,0.")
        go(Route.Sleep(day.minusDays(1)))
        tap("Leituras da noite")
        assertSees("Abaixo do seu normal das últimas 6 semanas, de 11,7 a 13,1.")
    }

    @Test
    fun `a night that shows the breathing only in part says how much of it`() {
        night { if (it in asleep + 7_200 until asleep + 18_000) 0.0 else 14.0 }
        val quality = breathingQuality(kept())
        assertEquals("$quality", MetricQuality.Grade.FAIR, quality.grade)
        show()
        // The night's variability, from the same beats, is measured in full.
        assertEquals("the number above and the card", 2, parts().count { words(it) == "Medido em parte: ${quality.coveragePercent}% coberto" })
    }

    @Test
    fun `only the stretches of the night as the user corrected it are drawn`() {
        night()
        val stretches = store.breathingStretches(kept())
        SleepAdjustmentsStore.save(store.context, asleep, up, asleep + 3_600, asleep + 6 * 3_600)
        show()
        val drawn = tips(chart)
        assertEquals(stretches.filter { it.start >= asleep + 3_600 && it.end <= asleep + 6 * 3_600 }.map(::tip), drawn)
        assertTrue("$drawn", drawn.size in 40..60)
    }

    @Test
    fun `a night whose beats don't tell the breathing says nothing of it`() {
        night { 0.0 }
        show()
        assertSees("Na cama das 23:00 às 07:00")
        assertFalse(sees(title))
    }

    @Test
    fun `without the band's file the night keeps its number and its seal`() {
        sleep(asleep)
        store.putBreaths(asleep, up, offset(asleep), 14.2)
        show()
        assertSees("14,2 por minuto")
        assertSees("Medido em parte: 75% coberto")
        assertFalse(sees(chart))
    }

    private fun look(fontScale: Float = 1f, language: String = "pt-rBR") {
        nightsBefore(14.0)
        night()
        show(fontScale, language)
        if (language == "pt-rBR") explain(title) else explain("Breathing during sleep", "How this is worked out")
        assertSees(if (language == "pt-rBR") "Com a sua pulseira isso ainda não foi conferido" else "With your band this hasn’t been checked yet")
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
