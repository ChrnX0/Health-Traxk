package club.touchtech.openmemeband.ui

import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.SettingOutcome
import club.touchtech.openmemeband.health.LightCalc
import club.touchtech.openmemeband.health.bandNumber
import club.touchtech.openmemeband.health.lightMinutes
import club.touchtech.openmemeband.protocol.features.LightMovementSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The band measures the light and the movement of each minute only when it is told to, and what it measured comes with a sync. */
class LightInUseTest : RealUse() {
    private val kind = SettingKind.LIGHT_AND_MOVEMENT
    private val now = System.currentTimeMillis() / 1000
    private val settings get() = app.features.bandSettings.values.value

    /** Its row in Controle, and the page that it opens. */
    private fun openSwitch() {
        go(Tab.BAND)
        tap("O que ela mede")
        tap("Luz e movimento")
        assertSees("Gasta mais bateria; quanto, ainda não foi medido.")
    }

    private fun turn(on: Boolean) {
        assertTrue("the band didn't say whether it measures them", await { kind in settings })
        flip(0)
        assertTrue("the band wasn't told", await { band.memory.lightAndMovement == on })
        assertTrue("not read back", await { change()?.outcome == SettingOutcome.CONFIRMED && settings[kind]?.let { LightMovementSettings.read(it).enabled } == on })
    }

    private fun change() = app.features.settingMemory.records.value.lastChange(BandSupport.setting(kind))

    /** An hour in a lit room, moving, that began [hours] ago. */
    private fun anHour(hours: Int) = repeat(60) { band.memory.add(now - hours * 3_600 + it * 60, BandMinute(heartRate = 72, light = 320, movement = 2_400)) }

    private fun sync() {
        val syncer = app.features.health.syncer
        val before = syncer.status.value.lastSyncMillis
        assertTrue(syncer.sync(background = false))
        assertTrue("never read: ${syncer.status.value}", await { syncer.status.value.let { !it.running && it.lastSyncMillis != before } })
    }

    /** The light of each minute on the phone that has any. */
    private fun light() = app.features.health.store.lightMinutes(now - 6 * 3_600, now).filter { it.light > 0 || it.movement > 0 }.map { it.light }

    private fun proven() = LightCalc.PROOF in app.features.settingMemory.records.value.proven

    private fun pages(): List<Route> = ViewModelProvider(activity)[Navigator::class.java].stack.toList()

    /** What Controle says of it, name included. */
    private fun row() = texts().firstOrNull { it.startsWith("Luz e movimento") }.orEmpty()

    @Test
    fun `controle says whether it is on, and that nobody has seen it work`() {
        useAtRest()
        go(Tab.BAND)
        tap("O que ela mede")
        assertTrue(row(), await { "Desativado" in row() })
        assertTrue(row(), "em teste" in row())
        band.memory.lightAndMovement = true
        app.features.readAgain()
        assertTrue(row(), await { "Ativado" in row() })
        assertTrue(row(), "em teste" in row())
        app.features.settingMemory.proved(LightCalc.PROOF, app.bandManager.connection.readyAddress!!)
        assertTrue(row(), await { row().isNotEmpty() && "em teste" !in row() })
    }

    @Test
    fun `it is found by other names, and not offered when the band has none of it`() {
        band.refuses += "8/61"
        useAtRest()
        go(Tab.BAND)
        type("Buscar qualquer ajuste", "claridade")
        assertSees("Luz e movimento")
        assertSees("Até agora, sua pulseira não ofereceu este ajuste.")
    }

    @Test
    fun `the band measures them from when it is told to until it is told to stop`() {
        atHour(15)
        useAtRest()
        anHour(hours = 5)
        sync()
        assertEquals("it was never asked to measure them", emptyList<Int>(), light())

        openSwitch()
        turn(on = true)
        assertEquals("the number beside the switch came back as another", 3, band.lightNumber)
        tap("Como funciona")
        val unseen = "Nenhum minuto medido de verdade chegou ainda a este celular."
        assertSees(unseen)
        assertTrue("its yes proves nothing", sees("em teste"))
        anHour(hours = 4)
        sync()
        assertEquals(List(60) { 320 }, light())
        assertGone("em teste")
        assertGone(unseen)

        turn(on = false)
        anHour(hours = 3)
        sync()
        assertEquals("nothing more, and nothing less", 60, light().size)
    }

    @Test
    fun `what another band measured says nothing of this one`() {
        useAtRest()
        val health = app.features.health
        health.syncer.onLight(health.store.bandNumber("AA:BB:CC:DD:EE:77"))
        assertFalse(proven())
        health.syncer.onLight(health.store.bandNumber(app.bandManager.connection.readyAddress!!))
        assertTrue(proven())
    }

    @Test
    fun `the option and what it measured lead to each other, and don't pile up`() {
        useAtRest()
        go(Route.SettingsSub(SettingsPage.LIGHT_MOVEMENT))
        repeat(2) {
            tap("Luz e movimento de cada dia")
            assertSees(OFF)
            assertEquals(listOf(Route.SettingsSub(SettingsPage.LIGHT_MOVEMENT), Route.LightMovement()), pages())
            tap("Medir luz e movimento")
            assertGone(OFF)
            assertEquals(listOf<Route>(Route.SettingsSub(SettingsPage.LIGHT_MOVEMENT)), pages())
        }
        back()
        go(Route.LightMovement(LocalDate.now().minusDays(1)))
        tap("Medir luz e movimento")
        tap("Luz e movimento de cada dia")
        assertSees("Ontem")
        assertEquals(1, pages().size)
    }

    @Test
    fun `an empty day says what is missing, the option or a sync`() {
        band.memory.lightAndMovement = true
        useAtRest()
        go(Route.LightMovement())
        assertSees("Os dados aparecem aqui após a sincronização com a pulseira.")
        assertSees("Medir luz e movimento Ativado")
        band.memory.lightAndMovement = false
        app.features.readAgain()
        assertSees(OFF)
        assertSees("Medir luz e movimento Desativado")
        assertFalse(sees("Os dados aparecem aqui"))
    }

    @Test
    fun `a band that turns it down goes on as it was`() {
        band.refuses += "8/62"
        useAtRest()
        assertTrue("the band didn't say whether it measures them", await { kind in settings })
        app.features.bandSettings.write(kind, LightMovementSettings(true).applyTo(settings.getValue(kind)))
        assertTrue("${change()}", await { change()?.outcome == SettingOutcome.REFUSED })
        assertFalse(band.memory.lightAndMovement)
        assertTrue("the app still says that it is on", await { settings[kind]?.let { LightMovementSettings.read(it).enabled } == false })
    }

    private companion object {
        const val OFF = "A pulseira só mede luz e movimento com a opção abaixo ligada."
    }
}
