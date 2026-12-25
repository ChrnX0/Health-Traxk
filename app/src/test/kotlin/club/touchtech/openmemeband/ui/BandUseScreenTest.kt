package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.data.SavedBand
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.BatteryLogStore
import club.touchtech.openmemeband.health.bandKey
import club.touchtech.openmemeband.health.bandNumber
import club.touchtech.openmemeband.health.putNight
import club.touchtech.openmemeband.health.putUsage
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.features.UsageRecord.Line
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** What a band noted of its own use, as its page shows it, and what it adds to the pages of its battery and of a night. */
class BandUseScreenTest : RealUse() {
    @Before
    fun afternoon() = atHour(14, 30)

    @After
    fun bandAway() = band.disconnect()

    private fun at(ago: Long, hour: Int, minute: Int = 0) = LocalDate.now().minusDays(ago).atTime(hour, minute).atZone(ZoneId.systemDefault()).toEpochSecond()

    private fun lit(why: Int, at: Long, seconds: Long) = Line(1, "$why", at, seconds, "")

    private fun putOn(at: Long) = lit(17, at, 0)

    private fun takenOff(at: Long) = lit(18, at, 0)

    private fun charged(at: Long, minutes: Long, from: Int, to: Int) = Line(3, "3", at, minutes * 60, "$from,${if (to == 100) 2 else 1},$to,4,0,0")

    private fun power(at: Long, what: Int, why: Int = 0) = Line(3, "15", at, 0, "$what,$why,0,0,0,0")

    private fun told(vararg lines: Line) = told(lines.toList())

    private fun told(lines: List<Line>, address: String = SimulatedBand.ADDRESS) {
        app.features.health.store.let { it.putUsage(lines, it.bandNumber(address)) }
    }

    /** A raised wrist lit the screen for 10 minutes each morning at eight, and a notification for 5 each evening. */
    private fun days(vararg ago: Long) = ago.flatMap { listOf(lit(WRIST, at(it, 8), 600), lit(PHONE, at(it, 20), 300)) }

    private val wholeWeek = longArrayOf(8, 7, 6, 5, 4, 3, 2, 1)

    private fun look() {
        open()
        band.connect()
        go(Route.SettingsSub(SettingsPage.BAND_USE))
        assertSees("Uso da pulseira")
    }

    @Test
    fun `the screen is told by the day, with today beside it`() {
        told(days(*wholeWeek) + lit(WRIST, at(0, 8), 600))
        look()
        assertSees("Tela acesa")
        assertSees("média de 7 dias")
        assertSees("15 min por dia")
        assertSees("2 vezes por dia")
        assertSees("Hoje, até 08:10 · 10 min · 1 vez")
        val tips = tips(CHART)
        assertEquals("$tips", 7, tips.size)
        assertTrue("$tips", tips.all { it.endsWith(" · 15 min · 2 vezes") })
        assertTrue("$tips", tips.last().startsWith("Ontem"))
    }

    @Test
    fun `what lit the screen comes from the longest to the shortest`() {
        told(days(*wholeWeek) + lit(WRIST, at(0, 8), 600) + lit(CALL, at(2, 12), 20))
        look()
        assertSees("O que acendeu a tela")
        assertSees("soma de 7 dias")
        val causes = texts().filter { said -> listOf("Levantar o pulso", "Notificações do celular", "Chamadas").any(said::startsWith) }
        assertEquals(listOf("Levantar o pulso 1h 10m · 7 vezes", "Notificações do celular 35 min · 7 vezes", "Chamadas menos de 1 min · 1 vez"), causes)
    }

    @Test
    fun `more than a thousand times are written as any other number`() {
        told(wholeWeek.flatMap { ago -> List(172) { lit(WRIST, at(ago, 7 + it / 12, it % 12 * 5), 5) } } + lit(WRIST, at(0, 8), 600))
        look()
        assertSees("Levantar o pulso 1h 40m · 1.204 vezes")
        assertSees("172 vezes por dia")
    }

