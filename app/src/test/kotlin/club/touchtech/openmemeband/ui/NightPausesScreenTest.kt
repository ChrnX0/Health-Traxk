package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.health.HealthIngest
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepAdjustmentsStore
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.nightFile
import club.touchtech.openmemeband.health.pauses
import club.touchtech.openmemeband.health.putCpap
import club.touchtech.openmemeband.health.putRaw
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.stretches
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.PauseNight
import club.touchtech.openmemeband.protocol.activity.PauseStretch
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where in the night the beats carry the sign of pauses in the breathing, on the Sleep page, and the events of the CPAP beside it. The beats made up for a
 * night change with its date, so the page is held against the store.
 */
class NightPausesScreenTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val day = LocalDate.now().minusDays(1)
    private val asleep = day.minusDays(1).atTime(23, 0).atZone(zone).toEpochSecond()
    private val up = asleep + 8 * 3_600
    private val store get() = app.features.health.store

    private fun keep(vararg files: ActivityFile) = files.forEach {
        store.putRaw(it)
        HealthIngest(store).ingest(it)
    }

    /** The middle of the minute [m] after 23:00. */
    private fun minute(m: Int) = asleep + m * 60L + 30

    /** A breathing that stops each 45 seconds in the [swings], which are minutes after 23:00, and never in the rest of the night. */
    private fun stopping(vararg swings: IntRange): (Long) -> Double = { at -> if (swings.any { (at - asleep) / 60 in it }) 45.0 else 0.0 }

    /** The band's own file of a night from 23:00 to 7:00. */
    private fun night(vararg swings: IntRange) = keep(nightFile(asleep, minutes = 480, pauses = stopping(*swings)))

    private fun slept(): List<HealthStore.Sleep> = store.sleeps(0, Long.MAX_VALUE).byDay(zone).single { it.date == day }.stretches
    private fun kept(): PauseNight = store.pauses(slept())

    /** One thing that the CPAP noted, which was over at [end]. */
    private fun event(name: String, end: Long, seconds: Int = 20) = BreathingEvent(name, end - seconds, end, seconds)

    /** One thing that the CPAP noted without its hour. */
    private val hourless = BreathingEvent("hypopnea", null, null, 12)

    /** The same night by the CPAP, with the mask on from ten minutes before it to [off]. */
    private fun cpap(breathing: List<BreathingEvent>?, off: Long = up) =
        store.putCpap(listOf(CpapNight(day.minusDays(1), breathing = breathing, machine = listOf(MachineEvent("maskOn", asleep - 600), MachineEvent("maskOff", off)))))

    /** As wide as a Galaxy S25+, which is narrower than most. */
    private fun show(fontScale: Float = 1f, language: String = "pt-rBR", width: Int = 384) {
        open(language, height = 9000, fontScale = fontScale, width = width)
        go(Route.Sleep(day))
        tap(if (language == "pt-rBR") "Leituras da noite" else "The night's readings")
    }

    private val title = "Sinais de pausas na respiração"
    private val chart = "Sinais de pausas em cada trecho de 5 minutos"
    private val beside = "Eventos do CPAP nesses trechos"
    private val quiet = "O CPAP não anotou nenhum evento nesta noite."
    private val unread = "Acordado ou sem leitura clara"

    private fun hour(at: Long) = DateTimeFormatter.ofPattern("HH:mm").withZone(zone).format(Instant.ofEpochSecond(at))
    private fun length(minutes: Long) = if (minutes < 60) "$minutes min" else "%dh %02dm".format(minutes / 60, minutes % 60)

    /** How long the parts of this night with the sign are together. */
    private fun PauseNight.length() = length(signs.sumOf { it.end - it.start } / 60)

    /** What the chart says of this stretch under a finger. */
    private fun PauseStretch.tip() = "${if (sign) "Com sinais" else "Sem sinais"} · ${hour(start)} – ${hour(end)}"

    /** The first [count] rows of what the CPAP noted. */
    private fun rows(count: Int): List<String> {
        assertSees(beside)
        return texts().dropWhile { it != beside }.drop(1).take(count)
    }

    /** Waits for the page to have asked for the night's signs, to say that nothing is shown of them. */
    private fun assertSaysNothing() {
        waitForReaders()
        store.kept<PauseNight>(listOf("pauses", slept())) { throw AssertionError("the page didn't ask for them") }
        settle(600)
        assertFalse(sees(title))
    }

    @Test
    fun `a night with signs says for how long and when, and that few of them tell little`() {
        night(180..205)
        val kept = kept()
        val part = kept.signs.single()
        show()
        assertSees(title)
        assertSees("${kept.length()} com sinais, ${hour(part.start)} – ${hour(part.end)}")
        assertSees("em teste")
        assertSees("Também acontece com quem tem menos de 5 pausas por hora: nas gravações em que o app foi testado, nove em cada dez dessas pessoas tiveram até 50 min assim numa noite.")
        assertEquals(kept.stretches.map { it.tip() }, tips(chart))
        assertFalse("all of the night was read", sees("Só deu para ler") || sees(unread))
        assertFalse("there is no CPAP", sees("CPAP"))
        explain(title)
        assertSees("Quando a respiração para, o coração desacelera. Quando o ar volta, ele acelera de repente.")
        assertSees("O app aprendeu a achar esse vaivém em 834 noites do conjunto público You Snooze You Win, do PhysioNet, em que técnicos do sono anotaram as pausas.")
        assertSees("licença aberta ODC Attribution")
        assertSees("O teste foi feito em gravações públicas do sono de 109 pessoas")
        assertSees("Poucos sinais não querem dizer poucas pausas")
        assertSees("Com a sua pulseira isso ainda não foi conferido. Este cartão não é um exame do sono.")
        assertFalse("nor its clock", sees("CPAP"))
    }

    @Test
    fun `the parts of the night with signs are counted`() {
        night(60..85, 240..265)
        val kept = kept()
        assertEquals(2, kept.signs.size)
        show()
        assertSees("${kept.length()} com sinais, em 2 partes da noite")
    }

    @Test
    fun `a night without signs isn't told to be without pauses`() {
        night()
        val kept = kept()
        assertTrue("$kept", kept.stretches.size == 96 && kept.signs.isEmpty())
        show()
        assertSees("Nenhum sinal")
        assertSees("Isso não descarta pausas. Nas gravações em que o app foi testado, a maioria dos trechos com pausas ficou sem sinal.")
        assertEquals(kept.stretches.map { it.tip() }, tips(chart))
        assertFalse(sees("Também acontece") || sees("com sinais"))
    }

    @Test
    fun `signs in more than a quarter of the sleep are for a doctor, if it happens again`() {
        night(60..240)
        val kept = kept()
        assertTrue("$kept", kept.many)
        show()
        assertSees("${kept.length()} com sinais")
        assertSees("Nas gravações em que o app foi testado, só uma de 105 pessoas com menos de 5 pausas por hora teve sinais em mais de um quarto do sono. Se isso se repetir, conte ao seu médico.")
        assertFalse(sees("Também acontece"))
    }

    @Test
    fun `a night read only in part says how much of it`() {
        keep(nightFile(asleep, minutes = 240, pauses = stopping(60..85)), nightFile(asleep + 5 * 3_600, minutes = 180))
        val kept = kept()
        assertEquals(48 to 84, kept.stretches.size to kept.due)
        show()
        assertSees("Só deu para ler 57% do sono. No resto, faltaram batimentos claros.")
        assertSees(unread)
    }

    @Test
    fun `a night whose beats tell of less than half an hour says nothing`() {
        keep(nightFile(asleep, minutes = 25, pauses = stopping(0..25)), nightFile(asleep + 3_600, minutes = 300))
        assertEquals(5 to 65, kept().let { it.stretches.size to it.due })
        store.notifyChanged()
        show()
        assertSaysNothing()
    }

    @Test
    fun `nor does one without beats`() {
        keep(nightFile(asleep, minutes = 480))
        show()
        assertSaysNothing()
    }

    @Test
    fun `a stretch with signs is taller than one without, and an hour awake has neither`() {
        keep(BandFiles.sleep(listOf(BandSleep(asleep, listOf(1 to 180, 0 to 60, 1 to 240))), pauses = stopping(60..95)))
        val kept = kept()
        show()
        assertSees(unread)
        val picture = picture(chart)
        fun at(time: Long, height: Float) = picture.getPixel(((time - asleep) * picture.width / (up - asleep)).toInt(), (picture.height * height).toInt())
        fun middle(sign: Boolean) = kept.stretches.filter { it.sign == sign }.let { it[it.size / 2] }.let { (it.start + it.end) / 2 }
        val awake = minute(210)
        val empty = at(awake, 0.3f)
        assertNotEquals("the top of a stretch with signs", empty, at(middle(true), 0.3f))
        assertEquals("over a stretch without", empty, at(middle(false), 0.3f))
        assertNotEquals("the stretch without", empty, at(middle(false), 0.8f))
        assertNotEquals("in another colour", at(middle(true), 0.8f), at(middle(false), 0.8f))
        assertEquals("awake", empty, at(awake, 0.8f))
        val after = kept.stretches.first { it.start > awake }
        assertEquals("a finger there reads the nearest one", after.tip(), touched(chart, (minute(230) - asleep).toFloat() / (up - asleep)))
    }

    @Test
    fun `the strip goes by the hours that the user gave the night`() {
        night(180..205)
        show()
        assertEquals(96, tips(chart).size)
        SleepAdjustmentsStore.save(store.context, asleep, up, asleep + 3_600, asleep + 6 * 3_600)
        store.notifyChanged()
        val kept = kept()
        assertEquals(60, kept.stretches.size)
        assertTrue(await { tips(chart) == kept.stretches.map { it.tip() } })
        assertFalse("nor are the hours that were taken away left empty", sees(unread))
    }

    @Test
    fun `signs whose beats come while the page is open appear on it`() {
        val sent = nightFile(asleep, minutes = 480, pauses = stopping(180..205))
        keep(sent)
        store.writableDatabase.delete("raw_files", null, null)
        store.notifyChanged()
        show()
        assertSaysNothing()
        store.putRaw(sent)
        store.notifyChanged()
        assertSees(title)
        assertEquals(96, tips(chart).size)
    }

    @Test
    fun `nothing is worked out before the readings are opened`() {
        night(180..205)
        open(height = 9000)
        go(Route.Sleep(day))
        assertSees("Leituras da noite")
        waitForReaders()
        val mine = PauseNight(emptyList(), due = 1)
        assertSame(mine, store.kept(listOf("pauses", slept())) { mine })
    }

    @Test
    fun `what the CPAP noted stands under the signs, each event where it ended`() {
        keep(BandFiles.sleep(listOf(BandSleep(asleep, listOf(1 to 300, 0 to 30, 1 to 150))), pauses = stopping(180..205)))
        val kept = kept()
        val (part) = kept.signs
        val clear = kept.stretches.first { !it.sign && it.start > part.end }
        cpap(
            listOf(
                // It began before the first stretch with signs, and belongs to it all the same.
                event("obstructiveApnea", part.start + 5), event("hypopnea", part.start + 40), event("centralApnea", clear.start + 100),
                // An effort to breathe isn't one of those that the CPAP counts.
                event("rera", clear.start + 200), event("obstructiveApnea", minute(315)),
                // Before falling asleep, and at an hour that nobody knows.
                event("hypopnea", asleep - 60), hourless,
            ),
        )
        show()
        fun PauseStretch.with() = when (start) {
            part.start -> " · CPAP: 2 eventos"
            clear.start -> " · CPAP: 1 evento"
            else -> ""
        }
        assertEquals(kept.stretches.map { it.tip() + it.with() }, tips(chart))
        val without = (kept.stretches.count { !it.sign } * 5).toLong()
        assertEquals(listOf("Com sinais 2 eventos em ${kept.length()}", "Sem sinais 1 evento em ${length(without)}", "$unread 1 evento", "Sem hora 1 evento"), rows(4))
        assertTrue("the names of the two lanes", written().containsAll(listOf("Pulseira", "CPAP")))
        // Under the hour that each was over, and nothing where there was none: a tick is three wide.
        val picture = picture(chart)
        fun mark(time: Long) = picture.getPixel(((time - asleep) * picture.width / (up - asleep)).toInt().coerceIn(1, picture.width - 2), (picture.height * 0.8f).toInt())
        val empty = mark(minute(120))
        listOf(part.start + 5, clear.start + 100, minute(315)).forEach { assertNotEquals("the event at ${hour(it)}", empty, mark(it)) }
        listOf(asleep, clear.start + 1_500, up).forEach { assertEquals("no event at ${hour(it)}", empty, mark(it)) }
        explain(title)
        assertSees("A hora dos eventos é a do relógio do CPAP, e a dos trechos, a da pulseira.")
        assertSees("Também não se sabe se o sinal é o mesmo com o CPAP ligado.")
    }

    @Test
    fun `without the mask there is nothing that the CPAP could have noted`() {
        night(180..205)
        cpap(listOf(event("hypopnea", minute(30))), off = minute(120))
        val clear = kept().stretches.filter { !it.sign }.sumOf { (minOf(it.end, minute(120)) - it.start).coerceAtLeast(0) }
        show()
        assertEquals(listOf("Com sinais sem a máscara", "Sem sinais 1 evento em ${length(Math.round(clear / 60.0))}"), rows(2))
    }

    @Test
    fun `a night without any event by the CPAP says so`() {
        night(180..205)
        val kept = kept()
        cpap(emptyList())
        show()
        assertSees(title)
        assertTrue("on its own card and on this one", await { texts().count { it == quiet } == 2 })
        assertEquals(kept.stretches.map { it.tip() }, tips(chart))
        assertFalse(sees(beside))
    }

    @Test
    fun `when myAir didn't tell the hour of the events, nothing is said of them here`() {
        night(180..205)
        cpap(null)
        show()
        assertSees(title)
        assertFalse(sees(beside) || sees(quiet))
        assertTrue("the colours are still explained", written().containsAll(listOf("Com sinais", "Sem sinais")))
        explain(title)
        assertSees("Poucos sinais não querem dizer poucas pausas")
        assertFalse(sees("A hora dos eventos é a do relógio do CPAP, e a dos trechos"))
    }

    @Test
    fun `nor when it told the hour of none`() {
        night(180..205)
        cpap(listOf(hourless))
        show()
        assertSees(title)
        assertFalse(sees(beside) || sees(quiet))
        assertTrue("the colours are still explained", written().containsAll(listOf("Com sinais", "Sem sinais")))
    }

    private fun look(fontScale: Float = 1f, language: String = "pt-rBR", width: Int = 384) {
        keep(BandFiles.sleep(listOf(BandSleep(asleep, listOf(1 to 300, 0 to 30, 1 to 150))), pauses = stopping(60..85, 180..205)))
        cpap(kept().stretches.map { event("obstructiveApnea", it.start + 60) } + event("hypopnea", minute(315)))
        show(fontScale, language, width)
        if (language == "pt-rBR") explain(title) else explain("Signs of pauses in breathing", "How this is worked out")
        assertSees(if (language == "pt-rBR") "Este cartão não é um exame do sono." else "This card isn’t a sleep study.")
        assertEquals(emptyList<String>(), cutTexts())
        assertEquals(emptyList<String>(), brokenWords())
        assertEquals(emptyList<String>(), unnamed())
    }

    @Test
    fun `nothing is cut at the usual size`() = look()

    @Test
    fun `nothing is cut with the largest text on a zoomed screen`() = look(2f, width = 320)

    @Test
    fun `nothing is cut in English`() = look(1.3f, "en-rUS")
}
