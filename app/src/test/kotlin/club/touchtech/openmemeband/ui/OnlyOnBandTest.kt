package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.control.OnlyOnBand
import club.touchtech.openmemeband.ui.control.WristMenu
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Brightness, how long the screen stays lit, Do not disturb, finding workouts by itself: no message from the phone changes them on a Band 10
 * (3.2.7). Whoever looks for them in the app is told where they are on the wrist, by the names that the band's own menu has.
 */
class OnlyOnBandTest : RealUse() {
    private fun search(word: String) {
        type("Buscar qualquer ajuste", word)
        settle(600)
    }

    private fun told(id: Int) = app.getString(id).replace('\u00a0', ' ')

    private val top get() = ViewModelProvider(activity)[Navigator::class.java].top

    /** A list also holds a card just out of sight. */
    private fun inSight(text: String) = nodes().any { text in words(it) && it.boundsInRoot.height > 0 }

    @Test
    fun `each is found by the words that people use, with the way to it on the wrist`() {
        use()
        tap("Controle")
        val ways = listOf(
            Triple("trocar mostrador sem querer", "Pressionar e segurar a tela", "Tela inicial → Tela da pulseira → Pressionar e segurar a tela"),
            Triple("fones de ouvido", "Xiaomi Smart Hub", "Tela inicial → Centro de controle → Xiaomi Smart Hub"),
            Triple("luminosidade", "Brilho", "Tela → Brilho"),
            Triple("tempo da tela apagar", "Bloqueio automático", "Tela → Bloqueio automático"),
            Triple("manter a tela acesa", "Ligar tela por", "Tela → Ligar tela por"),
            Triple("mão na tela", "Cobrir para suspender", "Tela → Cobrir para suspender"),
            Triple("vibrar mais forte", "Intensidade da vibração", "Vibração → Intensidade da vibração"),
            Triple("vibra ao deslizar", "Vibração do sistema", "Vibração → Vibração do sistema"),
            Triple("perturbe reunião", "Não perturbe", "Configurações do Não perturbe → Não perturbe"),
            Triple("reconhecer treino", "Detecção automática", "Detecção automática"),
            Triple("esqueci de encerrar o treino", "Lembretes de fim de treino", "Detecção automática → Lembretes de fim de treino"),
            Triple("transmitir batimento", "Compartilhar FC", "Compartilhar FC"),
            Triple("acordar a tela com um toque", "Método de acionamento", "Preferências → Método de acionamento"),
            Triple("travar a tela", "Bloquear tela", "Preferências → Bloquear tela"),
            Triple("poupar bateria", "Economia de bateria", "Bateria → Economia de bateria"),
            Triple("bateria acaba rápido", "Otimização", "Bateria → Otimização"),
            Triple("a pulseira travou", "Reiniciar", "Sistema → Reiniciar"),
            Triple("desligar no avião", "Desligar", "Sistema → Desligar"),
            Triple("trocar de celular", "Conectar novo telefone", "Sistema → Conectar novo telefone"),
        )
        // The other three have a name in the app already: see the next test.
        assertEquals(OnlyOnBand.entries.map { told(it.row) } - setOf("Levantar para ligar tela", "Tela sempre ativa", "Modo sono"), ways.map { it.second })
        for ((word, name, way) in ways) {
            search(word)
            assertRow(name, "Só na pulseira: ")
            assertTrue("$word: ${row(name)}", row(name).endsWith("Só na pulseira: Configurações → $way"))
            tap("Limpar")
        }
    }

    @Test
    fun `what other bands take from the phone says where it is on this one, once`() {
        use()
        tap("Controle")
        for ((word, name, way) in listOf(
            Triple("girar o pulso", "Levantar para ativar", "Tela → Levantar para ligar tela"),
            Triple("sempre ativa", "Tela sempre ativa", "Tela → Tela sempre ativa"),
            Triple("hora de dormir", "Programar modo Sono", "Configurações do Não perturbe → Modo sono"),
            Triple("noturno", "Modo noturno", "Configurações do Não perturbe → Não perturbe"),
        )) {
            search(word)
            assertRow(name, "Só na pulseira: Configurações → $way")
            assertEquals("$word: ${texts()}", 1, texts().count { "Configurações → $way" in it })
            tap("Limpar")
        }
        search("noturno")
        assertRow("Modo noturno", "A Band 10 não tem modo noturno")
        tap("Limpar")
        search("girar o pulso")
        assertRow("Levantar para ativar", "A Band 10 não aceita isso pelo celular")
        tap("Levantar para ativar")
        assertEquals(Route.OnlyOnBand(WristMenu.DISPLAY), top)
    }

