package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the Sleep page and Hoje say of nights the band sent whole, without stages or in two stretches. */
class SleepPagesTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()

    private fun sleep(day: LocalDate, hour: Int, minute: Int, length: Int, asleep: Int?, nap: Boolean = false) {
        val start = day.atTime(hour, minute).atZone(zone).toEpochSecond()
        val end = start + length * 60
        val offset = zone.rules.getOffset(Instant.ofEpochSecond(end)).totalSeconds
        app.features.health.store.putSleep(
            HealthStore.Sleep(start, end, offset, asleep?.let { 60 }, asleep?.let { it - 60 }, asleep?.let { 0 }, asleep?.let { 0 }, null, 55, 96, nap),
            if (asleep == null) emptyList() else listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "file$start",
        )
    }

    @Test
    fun `a night without stages is told by its time in bed`() {
        sleep(today.minusDays(1), 23, 0, 452, null)
        open()
        assertSees("7h 32m na cama")
        go(Route.Sleep())
        assertSees("Tempo na cama")
        assertSees("sem os estágios do sono")
        assertFalse(sees("Nada foi lido"))
        tap("Semana")
        assertSees("As noites daqui vieram sem os estágios do sono")
    }

    @Test
    fun `a night in two stretches has one length`() {
        sleep(today.minusDays(1), 23, 0, 240, 240)
        sleep(today, 4, 0, 150, 150)
        open()
        assertSees("6h 30m")
        go(Route.Sleep())
        assertSees("Em 2 partes")
        assertSees("Sono adicional")
        assertEquals(emptyList<String>(), texts().filter { it == "Cochilo" || it.startsWith("Cochilo ") })
        tap("Semana")
        assertSees("6h 30m")
        assertSees("23:00 → 06:30")
    }

    /** "Última noite · Noite de qua. para qui." left "qui." alone on a second line, beside the arrows that change the day. */
    @Test
    fun `last night is named in one line`() {
        sleep(today.minusDays(1), 23, 0, 452, 440)
        open(width = 384)
        go(Route.Sleep())
        val name = texts().first { it.startsWith("Última noite") }
        assertEquals(listOf(name), lines(name))
    }

    @Test
    fun `a night opens though a sleep file of another month is damaged`() {
        sleep(today.minusDays(1), 23, 0, 452, 440)
        app.features.health.store.writableDatabase.execSQL(
            "INSERT INTO raw_files (key, ts, tz, version, type, subtype, detail, bytes, received_at, parsed) VALUES ('damaged', ?, 0, 5, 0, 8, 1, X'00', 0, 1)",
            arrayOf<Any>(today.minusDays(40).atStartOfDay(zone).toEpochSecond()),
        )
        open()
        go(Route.Sleep())
        assertSees("Na cama das 23:00 às 06:32")
    }

    @Test
    fun `corrected times show on the page`() {
        sleep(today.minusDays(1), 23, 40, 420, 420)
        open()
        go(Route.Sleep())
        tap("Ajustar horários")
        tap("+5 min")
        tap("Salvar")
        assertSees("Na cama das 23:45")
        assertSees("6h 55m")
    }

    @Test
    fun `the diary opens with nothing graded and the switch reaches it`() {
        sleep(today.minusDays(1), 23, 40, 420, 420)
        open()
        go(Route.Sleep())
        tap("Diário matinal")
        type("Nota curta", "vizinho")
        tap("Salvar")
        assertSees("vizinho")
        assertFalse(texts().any { it.startsWith("Qualidade 3/5") })
    }

    @Test
    fun `a night marked as a nap stops being told as a night`() {
        sleep(today.minusDays(1), 23, 10, 420, 420)
        open()
        go(Route.Sleep())
        assertSees("Sua noite")
        tap("Registro errado?")
        tap("Cochilo")
        assertGone("Sua noite")
    }
}
