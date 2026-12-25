package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandWorkout
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.RecordsStore
import club.touchtech.openmemeband.health.workout
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The band tells of a new record in the middle of a workout, by the records that it knows: the app tells it those of all workouts. */
class WristRecordsInUseTest : RealUse() {
    private val store get() = app.features.health.store
    private fun sends() = band.commands.count { it == "8/52" }

    private val now = Instant.now().epochSecond

    private fun ago(hours: Int) = now - hours * 3_600

    private fun switch(on: Boolean) = runBlocking { app.features.update { it.copy(sendRecordsToBand = on) } }

    /** Of each sport the longest time in seconds and the greatest distance in metres. */
    private fun assertKnows(vararg bests: Pair<Int, Pair<Int, Int>>) {
        await { band.fromPhone.bests == bests.toMap() }
        assertEquals(bests.toMap(), band.fromPhone.bests)
    }

    /** Two runs, of which one is the longer and the other the farther, a walk and a strength workout, all of some days ago. */
    private fun history() {
        store.putDone(ago(300), RUN, seconds = 2_880, metres = 8_240)
        store.putDone(ago(200), RUN, seconds = 2_700, metres = 10_060)
        store.putDone(ago(100), WALK, seconds = 3_600, metres = 4_100)
        store.putStrength(ago(90), 4_000)
    }

    /** A walk with the band alone, which comes with the next sync. */
    private fun walked(hoursAgo: Int, seconds: Int) {
        val start = ago(hoursAgo)
        band.memory.more += BandFiles.workout(BandWorkout(WALK, start, start + seconds, List(seconds) { 110 }, kcal = 200))
        val syncer = app.features.health.syncer
        val before = syncer.status.value.lastSyncMillis
        syncer.sync(background = false)
        assertTrue("never read: ${syncer.status.value}", await { store.workout(start) != null && syncer.status.value.let { !it.running && it.lastSyncMillis != before } })
    }

    private fun carryAway() {
        band.carryAway()
        assertTrue("the phone never noticed", await { !app.bandManager.connection.isReady })
    }

    private fun comeNear() {
        band.turnOn()
        connected()
    }

    @Test
    fun `the band is told no record unless one asks for it`() {
        history()
        useAtRest()
        RecordsStore.setCounted(app, ago(300), false)
        settle(2_000)
        assertEquals(0, sends())
    }

    @Test
    fun `once turned on it has the records of the sports in which it tells of one`() {
        history()
        useAtRest()
        switch(on = true)
        assertKnows(RUN to (2_880 to 10_060), WALK to (3_600 to 4_100))
        assertEquals(1, sends())
    }

    @Test
    fun `each time the band connects it is told again, for it may be another one or have lost them`() {
        history()
        switch(on = true)
        useAtRest()
        assertKnows(RUN to (2_880 to 10_060), WALK to (3_600 to 4_100))
        carryAway()
        comeNear()
        assertTrue("told ${sends()} times", await { sends() == 2 })
    }

    @Test
    fun `turned on with the band away, it goes once the band is back`() {
        history()
        useAtRest()
        carryAway()
        switch(on = true)
        settle(1_000)
        assertEquals(0, sends())
        comeNear()
        assertKnows(RUN to (2_880 to 10_060), WALK to (3_600 to 4_100))
    }

    @Test
    fun `a record that a sync brings is told right after it`() {
        history()
        switch(on = true)
        useAtRest()
        assertKnows(RUN to (2_880 to 10_060), WALK to (3_600 to 4_100))
        walked(hoursAgo = 48, seconds = 4_200)
        assertKnows(RUN to (2_880 to 10_060), WALK to (4_200 to 4_100))
        assertEquals(2, sends())
    }

    @Test
    fun `nothing goes for a workout that is no record, nor for one that isn't a day old`() {
        history()
        switch(on = true)
        useAtRest()
        assertTrue("not told", await { sends() == 1 })
        walked(hoursAgo = 48, seconds = 600)
        walked(hoursAgo = 5, seconds = 4_200)
        settle(1_000)
        assertEquals(1, sends())
        assertKnows(RUN to (2_880 to 10_060), WALK to (3_600 to 4_100))
    }

