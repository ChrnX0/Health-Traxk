package club.touchtech.openmemeband.protocol.features

import kotlin.test.Test
import kotlin.test.assertEquals

class LiveWordsTest {
    private fun lines(words: LiveWords) = listOf(words.lines.title, words.lines.text, words.lines.note)

    @Test
    fun `with a bar, what the phone shows apart goes over it, after how far it is`() {
        assertEquals(
            listOf("Pedido a caminho", "Rua das Flores, 12", "45%\u00A0· 12 min\u00A0· até 19:25"),
            lines(LiveWords("Pedido a caminho", "Rua das Flores, 12", listOf("12 min", "até 19:25"), 45)),
        )
    }

    @Test
    fun `without a bar, it goes after the text`() {
        assertEquals(
            listOf("Cronômetro", "Volta 3\u00A0· desde 13:20", ""),
            lines(LiveWords("Cronômetro", "Volta 3", listOf("desde 13:20"))),
        )
    }

    @Test
    fun `nothing is said twice`() {
        assertEquals(
            listOf("Baixando", "45% concluído, faltam 12 min", "Até 19:25"),
            lines(LiveWords("Baixando", "45% concluído, faltam 12 min", listOf("12 min", "até 19:25", "até 19:25"), 45)),
        )
        assertEquals(listOf("45 % de mapa.zip", "Chrome", "3 min"), lines(LiveWords("45 % de mapa.zip", "Chrome", listOf("3 min"), 45)))
        assertEquals(
            listOf("Chega às 19:25", "Carro a 3 MIN", ""),
            lines(LiveWords("Chega às 19:25", "Carro a 3 MIN", listOf("3\u00A0min", "19:25"))),
            "with other spaces and capitals it is the same",
        )
        assertEquals(listOf("Carro", "A 3\u00A0min", ""), lines(LiveWords("Carro", "A 3\u00A0min", listOf("3 min"))))
        assertEquals(listOf("Baixando", "45,3% de mapa.zip", "3 min"), lines(LiveWords("Baixando", "45,3% de mapa.zip", listOf("3 min"), 45)))
    }

    @Test
    fun `an extra with nothing in it isn't told`() {
        assertEquals(listOf("Pedido", "Chega já", ""), lines(LiveWords("Pedido", "Chega já", listOf("", " "))))
        assertEquals(listOf("Pedido", "Chega já", "45%"), lines(LiveWords("Pedido", "Chega já", listOf(""), 45)))
    }

    @Test
    fun `a part of another word or number isn't the same thing said`() {
        assertEquals(
            listOf("Linha 145", "Faltam 13 minutos", "45%\u00A0· 3 min\u00A0· 1"),
            lines(LiveWords("Linha 145", "Faltam 13 minutos", listOf("3 min", "1"), 45)),
        )
        assertEquals(listOf("Carro", "A 13 min\u00A0· 3 min", ""), lines(LiveWords("Carro", "A 13 min", listOf("3 min"))))
        assertEquals(listOf("Lote 145%", "x", "45%\u00A0· agora"), lines(LiveWords("Lote 145%", "x", listOf("agora"), 45)))
        assertEquals(listOf("Taxa de 4,5%", "x", "5%\u00A0· agora"), lines(LiveWords("Taxa de 4,5%", "x", listOf("agora"), 5)))
    }

    @Test
    fun `the line over the bar is never empty, or the band would work with nothing`() {
        assertEquals(listOf("Baixando", "45% de mapa.zip", "45%"), lines(LiveWords("Baixando", "45% de mapa.zip", percent = 45)))
        assertEquals(listOf("Baixando", "mapa.zip", "0%"), lines(LiveWords("Baixando", "mapa.zip", percent = 0)))
    }

    @Test
    fun `where the title or the text is missing, what comes next takes its place`() {
        assertEquals(listOf("Timer", "Até 14:05", ""), lines(LiveWords("Timer", "", listOf("até 14:05"))))
        assertEquals(listOf("Timer", "Até 14:05", "45%\u00A0· 2 min"), lines(LiveWords("Timer", " ", listOf("até 14:05", "2 min"), 45)))
        assertEquals(listOf("Motorista a caminho", "3 min", ""), lines(LiveWords("", "Motorista a caminho", listOf("3 min"))))
        assertEquals(listOf("Motorista a caminho", "", "45%"), lines(LiveWords("", "Motorista a caminho", percent = 45)))
        assertEquals(listOf("Até 14:05", "", ""), lines(LiveWords("", "", listOf("até 14:05"))))
        assertEquals(listOf("", "", ""), lines(LiveWords("", "")))
    }

    @Test
    fun `what begins a line begins with a capital, and what the app wrote stays as it is`() {
        assertEquals(listOf("mapa.zip", "baixando", "45%\u00A0· agora"), lines(LiveWords("mapa.zip", "baixando", listOf("agora"), 45)))
        assertEquals(listOf("mapa.zip", "baixando\u00A0· agora", ""), lines(LiveWords("mapa.zip", "baixando", listOf("agora"))))
        assertEquals(listOf("mapa.zip", "Agora", ""), lines(LiveWords("mapa.zip", "", listOf("agora"))))
        assertEquals(listOf("mapa.zip", "iFood", ""), lines(LiveWords("mapa.zip", "", listOf("iFood"))), "a name with a capital of its own")
        assertEquals(listOf("mapa.zip", "7 min", ""), lines(LiveWords("mapa.zip", "", listOf("7 min"))))
        assertEquals(listOf("mapa.zip", "De São Paulo", ""), lines(LiveWords("mapa.zip", "", listOf("de São Paulo"))), "a capital further on is another word's")
    }

    @Test
    fun `the title said again in the text is still a title`() {
        assertEquals(listOf("Timer", "Timer", ""), lines(LiveWords("Timer", "Timer")), "the text of the app stays as it is")
        assertEquals(listOf("Timer", "", "45%"), lines(LiveWords("Timer", "", listOf("Timer"), 45)))
    }
}