    @Test
    fun `the always-on screen is told apart`() {
        told(days(*wholeWeek) + lit(WRIST, at(0, 8), 600) + lit(ALWAYS_ON, at(2, 9), 7_200))
        look()
        assertSees("Tela sempre ativa: 2h 00m, fora da conta acima")
        assertSees("15 min por dia")
    }

    @Test
    fun `on the first day there is no average yet`() {
        told(lit(WRIST, at(0, 8), 600), lit(PHONE, at(0, 13), 120))
        look()
        assertSees("12 min hoje, até 13:02")
        assertSees("2 vezes")
        assertSees("A média por dia aparece depois do primeiro dia inteiro.")
        assertTrue("${texts()}", texts().any { it.startsWith("Levantar o pulso 10 min") })
        assertFalse("an average of nothing: ${texts()}", sees("média de"))
        assertFalse("a chart of nothing: ${texts()}", sees(CHART))
        assertFalse("no day on the wrist to tell of: ${texts()}", sees("No pulso"))
    }

    @Test
    fun `a day with notes missing stays out of the average, and says so`() {
        told(days(8, 7, 6, 5, 3, 2, 1) + lit(WRIST, at(0, 8), 600))
        look()
        // Nothing came from the evening of the fifth day until the morning of the third.
        assertSees("média de 4 dias")
        val tips = tips(CHART)
        assertEquals("$tips", 3, tips.count { it.endsWith("faltam anotações") })
    }

    @Test
    fun `a band that was not heard today says when its last note was`() {
        told(days(*wholeWeek))
        look()
        assertSees("Última anotação · ontem, 20:05")
        assertFalse("${texts()}", sees("Hoje, até"))
    }

    @Test
    fun `the time on the wrist, and each time off it`() {
        told(days(*wholeWeek) + listOf(putOn(at(8, 7)), takenOff(at(3, 7, 10)), putOn(at(3, 7, 52)), takenOff(at(1, 22)), putOn(at(0, 6, 30)), lit(WRIST, at(0, 8), 600)))
        look()
        assertSees("No pulso")
        // 42 min and 2 h less than seven days.
        assertSees("23h 37m por dia")
        val off = texts().filter { "07:10 – 07:52" in it || "22:00 – 06:30" in it }
        assertEquals("$off", 2, off.size)
        assertEquals("Ontem 22:00 – 06:30 8h 30m", off.first())
        assertTrue("$off", off.last().endsWith(" 42 min"))
    }

    @Test
    fun `a band that is still off the wrist has no end to that yet`() {
        told(days(*wholeWeek) + listOf(putOn(at(8, 7)), takenOff(at(0, 13)), charged(at(0, 13, 5), 35, 40, 90)))
        look()
        assertSees("Hoje, desde 13:00")
        assertSees("Ainda fora na última anotação · hoje, 13:40")
        assertSees("De 40% a 90% em 35 min")
    }

    @Test
    fun `a band that never left the wrist says so, and one that told of no change says what is missing`() {
        told(days(*wholeWeek) + listOf(putOn(at(8, 7)), lit(WRIST, at(0, 8), 600)))
        look()
        assertSees("Não saiu do pulso nenhuma vez.")
        assertSees("24h 00m por dia")
        assertFalse("${texts()}", sees("Fora do pulso"))
        band.disconnect()
        dropScreen()
        app.features.health.store.writableDatabase.execSQL("DELETE FROM band_usage WHERE code = '17'")
        look()
        assertSees("Ainda não dá para saber.")
        assertFalse("${texts()}", sees("Não saiu do pulso"))
    }