    @Test
    fun `a workout that is left out isn't told, and goes at once when it counts again`() {
        history()
        val wrong = ago(150)
        store.putDone(wrong, RUN, seconds = 2_600, metres = 12_000)
        RecordsStore.setCounted(app, wrong, false)
        switch(on = true)
        useAtRest()
        assertKnows(RUN to (2_880 to 10_060), WALK to (3_600 to 4_100))
        RecordsStore.setCounted(app, wrong, true)
        assertKnows(RUN to (2_880 to 12_000), WALK to (3_600 to 4_100))
    }

    // ---------------------------------------------------------------- The page

    private fun openPage() {
        go(Route.Records)
        tap(NAME)
        assertSees("Contar meus recordes à pulseira")
    }

    private fun pages(): List<Route> = ViewModelProvider(activity)[Navigator::class.java].stack.toList()

    /** The sports and their records, from the top of the page, without the day of each one: "Maior distância … 10,1 km". */
    private fun told(): List<String> = texts().filter { t -> t in listOf("Corrida ao ar livre", "Caminhada ao ar livre", "Treino de força") || t.startsWith("Maior ") }
        .map { it.replace(DAY, " …").replace(YEAR, ",") }

    private fun assertTold(vararg rows: String) {
        await { told() == rows.toList() }
        assertEquals(rows.toList(), told())
    }

    @Test
    fun `the page says which records go, and until when a new one waits`() {
        atHour(15)
        history()
        val walk = ago(5)
        store.putDone(walk, WALK, seconds = 4_200, metres = 3_000)
        useAtRest()
        openPage()
        val goes = DateTimeFormatter.ofPattern("d 'de' MMM, HH:mm", Locale.forLanguageTag("pt-BR")).format(Instant.ofEpochSecond(walk + 4_200 + 86_400).atZone(ZoneId.systemDefault()))
        assertTold(
            "Caminhada ao ar livre", "Maior distância … 4,1 km", "Maior duração … 1h 00m", "Maior duração … · espera até $goes 1h 10m",
            "Corrida ao ar livre", "Maior distância … 10,1 km", "Maior duração … 48 min",
        )
    }

    @Test
    fun `each one opens its workout, and there it can be taken out of what goes`() {
        history()
        useAtRest()
        openPage()
        tap("Maior distância")
        assertEquals(Route.Workout(ago(200)), pages().last())
        tap("Não contar nos recordes")
        assertSees("Este treino não conta nos recordes")
        back()
        assertTold("Caminhada ao ar livre", "Maior distância … 4,1 km", "Maior duração … 1h 00m", "Corrida ao ar livre", "Maior distância … 8,2 km", "Maior duração … 48 min")
    }

    @Test
    fun `turned on there, the page says when they went and that a Band 10 doesn't confirm it`() {
        history()
        useAtRest()
        openPage()
        assertSees("confira abaixo o que vai para ela")
        assertFalse("nothing is owed while it is off", sees("Ainda não foi enviado"))
        flip(0)
        assertKnows(RUN to (2_880 to 10_060), WALK to (3_600 to 4_100))
        assertSees("A pulseira não confirma este envio")
        assertEquals("nothing went wrong", colour("confira abaixo"), colour("A pulseira não confirma este envio"))
        settle(1_000)
        assertFalse("${texts()}", sees("não respondeu") || sees("sem resposta"))
        flip(0)
        assertGone("A pulseira não confirma este envio")
        assertSees("em teste")
    }

    @Test
    fun `turned on with the band away, the page says that nothing went yet`() {
        history()
        useAtRest()
        carryAway()
        openPage()
        flip(0)
        assertSees("Ainda não foi enviado")
        comeNear()
        assertSees("A pulseira não confirma este envio")
    }

    @Test
    fun `a band that answers is heard, whether it takes them or not`() {
        band.model = SimulatedBand.ANOTHER
        history()
        useAtRest()
        openPage()
        flip(0)
        assertSees("A pulseira aceitou, mas não devolve o valor")
        band.refuses += "8/52"
        tap("Maior duração")
        tap("Não contar nos recordes")
        back()
        assertSees("A pulseira recusou")
        assertNotEquals("it went wrong", colour("confira abaixo"), colour("A pulseira recusou"))
        settle(1_000)
        assertFalse("told twice: ${texts()}", sees("$NAME: a pulseira recusou"))
    }

