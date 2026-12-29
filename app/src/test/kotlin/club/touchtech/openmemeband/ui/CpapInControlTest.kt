package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.airsense.AirSenseTrouble
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.SettingMemory
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.health.cpapSummaries
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The CPAP in Controle, which its nights come from by two ways, the machine itself and the myAir account: what its row says, where it leads, how the
 * search finds it and what becomes of its nights with the sleep that is deleted.
 */
class CpapInControlTest : RealCpap() {
    private fun connection() {
        tap("Controle")
        tap("Conexão e dados")
    }

    private fun row() = texts().firstOrNull { it.startsWith("$NAME ") }.orEmpty()

    private fun assertRow(says: String) {
        val said = await { says in row() }
        assertTrue("no '$says' in '${row()}': ${texts().distinct().take(60)}", said)
    }

    @Test
    fun `it is off until somebody signs in, on the page that says what that risks`() {
        open()
        connection()
        assertRow("Desativado")
        assertTrue(row(), "em teste" in row())
        assertFalse("a switch here would turn it on unexplained", nodes().any { NAME in words(it) && it.config.contains(SemanticsProperties.ToggleableState) })
        tap(NAME)
        assertSees("O caminho não é oficial")
        assertEquals("nobody signed in, and myAir was asked", emptyList<String>(), myAir.asked)
    }

    @Test
    fun `with somebody signed in it is on`() {
        open()
        connection()
        assertRow("Desativado")
        signedIn()
        assertRow("Ativado")
    }

    @Test
    fun `once myAir turns the account down, the row asks for another sign-in`() {
        signedIn()
        myAir.password = "outra"
        readAgain()
        open()
        connection()
        assertRow("Entre de novo para continuar")
        assertFalse(row(), "Ativado" in row())
    }

    @Test
    fun `with no internet for now, there is nothing to do about it here`() {
        signedIn()
        myAir.offline = true
        readAgain()
        open()
        connection()
        assertRow("Ativado")
    }

    @Test
    fun `the seal goes with the first night that goes with one of the band's`() {
        slept(ago = 1)
        open()
        connection()
        signedIn()
        assertRow("Ativado")
        settle(1200)
        assertTrue("a sign-in alone proves nothing", "em teste" in row())
        used(ago = 1)
        readAgain()
        val gone = await { row().isNotEmpty() && "em teste" !in row() }
        assertTrue(row(), gone)
        val another = SettingMemory(app, CoroutineScope(Dispatchers.Unconfined), flowOf("AA:BB:CC:DD:EE:01"))
        assertTrue("and stays away with another band", MyAirSyncer.PROOF in another.records.value.proven)
    }

    @Test
    fun `with the machine paired it is on, whoever is signed in to myAir`() {
        open()
        connection()
        assertRow("Desativado")
        paired()
        assertRow("Ativado")
        signedIn()
        assertRow("Ativado")
        runBlocking { cpap.signOut() }
        settle(1200)
        assertRow("Ativado")
        runBlocking { bed.reader.forget() }
        assertRow("Desativado")
    }

    @Test
    fun `once the machine takes another phone, the row asks to pair it again, also with somebody signed in to myAir`() {
        signedIn()
        paired()
        bed.machine.knows = null
        assertEquals(AirSenseTrouble.FORGOTTEN, readTheMachine())
        open()
        connection()
        assertRow("Pareie de novo para continuar")
        assertFalse(row(), "Ativado" in row())
    }

    @Test
    fun `when the machine only wasn't found there is nothing to do about it here`() {
        paired()
        bed.reach.away = true
        bed.reader.readNow()
        assertTrue(await { bed.reader.state.value.trouble == AirSenseTrouble.NOT_FOUND })
        open()
        connection()
        assertRow("Ativado")
    }

    @Test
    fun `each way has to prove itself, and the seal is there while one that is in use hasn't`() {
        fun assertSealed(sealed: Boolean) {
            val right = await { row().isNotEmpty() && ("em teste" in row()) == sealed }
            assertTrue("${if (sealed) "no" else "a"} seal in '${row()}'", right)
        }
        open()
        connection()
        paired()
        assertRow("Ativado")
        settle(1200)
        assertTrue("a pairing alone proves nothing", "em teste" in row())
        bed.slept(ago = 1)
        assertNull(readTheMachine())
        assertSealed(false)
        signedIn()
        assertSealed(true)
        runBlocking { cpap.signOut() }
        assertSealed(false)
        runBlocking { bed.reader.forget() }
        assertRow("Desativado")
        assertSealed(true)
    }

    @Test
    fun `the search finds it by what people call it`() {
        open()
        tap("Controle")
        for (word in listOf("cpap", "apneia", "airsense", "airsense 11", "resmed", "myair", "máscara", "vazamento")) {
            type("Buscar qualquer ajuste", word)
            val shown = await { row().isNotEmpty() }
            assertTrue("not found by '$word': ${texts()}", shown)
            tap("Limpar")
        }
    }

    /** The page speaks of the sleep, and these nights came from somewhere else. */
    @Test
    fun `whoever deletes their sleep is told that the nights of the CPAP go with it`() {
        val too = "As noites do CPAP do mesmo período também"
        fun asked(of: String, how: String) {
            tap(of)
            tap("Apagar os dados escolhidos")
            assertSees("Apagar $how?")
            settle(600)
        }
        sleptInStages(ago = 1)
        used(ago = 60)
        app.features.health.store.putStrength(System.currentTimeMillis() / 1000 - 7_200, 1_800)
        open()
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        asked("Sono", "1 registro")
        assertFalse("there are none of the last 30 days", sees(too))
        tap("Cancelar")
        used(ago = 1)
        signedIn()
        asked("Treinos", "1 registro")
        assertFalse("the workouts have none", sees(too))
        tap("Cancelar")
        asked("Sono", "2 registros")
        assertSees(too)
        tap("Apagar deste celular")
        assertSees("Registros apagados: 2.")
        fun evenings() = app.features.health.store.cpapSummaries().map { it.evening }
        assertEquals("only the last 30 days", listOf(evening(60)), evenings())
        readAgain()
        assertEquals("they came back", listOf(evening(60)), evenings())
    }

    private companion object {
        const val NAME = "CPAP ResMed"
    }
}