    @Test
    fun `only the newest times are in sight until the others are asked for`() {
        val off = (1L..7L).flatMap { listOf(takenOff(at(it, 10)), putOn(at(it, 10, 20))) }
        told(days(*wholeWeek) + off + putOn(at(8, 7)) + lit(WRIST, at(0, 8), 600))
        look()
        fun rows() = texts().filter { "10:00 – 10:20" in it }
        assertTrue("${texts()}", await { rows().size == 5 })
        assertTrue("${rows()}", rows().first().startsWith("Ontem"))
        tap("Mostrar mais 2")
        assertTrue("${rows()}", await { rows().size == 7 })
        assertFalse("${texts()}", sees("Mostrar mais"))
    }

    @Test
    fun `the charges, with the time from one to the next`() {
        told(days(*wholeWeek) + listOf(charged(at(20, 7), 48, 22, 100), charged(at(8, 19), 40, 30, 80), lit(WRIST, at(0, 8), 600)))
        look()
        assertSees("Cargas")
        assertSees("Entre uma carga e outra 12,5 dias")
        val charges = texts().filter { it.contains("% em ") }
        assertEquals("$charges", 2, charges.size)
        assertTrue("$charges", charges.first().endsWith("19:00 De 30% a 80% em 40 min"))
        assertTrue("$charges", charges.last().endsWith("07:00 De 22% a 100% em 48 min"))
        assertFalse("nothing turned it off: ${texts()}", sees("Desligamentos"))
    }

    @Test
    fun `when it was turned off is told only if it was`() {
        told(days(*wholeWeek) + listOf(power(at(2, 21), 1, 2), power(at(2, 22), 2), lit(WRIST, at(0, 8), 600)))
        look()
        assertSees("Desligamentos")
        val said = texts().filter { it.startsWith("Ficou sem bateria") || it.startsWith("Reiniciada") }
        assertEquals("$said", 2, said.size)
        assertTrue("the newest first: $said", said.first().startsWith("Reiniciada") && said.first().endsWith("22:00"))
        assertTrue("$said", said.last().endsWith("21:00"))
    }

    @Test
    fun `without a band the page says what it takes`() {
        runBlocking { app.bandManager.settings.clearAuthKey() }
        open()
        go(Route.SettingsSub(SettingsPage.BAND_USE))
        assertSees("Pulseira não configurada")
        assertSees("Quanto tempo a tela ficou acesa e por quê")
        band.connect()
        assertSees("Esperando as anotações da pulseira")
        band.disconnect()
        assertSees("Conecte a pulseira")
        assertSees("A pulseira entrega as anotações quando está conectada.")
    }

    @Test
    fun `a band that keeps no record is not waited for`() {
        open()
        band.connect(capabilities = SimulatedBand.CAPABILITIES and STATISTICS.inv())
        go(Route.SettingsSub(SettingsPage.BAND_USE))
        assertSees("Indisponível nesta pulseira")
        assertFalse("${texts()}", sees("Esperando"))
    }

    @Test
    fun `the open page fills as the band tells, and the seal goes`() {
        open()
        go(Route.SettingsSub(SettingsPage.BAND_USE))
        assertSees("em teste")
        band.diary.files += listOf("1,5,${at(0, 8)},600", "1,7,${at(0, 13)},120")
        band.connect()
        assertSees("12 min hoje, até 13:02")
        assertGone("em teste")
        assertGone("Esperando")
    }

    @Test
    fun `what the band told is there with the band away`() {
        told(days(*wholeWeek) + lit(WRIST, at(0, 8), 600))
        look()
        band.disconnect()
        settle(1_200)
        assertSees("15 min por dia")
        assertFalse("${texts()}", sees("Conecte a pulseira"))
    }

    @Test
    fun `it is found from the band's condition and by the search`() {
        open()
        band.connect()
        go(Route.SettingsSub(SettingsPage.BAND_CONDITION))
        tap("Uso da pulseira")
        assertSees("O que a pulseira anota")
        back()
        back()
        tap("Controle")
        type("Buscar qualquer ajuste", "tempo de tela")
        assertSees("Uso da pulseira")
        assertTrue("${texts()}", texts().any { it.startsWith("Uso da pulseira") && "em teste" in it })
        tap("Uso da pulseira")
        assertSees("O que a pulseira anota")
    }