    @Test
    fun `Controle says whether it is on, and leaves the switch to the page that warns`() {
        history()
        useAtRest()
        go(Tab.BAND)
        tap("O que ela leva")
        assertRow(NAME, "Desativado")
        assertRow(NAME, "em teste")
        assertFalse(nodes().any { SemanticsProperties.ToggleableState in it.config && words(it).startsWith(NAME) })
        tap(NAME)
        assertSees("confira abaixo o que vai para ela")
        app.features.settingMemory.clearChanges()
        flip(0)
        assertKnows(RUN to (2_880 to 10_060), WALK to (3_600 to 4_100))
        back()
        assertRow(NAME, "Ativado")
        go(Route.ControlHistory)
        assertSees(NAME)
        assertSees("Desativado → Ativado")
        tap("Desfazer")
        assertTrue("still on", await { !app.features.state.value.sendRecordsToBand })
    }

    @Test
    fun `the open page follows what changes meanwhile`() {
        // The page's clock stands still: the list is made again because of the change, not because a minute went by.
        val now = System.currentTimeMillis()
        ScreenClock.millis = { now }
        history()
        useAtRest()
        openPage()
        val runs = arrayOf("Corrida ao ar livre", "Maior distância … 10,1 km", "Maior duração … 48 min")
        assertTold(*runs, "Caminhada ao ar livre", "Maior distância … 4,1 km", "Maior duração … 1h 00m")
        // With as many walks as runs, the sport done last comes first.
        val walks = arrayOf("Caminhada ao ar livre", "Maior distância … 4,1 km", "Maior duração … 1h 10m")
        walked(hoursAgo = 48, seconds = 4_200)
        assertTold(*walks, *runs)
        RecordsStore.setCounted(app, ago(200), false)
        assertTold(*walks, "Corrida ao ar livre", "Maior distância … 8,2 km", "Maior duração … 48 min")
    }

    @Test
    fun `a new one stops waiting once its day is over, with the page open`() {
        history()
        store.putDone(ago(5), WALK, seconds = 4_200, metres = 3_000)
        useAtRest()
        openPage()
        assertSees("espera até")
        ScreenClock.millis = { System.currentTimeMillis() + 86_400_000 }
        pass(Duration.ofSeconds(61))
        assertGone("espera até")
        assertTold(
            "Caminhada ao ar livre", "Maior distância … 4,1 km", "Maior duração … 1h 10m",
            "Corrida ao ar livre", "Maior distância … 10,1 km", "Maior duração … 48 min",
        )
    }

    @Test
    fun `it is found by other words`() {
        useAtRest()
        go(Tab.BAND)
        type("Buscar qualquer ajuste", "maior distancia corrida")
        assertRow(NAME, "Desativado")
    }

    @Test
    fun `the records and what the wrist gets of them lead to each other, and don't pile up`() {
        history()
        useAtRest()
        openPage()
        val both = pages()
        assertEquals(2, both.size)
        repeat(2) {
            tap("Recordes Todos os esportes")
            assertSees("Último recorde")
            assertEquals(both.take(1), pages())
            tap(NAME)
            assertSees("Contar meus recordes à pulseira")
            assertEquals(both, pages())
        }
    }

    @Test
    fun `whoever came from Controle is taken back to the page that is open`() {
        history()
        useAtRest()
        go(Tab.BAND)
        tap("O que ela leva")
        tap(NAME)
        assertSees("Contar meus recordes à pulseira")
        val page = pages()
        repeat(2) {
            tap("Recordes Todos os esportes")
            assertSees("Último recorde")
            assertEquals(page + Route.Records, pages())
            tap(NAME)
            assertSees("Contar meus recordes à pulseira")
            assertEquals(page, pages())
        }
    }

    @Test
    fun `with no record in the sports of the band, the page says which they are`() {
        store.putStrength(ago(90), 4_000)
        useAtRest()
        go(Route.Records)
        assertSees("Treino de força")
        assertFalse("${texts()}", sees(NAME))
        go(Tab.BAND)
        tap("O que ela leva")
        tap(NAME)
        assertSees("Ainda não há recorde para enviar")
        assertSees("ciclismo ao ar livre")
        assertTold()
    }

    @After
    fun clock() {
        ScreenClock.millis = System::currentTimeMillis
    }

    private companion object {
        const val RUN = 1
        const val WALK = 2
        const val NAME = "Recordes no pulso"

        /** " ter., 21 de dez." */
        val DAY = Regex(" (Hoje|Ontem|\\p{L}{3}\\., \\d+ de \\p{L}{3,4}\\.( de \\d{4})?)")

        /** For Android's clock in the tests it is 1970, so it writes the year of any day. */
        val YEAR = Regex(" de \\d{4},")
    }
}