    @Test
    fun `what the app sets itself comes before what only the band does`() {
        useAtRest()
        tap("Controle")
        for ((word, ours, theirs) in listOf(
            Triple("vibração", "Vibração por tipo de aviso", "Intensidade da vibração"),
            Triple("não perturbe", "Respeitar o modo Não perturbe", "Não perturbe"),
        )) {
            search(word)
            assertRow(ours, "")
            assertRow(theirs, "Só na pulseira")
            assertTrue("$word: ${texts()}", texts().indexOf(row(ours)) < texts().indexOf(row(theirs)))
            tap("Limpar")
        }
    }

    @Test
    fun `the names of the band's menu also find what the app changes itself`() {
        useAtRest()
        tap("Controle")
        for ((word, ours) in listOf(
            "modos de corrida" to "Modo de uso",
            "modo calçado" to "Modo de uso",
            "modo cordão" to "Modo de uso",
            "widgets" to "Widgets",
            "vibração personalizada" to "Vibração por tipo de aviso",
            "notificar telefone bloqueado" to "Só com o celular bloqueado",
            "notificar utilizando" to "Só com a pulseira no corpo",
            "redefinir" to "Apagar e desvincular",
        )) {
            search(word)
            assertTrue("$word: ${texts()}", await { row(ours).isNotEmpty() })
            assertFalse("$word: ${row(ours)}", "Só na pulseira" in row(ours))
            tap("Limpar")
        }
    }

    @Test
    fun `erasing the band is found too, and still asks for the word`() {
        useAtRest()
        tap("Controle")
        search("restaurar de fábrica")
        assertRow("Apagar e desvincular", "Conexão")
        tap("Apagar e desvincular")
        tap("Cancelar")
        assertFalse(asks())
        tap("Apagar e desvincular")
        assertTrue("${texts()}", asks())
        assertEquals(emptyList<String>(), band.commands.filter { it == "2/0" })
        type("Digite APAGAR", "apagar")
        tap("Apagar pulseira")
        assertTrue(await { "2/0" in band.commands })
        assertSees("Comando enviado")
        assertFalse(asks())
        // Nor does it ask again of the next band.
        band.connect()
        assertTrue(await { app.bandManager.connection.isReady })
        settle(1500)
        assertFalse("${texts()}", asks())
        // The app has let go of its band, so nothing in it ends this connection.
        band.disconnect(LinkState.Idle)
    }

    @Test
    fun `the band can't be erased from the search while it is away`() {
        useAtRest()
        tap("Controle")
        search("apagar pulseira")
        tap("Apagar e desvincular")
        assertTrue("${texts()}", asks())
        band.carryAway()
        assertTrue(await { !app.bandManager.connection.isReady })
        assertTrue("the question stays: ${texts()}", await { !asks() })
        assertRow("Apagar e desvincular", "Conecte para apagar")
        assertTrue("it can still be tapped", nodes().none { "Conecte para apagar" in words(it) && SemanticsActions.OnClick in it.config })
    }

    private fun asks() = inFront().any { "Digite APAGAR" in words(it) }

