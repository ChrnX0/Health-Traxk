package club.touchtech.openmemeband.ui

import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.SettingOutcome
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The band asks by itself whether to fill in the sleep diary, every day at the hours that are chosen here. */
class DiaryReminderInUseTest : LitDays() {
    private val question get() = band.sleepQuestion
    private val page = Route.SettingsSub(SettingsPage.DIARY_REMINDER)
    private fun change() = app.features.settingMemory.records.value.lastChange(BandSupport.setting(SettingKind.SLEEP_DIARY_REMINDER))

    /** The page of a band that asks at these [times], or that doesn't ask but has them. */
    private fun openPage(vararg times: Pair<Int, Int>, on: Boolean = times.isNotEmpty()) {
        question.on = on
        question.times = times.toList()
        useAtRest()
        go(page)
        assertSees("Perguntar no pulso")
    }

    private fun isOn(): Boolean = find("Perguntar no pulso") { SemanticsProperties.ToggleableState in it.config }.config[SemanticsProperties.ToggleableState] == ToggleableState.On

    /** The hours on the page, from the top. */
    private fun hours() = texts().filter { Regex("\\d\\d:\\d\\d").matches(it) }

    private fun assertHours(vararg times: String) {
        await { hours() == times.toList() }
        assertEquals("${texts()}", times.toList(), hours())
    }

    /** What the band does from now on, whether the phone is there or not. */
    private fun assertAsks(vararg times: Pair<Int, Int>) {
        await { question.on && question.times == times.toList() }
        assertEquals("the band. The app says ${app.bandManager.log.value.takeLast(12)}", true to times.toList(), question.on to question.times)
        assertTrue("not read back: ${change()}", await { change()?.outcome == SettingOutcome.CONFIRMED })
    }

    /** Turns the hands of the clock that is open. */
    private fun pick(hour: Int, minute: Int) {
        tap("$hour horas")
        tap("$minute minutos")
        tap("OK")
    }

    private fun add(hour: Int, minute: Int) {
        tap("Adicionar horário")
        pick(hour, minute)
    }

    /** Four nights, the last one over today, from which one got up at 06:40. */
    private fun upAtTwentyToSeven() = (0L..3).forEach { back -> slept(at(23, date = today.minusDays(back + 1)), at(6, 40, today.minusDays(back)), light = null) }

    private fun pages(): List<Route> = ViewModelProvider(activity)[Navigator::class.java].stack.toList()

    @Test
    fun `turned on for the first time it asks half an hour after one mostly gets up`() {
        atHour(12)
        upAtTwentyToSeven()
        openPage()
        assertHours()
        flip(0)
        assertAsks(7 to 10)
        assertHours("07:10")
        assertTrue(isOn())
    }

    @Test
    fun `it asks at eight while the nights are too few to say when one gets up`() {
        openPage()
        flip(0)
        assertAsks(8 to 0)
        assertHours("08:00")
    }

    @Test
    fun `hours are added, moved and taken away, and the last one has no way out but the switch`() {
        openPage(7 to 30)
        assertHours("07:30")
        assertEquals("what a screen reader says of it", "Escolha um horário", find("07:30") { SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].label)
        assertFalse("the only one", sees("Remover"))
        add(21, 0)
        assertAsks(7 to 30, 21 to 0)
        tap("07:30")
        pick(22, 15)
        assertAsks(21 to 0, 22 to 15)
        assertHours("21:00", "22:15")
        tap("Remover 22:15")
        assertAsks(21 to 0)
        assertHours("21:00")
        assertFalse(sees("Remover"))
    }

    @Test
    fun `the clock opens at the hour that is moved, and at the next one for a new hour`() {
        openPage(7 to 30, 21 to 45)
        tap("21:45")
        tap("OK")
        assertHours("07:30", "21:45")
        tap("Adicionar horário")
        tap("OK")
        assertAsks(7 to 30, 21 to 45, 22 to 45)
        tap("Remover 07:30")
        tap("Remover 21:45")
        tap("22:45")
        pick(23, 30)
        tap("Adicionar horário")
        tap("OK")
        assertAsks(0 to 30, 23 to 30)
    }

    @Test
    fun `an hour that is there already isn't sent again`() {
        openPage(7 to 30, 21 to 0)
        fun writes() = band.commands.count { it == "8/69" }
        tap("Adicionar horário")
        tap("Cancelar")
        add(7, 30)
        tap("07:30")
        tap("OK")
        settle(1_000)
        assertEquals(0, writes())
        tap("07:30")
        pick(21, 0)
        assertAsks(21 to 0)
        assertEquals("two at one hour are one", 1, writes())
        assertHours("21:00")
    }

    @Test
    fun `turned off and on again it asks at the hours it had`() {
        atHour(12)
        upAtTwentyToSeven()
        openPage(7 to 30, 21 to 0)
        flip(0)
        assertTrue(await { !question.on })
        assertHours()
        assertFalse(sees("Adicionar horário"))
        assertTrue(await { change()?.outcome == SettingOutcome.CONFIRMED })
        flip(0)
        assertAsks(7 to 30, 21 to 0)
        assertHours("07:30", "21:00")
    }

    @Test
    fun `there is room for twelve`() {
        val eleven = (6..16).map { it to 0 }.toTypedArray()
        openPage(*eleven)
        assertFalse(sees("A pulseira guarda até"))
        add(20, 30)
        assertAsks(*eleven, 20 to 30)
        assertSees("A pulseira guarda até 12 horários.")
        assertFalse(sees("Adicionar horário"))
        tap("Remover 06:00")
        assertSees("Adicionar horário")
        assertFalse(sees("A pulseira guarda até"))
    }