    /** The phone heard 90% six days ago, 70% four days ago and 76% yesterday. The band connects with 72%. */
    private fun battery() {
        listOf(6L to 90, 4L to 70, 1L to 76).forEach { (ago, level) ->
            BatteryLogStore.record(app, "${SimulatedBand.BAND_10}|…0001", level, charging = false, now = at(ago, 14, 30) * 1_000)
        }
        open()
        band.connect()
        // The app shows the battery of the band that it saw last, so the band has to say who it is before it goes away.
        assertTrue("${app.lastSeen.value.value}", await { app.lastSeen.value.value.run { bandKey != null && batteryAt != null } })
    }

    @Test
    fun `a charge that only the band saw counts for its battery`() {
        told(charged(at(3, 14, 30), 40, 60, 96))
        battery()
        go(Route.SettingsSub(SettingsPage.BAND_CONDITION))
        assertSees("9% por dia, em 6 dias de uso")
        // The end of that charge: without it, the level that had gone up by yesterday.
        assertSees(", 15:10")
    }

    @Test
    fun `a charge that the band tells of later counts in the open page`() {
        battery()
        go(Route.SettingsSub(SettingsPage.BAND_CONDITION))
        assertSees("8% por dia, em 3 dias de uso")
        band.diary.files += listOf("3,3,${at(3, 14, 30)},2400,60,1,96,4,0,0")
        app.features.usage.refresh()
        assertSees("9% por dia, em 6 dias de uso")
    }

    @Test
    fun `the charges of another band stay out of the battery of the one seen last`() {
        battery()
        band.disconnect()
        told(listOf(charged(at(3, 14, 30), 40, 60, 96)), ANOTHER)
        runBlocking { app.bandManager.settings.saveBand(SavedBand(ANOTHER, "Smart Band 10")) }
        go(Route.SettingsSub(SettingsPage.BAND_CONDITION))
        assertSees("8% por dia, em 3 dias de uso")
        settle(1_000)
        assertSees("8% por dia, em 3 dias de uso")
    }

    /** What the band sent of the last night: asleep from 23:00 to 06:30, but for the hour from 3. */
    private fun night() = app.features.health.store.let {
        it.putNight(it.bandNumber(SimulatedBand.ADDRESS), BandSleep(at(1, 23), listOf(1 to 240)), BandSleep(at(0, 4), listOf(1 to 150)))
    }

    private fun lookAtTheNight() {
        open()
        go(Route.Sleep())
        tap("Leituras da noite")
        assertSees("Vezes que você acordou: 1 (1h 00m)")
        assertEquals("told twice in ${texts()}", 1, texts().count { it.startsWith("Vezes que você acordou") })
    }

    @Test
    fun `a night says when its band was off the wrist`() {
        night()
        told(takenOff(at(0, 3, 12)), putOn(at(0, 3, 40)))
        // Another band was left on a table for all of it.
        told(listOf(putOn(at(9, 8)), takenOff(at(1, 20))), ANOTHER)
        lookAtTheNight()
        assertSees("A pulseira anotou que estava fora do pulso: 03:12 – 03:40.")
    }

    @Test
    fun `what the band tells of the night later is told in the open page`() {
        night()
        lookAtTheNight()
        assertGone("A pulseira anotou")
        band.connect()
        band.diary.files += listOf("1,18,${at(0, 3, 12)},0", "1,17,${at(0, 3, 40)},0")
        app.features.usage.refresh()
        assertSees("fora do pulso: 03:12 – 03:40.")
    }

    private companion object {
        const val ANOTHER = "11:22:33:44:55:66"
        const val WRIST = 5
        const val PHONE = 7
        const val CALL = 11
        const val ALWAYS_ON = 22
        const val STATISTICS = 0x100L
        const val CHART = "Tela acesa em cada um dos 7 dias antes de hoje"
    }
}