    @Test
    fun `the page has them all, in the order of the band's own menu`() {
        use()
        tap("Controle")
        tap("Tela e aparência")
        tap("Só na pulseira")
        assertSees("No pulso, abra Configurações")
        val seen = texts()
        val lines = listOf("Tela inicial", "Tela", "Vibração", "Configurações do Não perturbe", "Detecção automática", "Compartilhar FC", "Preferências", "Bateria", "Sistema")
        val places = lines.map { seen.indexOf(it) }
        assertTrue("a heading is missing: ${lines.zip(places)}", -1 !in places)
        assertEquals(places.sorted(), places)
        assertEquals(lines, WristMenu.entries.map { told(it.title) })
        // Each under its heading and before the next one, one after the other.
        val things = OnlyOnBand.entries.map { thing -> seen.indexOfFirst { it.startsWith(told(thing.row) + " ") && it.endsWith(told(thing.what)) } }
        for ((thing, at) in OnlyOnBand.entries.zip(things)) {
            assertTrue("$thing is at $at: $seen", at > places[thing.menu.ordinal] && at < (places.getOrNull(thing.menu.ordinal + 1) ?: seen.size))
        }
        assertEquals(things.sorted(), things)
        assertTrue(seen.any { it.startsWith("Pressionar e segurar a tela Dentro de Tela da pulseira ") })
        assertTrue(seen.any { it.startsWith("Xiaomi Smart Hub Dentro de Centro de controle ") })
        // What the menu has besides, and the app sets.
        assertSees("Deste mesmo menu, o app já muda")
    }

    @Test
    fun `what was found opens the page at its line of the menu`() {
        open(height = 800) // with no band yet: the app is made for a Band 10
        tap("Controle")
        search("travou")
        tap("Reiniciar")
        assertTrue("${texts()}", inSight("Nada é medido até ela ser ligada de novo"))
        assertFalse("the page began at its top", inSight("No pulso, abra Configurações"))
    }

    @Test
    fun `each line of the menu can be opened at its place`() {
        open(height = 640)
        for (line in WristMenu.entries) {
            go(Route.OnlyOnBand(line))
            assertTrue("$line: ${texts()}", inSight(told(OnlyOnBand.entries.first { it.menu == line }.what)))
            assertFalse("$line: ${texts()}", inSight("No pulso, abra Configurações"))
            back()
        }
    }

    @Test
    fun `the pages about the same lead there`() {
        useAtRest()
        go(Route.DisplayLock)
        tap("Só na pulseira")
        assertEquals(Route.OnlyOnBand(WristMenu.DISPLAY), top)
        back()
        go(Route.Vibrations)
        assertSees("Suas vibrações")
        assertRow("Intensidade da vibração", "Só na pulseira: Configurações → Vibração → Intensidade da vibração")
        tap("Intensidade da vibração")
        assertEquals(Route.OnlyOnBand(WristMenu.VIBRATION), top)
        assertSees("Forte, padrão ou suave")
    }

    @Test
    fun `where the strength is doesn't wait for the list of vibrations`() {
        open()
        go(Route.Vibrations)
        assertFalse(sees("Suas vibrações"))
        assertRow("Intensidade da vibração", "Forte, padrão ou suave")
    }

    @Test
    fun `nothing is said of the menu of another band`() {
        band.model = SimulatedBand.ANOTHER
        useAtRest()
        go(Route.DisplayLock)
        assertSees("Bloquear ao tirar do pulso")
        assertFalse(sees("Só na pulseira"))
        back()
        go(Route.Vibrations)
        assertSees("Suas vibrações")
        assertFalse(sees("Intensidade da vibração"))
        back()
        tap("Controle")
        tap("Tela e aparência")
        assertSees("Idioma da pulseira")
        assertFalse(sees("Só na pulseira"))
        search("luminosidade")
        assertRow("Brilho", "O app só conhece o menu da Band 10")
        assertFalse(sees("Configurações →"))
        tap("Limpar")
        search("menu da pulseira")
        assertRow("Só na pulseira", "O app só conhece o menu da Band 10")
        assertTrue("there is nothing to open", nodes().none { "Só na pulseira" in words(it) && SemanticsActions.OnClick in it.config })
        tap("Limpar")
        // It takes this one from the phone.
        search("girar o pulso")
        assertRow("Levantar para ativar", "Lido da pulseira")
        assertFalse(sees("Só na pulseira"))
        // Left open while the phone went from one band to the other.
        go(Route.OnlyOnBand())
        assertSees("O app só conhece o menu da Band 10")
        assertFalse(sees("Preferências"))
    }
}