    @Test
    fun `a band that asks and tells no hour is given one`() {
        openPage(on = true)
        assertTrue(isOn())
        assertHours()
        tap("Adicionar horário")
        tap("OK")
        assertAsks(8 to 0)
    }

    @Test
    fun `it is off in Controle until it is turned on there, and then the row says when it asks`() {
        useAtRest()
        go(Tab.BAND)
        assertRow(NAME, "Desativado")
        assertRow(NAME, "em teste")
        find(NAME) { SemanticsProperties.ToggleableState in it.config }.config[SemanticsActions.OnClick].action!!()
        assertAsks(8 to 0)
        assertRow(NAME, "08:00")
        assertTrue(row(NAME), await { "em teste" !in row(NAME) })
        assertTells(true, "07:30, 21:05", 21 to 5, 7 to 30)
        assertTells(false, "Desativado", 21 to 5, 7 to 30)
        assertTells(true, "Ativado")
        // By its name alone it would be the switch.
        tap("$NAME Ativado")
        assertEquals(listOf<Route>(page), pages())
    }

    /** What the row in Controle says of a band that asks or not, and at these [times]. */
    private fun assertTells(on: Boolean, says: String, vararg times: Pair<Int, Int>) {
        question.on = on
        question.times = times.toList()
        app.features.readAgain()
        assertRow(NAME, says)
    }

    @Test
    fun `it is found by other words, and not offered by a band that has none of it`() {
        band.refuses += "8/63"
        useAtRest()
        go(Tab.BAND)
        assertFalse(sees(NAME))
        type("Buscar qualquer ajuste", "como dormi")
        assertSees(NAME)
        assertSees("Até agora, sua pulseira não ofereceu este ajuste.")
        go(Route.SettingsSub(SettingsPage.SLEEP_TRACKING))
        assertSees("Celular na hora de dormir")
        assertFalse(sees(NAME))
    }

    @Test
    fun `the seal goes once the band says back what it was asked, and what nobody can know stays said`() {
        openPage()
        assertSees("em teste")
        flip(0)
        assertAsks(8 to 0)
        assertGone("em teste")
        tap("Como funciona")
        assertSees("não tem como saber se a pergunta apareceu")
    }

    @Test
    fun `each change is in the history and can be undone`() {
        openPage(7 to 30)
        app.features.settingMemory.clearChanges()
        add(21, 0)
        assertAsks(7 to 30, 21 to 0)
        go(Route.ControlHistory)
        assertSees(NAME)
        assertSees("07:30 → 07:30, 21:00")
        tap("Desfazer")
        assertAsks(7 to 30)
        assertSees("07:30, 21:00 → 07:30")
    }

    @Test
    fun `a band that turns it down goes on as it was, and the page says so`() {
        band.refuses += "8/69"
        openPage()
        flip(0)
        assertSees("A pulseira recusou")
        assertFalse(question.on)
        assertTrue(await { !isOn() })
        assertHours()
    }

    @Test
    fun `away from the band the page still says when it asks`() {
        openPage(7 to 30, 21 to 0)
        assertHours("07:30", "21:00")
        band.disconnect()
        assertSees("$NAME: 07:30, 21:00")
        assertFalse("nothing here can be changed now", nodes().any { SemanticsProperties.ToggleableState in it.config } || sees("Adicionar horário") || sees("Remover"))
    }

    @Test
    fun `the diary and its reminder lead to each other, and don't pile up`() {
        atHour(12)
        upAtTwentyToSeven()
        useAtRest()
        val night = Route.Sleep(today)
        go(night)
        tap("Adicionar detalhes")
        repeat(2) {
            tap("Lembrar no pulso")
            assertSees("Perguntar no pulso")
            assertEquals(listOf(night, page), pages())
            tap("Preencher o diário")
            assertSees("Como você se sentiu ao acordar?")
            assertEquals(listOf<Route>(night), pages())
        }
        back()
        val tracking = Route.SettingsSub(SettingsPage.SLEEP_TRACKING)
        go(tracking)
        tap(NAME)
        assertSees("Perguntar no pulso")
        repeat(2) {
            tap("Preencher o diário")
            tap("Adicionar detalhes")
            assertEquals(listOf(tracking, page, Route.Sleep()), pages())
            tap("Lembrar no pulso")
            assertSees("Perguntar no pulso")
            assertEquals(listOf(tracking, page), pages())
        }
    }

    @Test
    fun `the diary doesn't offer what the band has none of`() {
        band.refuses += "8/63"
        atHour(12)
        upAtTwentyToSeven()
        useAtRest()
        go(Route.Sleep())
        tap("Adicionar detalhes")
        assertSees("Adicionar etiqueta no diário")
        assertFalse(sees("Lembrar no pulso"))
    }

    @Test
    fun `its hours are written as the phone writes them`() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        try {
            openPage(7 to 30, 21 to 5)
            assertSees("7:30 AM")
            assertSees("Remover 9:05 PM")
            go(Tab.BAND)
            assertRow(NAME, "7:30 AM, 9:05 PM")
        } finally {
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        }
    }

    private companion object {
        const val NAME = "Lembrete do diário de sono"
    }
}
