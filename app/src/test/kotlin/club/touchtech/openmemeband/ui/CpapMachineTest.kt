package club.touchtech.openmemeband.ui

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.provider.Settings
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.airsense.AirSenseInReach
import club.touchtech.openmemeband.airsense.AirSenseTrouble
import club.touchtech.openmemeband.airsense.Mishap
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.health.cpapSummaries
import club.touchtech.openmemeband.health.deleteCpapRange
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The page of the CPAP with an AirSense 11 paired: how its last reading went, what stands in the way of the next one, and how to take it off this phone. */
class CpapMachineTest : RealCpap() {
    private val store get() = app.features.health.store

    private fun page() {
        // Beside the bed before the app opens, or Bluetooth isn't allowed yet.
        bed.machine
        open(height = 7_000)
        go(Route.Cpap)
    }

    /** What the page says right under the button that reads. */
    private fun last(): String = texts().let { it.getOrNull(it.indexOf("Ler agora") + 1) }.orEmpty()

    private fun assertLast(brought: String) {
        val said = await { Regex("Última leitura: .*\\d\\d:\\d\\d · $brought").matches(last()) }
        assertTrue("'${last()}' is not that it brought '$brought'", said)
    }

    /** Whether something on the page turns, as what is being done now does. */
    private fun turns() = nodes().any { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) == ProgressBarRangeInfo.Indeterminate }

    /** What the chart of the last thirty nights says of each, from the oldest on. */
    private fun evenings() = tips("Tempo de uso de cada noite").map { it.substringAfterLast(" · ") }

    /** What it says of last night to a finger, which then lets go of it. */
    private fun lastEvening() = List(2) { touched("Tempo de uso de cada noite", 0.99f) }.first()?.substringAfterLast(" · ")

    // --- how the last reading went ---

    @Test
    fun `the page says what is paired, when it was last read and what that brought`() {
        bed.slept(ago = 2)
        bed.slept(ago = 3)
        paired()
        page()
        assertSees("AirSense 11 AutoSet")
        assertLast("trouxe 2 noites")
        assertFalse("it is paired already", sees("Parear com este celular") || sees("O app myAir deixa de se conectar ao CPAP"))
        tap("Ler agora")
        assertLast("nada de novo")
        bed.slept(ago = 1)
        tap("Ler agora")
        assertLast("trouxe 1 noite")
        assertEquals(listOf("Tempo de uso 7h 30m", "Eventos por hora 0,9"), under(nightNames().first(), 2))
    }

    @Test
    fun `a machine with nothing in its memory yet says so, and not that something went wrong`() {
        paired()
        page()
        assertSees("Nenhuma noite por enquanto")
        assertSees("A memória do CPAP ainda não tem noites com uso.")
        assertNull(emptyCard("Nenhuma noite por enquanto"))
        assertLast("nada de novo")
        assertFalse("${texts()}", sees("Últimos 30 dias") || sees("O CPAP não anotou uso na noite passada"))
    }

    /** The first reading may take minutes, and whoever takes the phone away ends it. */
    @Test
    fun `a reading of many nights says how many are here, and to stay near`() {
        for (ago in 1..40) bed.slept(ago)
        bed.machine.takes = 1_500
        bed.pairing()
        page()
        assertSees("Lendo as noites")
        assertSees("1 de 40 até agora. Deixe o celular perto do CPAP.")
        assertFalse("there is nothing to press meanwhile", sees("Ler agora"))
        bed.machine.takes = 40
        assertLast("trouxe 40 noites")
        assertFalse(sees("Lendo as noites"))
    }

    /** With one night there is nothing to count, and nobody knows yet how long it takes. */
    @Test
    fun `the first reading asks to stay near, however little there is to read`() {
        bed.slept(ago = 1)
        bed.machine.takes = 1_500
        bed.pairing()
        page()
        assertSees("Lendo as noites")
        assertSees("Deixe o celular perto do CPAP")
        assertFalse("there is nothing to press meanwhile", sees("Ler agora"))
        bed.machine.takes = 40
        assertLast("trouxe 1 noite")
        assertFalse(sees("Lendo as noites"))
    }

    @Test
    fun `whoever comes back after a month hears how many nights are here, as the first time`() {
        bed.slept(ago = 40)
        paired()
        page()
        assertLast("trouxe 1 noite")
        for (ago in 1..30) bed.slept(ago)
        bed.machine.takes = 1_500
        tap("Ler agora")
        assertSees("1 de 30 até agora. Deixe o celular perto do CPAP.")
        assertFalse(sees("Ler agora"))
        bed.machine.takes = 40
        assertLast("trouxe 30 noites")
    }

    @Test
    fun `nights that came without their details say so until the rest comes`() {
        for (ago in 1..3) bed.slept(ago)
        bed.machine.mishap = { word -> Mishap.GONE.takeIf { word.startsWith("open TherapyOneMinutePeriodic") } }
        bed.pairing()
        page()
        assertSees("A ligação caiu no meio")
        assertTrue(last(), await { last() == "Faltam os detalhes de 3 noites" })
        // The newest is on top too.
        assertEquals("the nights themselves are here", 4, nightNames().size)
        bed.machine.mishap = { null }
        tap("Ler agora")
        assertLast("trouxe 3 noites")
        assertFalse(sees("A ligação caiu no meio"))
    }

    // --- what stands in the way ---

    @Test
    fun `a machine that doesn't answer is told beside the button, and the nights stay`() {
        bed.slept(ago = 1)
        paired()
        page()
        bed.reach.away = true
        tap("Ler agora")
        assertTrue(last(), await { last() == "Procurando…" })
        assertTrue("it can be pressed for nothing", SemanticsProperties.Disabled in button("Ler agora"))
        pass(Duration.ofSeconds(62))
        assertSees("O CPAP não respondeu")
        assertSees("Confira se ele está na tomada, perto do celular e fora do Modo avião. O app tenta de novo sozinho.")
        assertLast("trouxe 1 noite")
        assertTrue(sees("Tempo de uso 7h 30m"))
        assertFalse("nothing is going on", turns())
        // It stays while the machine is looked for again: the button doesn't move under the finger.
        tap("Ler agora")
        assertTrue(last(), await { last() == "Procurando…" })
        assertTrue(sees("O CPAP não respondeu"))
        assertTrue("nothing shows that it is tried again", turns())
        bed.reach.away = false
        assertGone("O CPAP não respondeu")
        assertLast("nada de novo")
    }

    /** From there on it is over, and whoever still read it would take the phone nearer for nothing. */
    @Test
    fun `what stood in the way goes as soon as the machine is being read`() {
        bed.slept(ago = 1)
        paired()
        page()
        bed.machine.mishap = { word -> Mishap.GONE.takeIf { word == "visit" } }
        tap("Ler agora")
        assertSees("A ligação caiu no meio")
        bed.machine.mishap = { null }
        bed.machine.takes = 1_500
        tap("Ler agora")
        assertTrue(last(), await { last() == "Lendo…" })
        assertFalse(sees("A ligação caiu no meio"))
        assertTrue("it can be pressed for nothing", SemanticsProperties.Disabled in button("Ler agora"))
        bed.machine.takes = 40
        assertLast("nada de novo")
    }

    /** Until the machine answers, nobody has to stay near it: that is told by the banner of a long reading, which has no button beside it. */
    @Test
    fun `a first reading that was cut short is tried again beside what stood in its way`() {
        bed.slept(ago = 1)
        bed.machine.mishap = { word -> Mishap.GONE.takeIf { word == "about" } }
        val pairing = bed.pairing()
        assertTrue("${bed.reader.state.value}", await { pairing.isCompleted && bed.reader.state.value.run { step == null && trouble != null } })
        assertNull("it was read", bed.reader.state.value.readAt)
        page()
        assertSees("A ligação caiu no meio")
        bed.reach.away = true
        tap("Ler agora")
        assertTrue(last(), await { last() == "Procurando…" })
        assertTrue(sees("A ligação caiu no meio"))
        assertFalse("the search is told twice", sees("Procurando o CPAP"))
        bed.machine.mishap = { null }
        bed.reach.away = false
        assertSees("Tempo de uso 7h 30m")
        assertGone("A ligação caiu no meio")
    }

    @Test
    fun `whatever stands in the way is told, and goes once the machine was read`() {
        bed.slept(ago = 1)
        paired()
        page()
        fun answers(how: Mishap?) = { on: Boolean -> bed.machine.mishap = { word -> how.takeIf { on && word == "visit" } } }
        val ways = listOf<Pair<String, (Boolean) -> Unit>>(
            "A ligação caiu no meio" to answers(Mishap.GONE),
            "O app não entendeu o CPAP" to answers(Mishap.SILENCE),
            "O CPAP está em uso" to { bed.machine.treating = it },
            "A data do CPAP está errada" to { on -> bed.machine.clock = { Instant.now().minus(Duration.ofDays(if (on) 3 else 0)) } },
            "Este não é um AirSense 11" to { on -> bed.reach.shows = { if (on) emptyList() else bed.reach.services() } },
        )
        val inks = mutableMapOf<String, Color>()
        for ((says, happens) in ways) {
            happens(true)
            tap("Ler agora")
            assertSees(says)
            inks[says] = colour(says)
            assertTrue("the night went away with '$says'", sees("Tempo de uso 7h 30m"))
            happens(false)
            tap("Ler agora")
            assertGone(says)
        }
        assertLast("nada de novo")
        val wrong = inks.getValue("A ligação caiu no meio")
        assertEquals("nothing is wrong with a machine that does its work", listOf("O CPAP está em uso"), inks.filterValues { it != wrong }.keys.toList())
    }

    @Test
    fun `with Bluetooth off the button has Android ask for it, and a no is told`() {
        bed.slept(ago = 1)
        paired()
        page()
        shadowOf(AirSenseInReach.adapter).setEnabled(false)
        forgetWhatWasOpened()
        tap("Ler agora")
        val asked = shadowOf(activity).nextStartedActivityForResult
        assertEquals(BluetoothAdapter.ACTION_REQUEST_ENABLE, asked?.intent?.action)
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_CANCELED, null)
        assertSees("Bluetooth desligado")
        tap("Ler agora")
        val again = shadowOf(activity).nextStartedActivityForResult
        shadowOf(AirSenseInReach.adapter).setEnabled(true)
        shadowOf(activity).receiveResult(again.intent, Activity.RESULT_OK, null)
        assertGone("Bluetooth desligado")
        assertLast("nada de novo")
    }

    /** It keeps one phone. Whoever pairs the myAir app again takes the place of this one. */
    @Test
    fun `a machine that was paired with another app since is paired again from here`() {
        bed.slept(ago = 1)
        paired()
        page()
        bed.machine.knows = null
        tap("Ler agora")
        assertSees("O aparelho está pareado com outro app")
        assertGone("Ler agora")
        assertTrue(sees("Tempo de uso 7h 30m"))
        assertTrue("until when the nights are here: ${texts()}", texts().any { Regex("Última leitura: .*\\d\\d:\\d\\d · trouxe 1 noite").matches(it) })
        tap("Parear de novo")
        assertOnSheet("Parear o CPAP")
        tap("Procurar")
        assertCodeAsked()
        send()
        assertClosed()
        assertGone("O aparelho está pareado com outro app")
        assertLast("nada de novo")
    }

    @Test
    fun `a machine that the myAir app of this phone has is told with the way to stop that app`() {
        bed.slept(ago = 1)
        paired()
        page()
        bed.heldByMyAir()
        tap("Ler agora")
        pass(Duration.ofSeconds(62))
        assertSees("Outro app deste celular está com o CPAP")
        forgetWhatWasOpened()
        tap("Abrir os ajustes do myAir")
        val opened = shadowOf(activity).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened?.action)
        assertEquals("package:com.resmed.myair", opened?.dataString)
    }

    // --- its clock ---

    @Test
    fun `a clock that is off is told, and by how much`() {
        fun off(minutes: Long) {
            bed.machine.clock = { Instant.now().plus(Duration.ofMinutes(minutes)) }
        }
        bed.slept(ago = 1)
        off(25)
        paired()
        page()
        assertSees("O relógio do CPAP está 25 min adiantado")
        off(-90)
        tap("Ler agora")
        assertSees("O relógio do CPAP está 1h 30m atrasado")
        // As much as somebody who sets a clock by hand is off.
        off(5)
        tap("Ler agora")
        assertGone("O relógio do CPAP está")
        // So far off that nothing is taken from it, there are no hours that the app puts right.
        off(3 * 24 * 60)
        tap("Ler agora")
        assertSees("A data do CPAP está errada")
        assertFalse(sees("O relógio do CPAP está"))
        bed.machine.treating = true
        tap("Ler agora")
        assertSees("O CPAP está em uso")
        assertFalse(sees("O relógio do CPAP está"))
    }

    // --- the evenings without a night ---

    @Test
    fun `last night without the CPAP is told as that, once the machine was read after it`() {
        bed.slept(ago = 2)
        paired()
        page()
        assertSees("O CPAP não anotou uso na noite passada")
        // Over by any hour of today.
        bed.slept(ago = 0, "23:00" to 60)
        tap("Ler agora")
        assertGone("O CPAP não anotou uso na noite passada")
        assertTrue(sees("Tempo de uso 1h 00m"))
    }

    /** It takes the machine about a minute, and whoever has just taken the mask off did use it. */
    @Test
    fun `right after they get up nobody is told that they slept without it`() {
        bed.slept(ago = 2)
        paired()
        page()
        assertSees("O CPAP não anotou uso na noite passada")
        assertEquals("sem uso", lastEvening())
        // By any hour of today, the last reading was before last night was over.
        bed.goBy(24 * 60)
        bed.getUp()
        assertSees("A noite passada ainda não chegou")
        assertTrue(sees("O CPAP leva cerca de um minuto para guardá-la. O app procura de novo sozinho."))
        assertFalse(sees("O CPAP não anotou uso na noite passada"))
        assertEquals("sem registro do CPAP", lastEvening())
        val visits = bed.machine.visits
        bed.later(minutes = 7)
        assertTrue("nobody looked again", await { bed.machine.visits > visits })
        assertSees("O CPAP não anotou uso na noite passada")
        assertFalse(sees("A noite passada ainda não chegou"))
        assertEquals("sem uso", lastEvening())
    }

    @Test
    fun `what is said of last night stays while the details of another one come`() {
        bed.slept(ago = 2)
        paired()
        page()
        assertSees("O CPAP não anotou uso na noite passada")
        bed.slept(ago = 3)
        bed.machine.takes = 1_500
        tap("Ler agora")
        assertTrue("${bed.reader.state.value}", await { bed.reader.state.value.left == 1 })
        settle(500)
        assertTrue("${texts()}", sees("O CPAP não anotou uso na noite passada"))
        assertEquals("it was read too soon", 1, bed.reader.state.value.left)
        bed.machine.takes = 40
        assertLast("trouxe 1 noite")
        assertTrue(sees("O CPAP não anotou uso na noite passada"))
    }

    @Test
    fun `a reading from before last night was over doesn't say that it had no use`() {
        bed.slept(ago = 2)
        paired()
        bed.goBy(24 * 60)
        bed.reach.away = true
        page()
        assertTrue(last(), await { last() == "Procurando…" })
        assertFalse(sees("O CPAP não anotou uso na noite passada"))
        pass(Duration.ofSeconds(62))
        assertSees("O CPAP não respondeu")
        assertFalse(sees("O CPAP não anotou uso na noite passada"))
    }

    @Test
    fun `the machine knows better than the account whether last night had any use`() {
        used(ago = 2)
        signedIn()
        bed.slept(ago = 2)
        paired()
        page()
        assertSees("O CPAP não anotou uso na noite passada")
        assertFalse(sees("A noite passada não está no myAir"))
        // Not read since: then all there is to go by is the account.
        bed.goBy(24 * 60)
        assertSees("A noite passada não está no myAir")
        assertFalse(sees("O CPAP não anotou uso na noite passada"))
    }

    /** The machine told of each evening from its first one on, so there nobody has to guess. */
    @Test
    fun `an evening that the machine told of and has no night was one without the CPAP, and of any other nobody knows`() {
        listOf(1, 4, 6).forEach { bed.slept(it) }
        paired()
        val gone = evening(4)
        assertEquals(1, store.deleteCpapRange(gone.atTime(22, 0).atZone(here).toEpochSecond(), gone.atTime(23, 30).atZone(here).toEpochSecond()))
        store.notifyChanged()
        page()
        val lastNight = MyAirSyncer.lastNight(ZonedDateTime.now(here))
        val expected = (29L downTo 0L).map { lastNight.minusDays(it) }.map { day ->
            when {
                day == evening(1) || day == evening(6) -> "7h 30m"
                day == gone || day < evening(6) -> "sem registro do CPAP"
                else -> "sem uso"
            }
        }
        assertEquals(expected, evenings())
    }

    /** It was read three days ago. What it noted since, if anything, is still only there. */
    @Test
    fun `evenings since the last reading aren't told as nights without the CPAP`() {
        bed.slept(ago = 5)
        paired()
        bed.goBy(3 * 24 * 60)
        bed.reach.away = true
        page()
        val lastNight = MyAirSyncer.lastNight(ZonedDateTime.now(here))
        val expected = (29L downTo 0L).map { lastNight.minusDays(it) }.map { day ->
            when {
                day == evening(5) -> "7h 30m"
                day < evening(5) || day > lastNight.minusDays(3) -> "sem registro do CPAP"
                else -> "sem uso"
            }
        }
        assertEquals(expected, evenings())
    }

    /** They are in the machine's memory still, and one of them was last night. */
    @Test
    fun `nights that the person deleted aren't told as nights without the CPAP`() {
        // Over by any hour of today, and last night from five in the morning on.
        bed.slept(ago = 0, "23:00" to 60)
        bed.slept(ago = 1)
        bed.slept(ago = 2)
        paired()
        fun delete(from: Long) {
            store.deleteCpapRange(from, Instant.now().epochSecond)
            store.notifyChanged()
        }
        delete(evening(1).atTime(12, 0).atZone(here).toEpochSecond())
        page()
        assertLast("trouxe 3 noites")
        assertEquals("the one that was left, on top and in the list", 2, nightNames().size)
        assertFalse(sees("O CPAP não anotou uso na noite passada"))
        delete(0)
        assertSees("Nenhuma noite por enquanto")
        assertSees("O app procura as novas quando você acorda, quando abre o app e a cada poucas horas.")
        assertFalse(sees("A memória do CPAP ainda não tem noites"))
    }

    // --- the account beside it ---

    @Test
    fun `with both ways on there is one night, the machine's numbers and one button that reads both`() {
        used(ago = 1)
        bed.slept(ago = 1)
        signedIn()
        paired()
        page()
        assertEquals(listOf("Tempo de uso 7h 30m", "Eventos por hora 0,9"), under(nightNames().first(), 2))
        assertSees(myAir.email)
        assertEquals("${texts()}", 1, texts().count { it == "Ler agora" })
        assertTrue("when the account was read: ${texts()}", texts().any { it.startsWith("${myAir.email} Última leitura: ") })
        val visits = bed.machine.visits
        myAir.asked.clear()
        tap("Ler agora")
        assertLast("nada de novo")
        assertEquals(visits + 1, bed.machine.visits)
        assertTrue("myAir wasn't asked", await { myAir.asked.isNotEmpty() })
        assertEquals(1, store.cpapSummaries().size)
    }

    @Test
    fun `what stands in the way of each is told, and one button tries both again`() {
        used(ago = 1)
        bed.slept(ago = 1)
        signedIn()
        paired()
        page()
        myAir.offline = true
        bed.machine.mishap = { word -> Mishap.GONE.takeIf { word == "visit" } }
        tap("Ler agora")
        assertSees("Sem resposta do myAir")
        assertSees("A ligação caiu no meio")
        assertFalse("two buttons for one thing", sees("Tentar de novo"))
        myAir.offline = false
        bed.machine.mishap = { null }
        tap("Ler agora")
        assertGone("Sem resposta do myAir")
        assertGone("A ligação caiu no meio")
    }

    /** Asked again it would only say no again. */
    @Test
    fun `a machine that has to be paired again leaves the button to the account`() {
        used(ago = 1)
        bed.slept(ago = 1)
        signedIn()
        paired()
        bed.slept(ago = 2)
        bed.machine.mishap = { word -> Mishap.GONE.takeIf { word.startsWith("open TherapyOneMinutePeriodic") } }
        assertEquals(AirSenseTrouble.LOST, readTheMachine())
        bed.machine.mishap = { null }
        bed.machine.knows = null
        assertEquals(AirSenseTrouble.FORGOTTEN, readTheMachine())
        page()
        assertSees("Parear de novo")
        // What the machine brought, and what it still has, is nothing that this button changes.
        assertTrue("'${last()}' is not of the account", await { Regex("Última leitura: .*\\d\\d:\\d\\d").matches(last()) })
        val visits = bed.machine.visits
        myAir.asked.clear()
        // Whoever looked for it would do that for a minute.
        bed.reach.away = true
        tap("Ler agora")
        assertTrue("myAir wasn't asked", await { myAir.asked.isNotEmpty() })
        assertNull("it is looked for in vain", bed.reader.state.value.step)
        read()
        assertEquals("the machine was asked for nothing", visits, bed.machine.visits)
    }

    @Test
    fun `once the machine is paired the account is optional, and folded away`() {
        bed.slept(ago = 1)
        paired()
        page()
        assertSees("Opcional: acrescenta a nota da ResMed")
        assertFalse(sees("Entrar na conta do myAir"))
        tap("Conta do myAir")
        assertSees("O caminho não é oficial")
        rotate()
        assertSees("Entrar na conta do myAir")
        tap("Entrar na conta do myAir")
        assertOnSheet("Entrar no myAir")
    }

    // --- taking it off this phone ---

    @Test
    fun `forgetting the machine asks first, and leaves its nights`() {
        bed.slept(ago = 1)
        paired()
        page()
        assertFalse("they would come back at the next reading", sees("Apagar as noites do CPAP"))
        assertEquals("the button stands in the middle of the page", 20f, beginsAt("Esquecer o aparelho"), 0.5f)
        tap("Esquecer o aparelho")
        assertSees("Para ler de novo será preciso parear outra vez. As noites que já vieram continuam aqui.")
        tap("Cancelar")
        assertGone("Para ler de novo será preciso parear outra vez")
        assertTrue(bed.reader.state.value.paired)
        tap("Esquecer o aparelho")
        tap("Esquecer")
        assertGone("Esquecer o aparelho")
        assertFalse(bed.reader.state.value.paired)
        listOf("Tempo de uso 7h 30m", "Parear com este celular", "Entrar na conta do myAir", "Apagar as noites do CPAP").forEach(::assertSees)
        assertEquals(listOf<LocalDate>(evening(1)), store.cpapSummaries().map { it.evening })
    }

    // --- what is said about it ---

    @Test
    fun `the seal stays until each way that is on has shown a night that adds up`() {
        used(ago = 1)
        bed.slept(ago = 1)
        page()
        assertSees("em teste")
        paired()
        assertGone("em teste")
        signedIn()
        assertSees("em teste")
    }

    @Test
    fun `how it works speaks of the ways that are on`() {
        used(ago = 1)
        bed.slept(ago = 1)
        paired()
        page()
        tap("Como funciona")
        assertSees("A chave que abre o CPAP fica só neste celular")
        assertSees("O app só lê: não muda nada no CPAP, na terapia nem na conta do myAir.")
        assertFalse(sees("O e-mail e a senha ficam só neste celular"))
        assertFalse("a night that adds up is the proof", sees("Nenhum aparelho de verdade provou"))
        signedIn()
        assertSees("O e-mail e a senha ficam só neste celular")
        assertSees("Nenhuma conta de verdade provou ainda que ele lê certo.")
        assertTrue(sees("A chave que abre o CPAP fica só neste celular"))
    }

    @Test
    fun `a screen reader hears by itself how a reading goes and how it ended`() {
        fun told() = nodes().filter { SemanticsProperties.LiveRegion in it.config }.flatMap(::all).map(::words)
        bed.slept(ago = 1)
        paired()
        page()
        assertTrue("${told()}", await { told().any { it.startsWith("Última leitura") } })
        bed.reach.away = true
        tap("Ler agora")
        assertTrue("${told()}", await { "Procurando…" in told() })
        pass(Duration.ofSeconds(62))
        assertTrue("${told()}", await { told().any { "O CPAP não respondeu" in it } })
    }
}
