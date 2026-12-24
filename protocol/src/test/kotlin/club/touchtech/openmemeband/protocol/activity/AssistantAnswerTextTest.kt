package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.AssistantAnswerText.Block
import kotlin.test.Test
import kotlin.test.assertEquals

class AssistantAnswerTextTest {
    /** The spaces that hold a line together have a test of their own. */
    private fun String.plainSpaces() = replace('\u00A0', ' ')

    private fun blocks(answer: String) = AssistantAnswerText.blocks(answer.trimIndent()).map { it.copy(text = it.text.plainSpaces()) }

    /** A block with [text], where each of [parts] stands out. */
    private fun bold(text: String, vararg parts: String, mark: String? = null): Block =
        Block(text, bold = parts.map { part -> text.indexOf(part).let { it until it + part.length } }, mark = mark)

    @Test
    fun `an answer without marks stays as it is`() {
        val text = "Você dormiu 6h 42m.\nO sono profundo foi de 52 min, 3 * 17 e pouco."
        assertEquals(listOf(Block(text)), blocks(text))
        assertEquals(text, AssistantAnswerText.plain(text).plainSpaces())
        assertEquals(emptyList(), AssistantAnswerText.blocks(" \n\n "))
    }

    @Test
    fun `a heading is one, however it is written`() {
        assertEquals(
            listOf(Block("Resumo", heading = true), Block("Boa noite."), Block("O que fazer", heading = true), Block("Dormir.")),
            blocks(
                """
                ## Resumo
                Boa noite.

                ### **O que fazer** ###
                Dormir.
                """,
            ),
        )
        assertEquals(listOf(Block("#1 em sono")), blocks("#1 em sono"))
    }

    @Test
    fun `what stands out has no marks around it`() {
        assertEquals(listOf(bold("Sono profundo: 52 min, abaixo de 1h 10m.", "Sono profundo:", "1h 10m")), blocks("**Sono profundo:** 52 min, abaixo de __1h 10m__."))
        assertEquals(listOf(bold("tudo isto", "tudo isto")), blocks("***tudo isto***"))
        assertEquals(listOf(Block("Isto é leve, e isto também.")), blocks("Isto é *leve*, e isto _também_."))
        assertEquals(listOf(Block("O campo deep_sleep_minutes tem 52.")), blocks("O campo `deep_sleep_minutes` tem 52."))
        assertEquals(listOf(bold("Foram 52 minde sono", "52 min")), blocks("Foram **52 min**de sono"))
        assertEquals(listOf(bold("Nota: 3 despertares", "Nota:")), blocks("***Nota:** 3 despertares*"))
        assertEquals(listOf(bold("Sono profundo", "Sono profundo")), blocks("**Sono *profundo***"))
        assertEquals(listOf(bold("Sono profundo", "Sono profundo")), blocks("***Sono* profundo**"))
    }

    @Test
    fun `marks that say something of their own stay`() {
        listOf(
            "O campo deep_sleep_minutes tem 52.",
            "2*3*4 dá 24, e 5 * 3 dá 15.",
            "Faltou fechar o **negrito",
            "Nota: * não medido",
            "Entre [1] e [2], [3].",
        ).forEach { assertEquals(listOf(Block(it)), blocks(it), it) }
        assertEquals(listOf(Block("*sem* [marca] 1. #")), blocks("""\*sem\* \[marca\] 1\. \#"""))
    }

    @Test
    fun `a list keeps its order and what is under each item`() {
        assertEquals(
            listOf(
                Block("Três ideias:"),
                bold("Deitar às 23h todos os dias", "Deitar", mark = "•"),
                Block("Sem café depois das 15h", mark = "•"),
                Block("nem chá preto", mark = "•", level = 1),
                Block("Quarto escuro", mark = "•"),
            ),
            blocks(
                """
                Três ideias:
                - **Deitar** às 23h
                  todos os dias
                * Sem café depois das 15h
                    + nem chá preto
                - [ ] Quarto escuro
                """,
            ),
        )
        assertEquals(
            listOf(
                bold("Durma mais cedo", "Durma mais cedo", mark = "1."),
                Block("Sua média foi de 6h 10m.", level = 1),
                Block("Evite telas", mark = "2."),
                Block("à noite", mark = "•", level = 1),
                Block("Isto é tudo."),
            ),
            blocks(
                """
                1. **Durma mais cedo**

                   Sua média foi de 6h 10m.
                2) Evite telas
                   - à noite

                Isto é tudo.
                """,
            ),
        )
        assertEquals(listOf(Block("23.12.2026 foi melhor")), blocks("23.12.2026 foi melhor"))
        assertEquals(listOf(Block("-2 °C lá fora")), blocks("-2 °C lá fora"))
    }

    @Test
    fun `a table has one line for each thing it compares`() {
        assertEquals(
            listOf(
                Block("Veja:"),
                bold("Sono profundo · Noite: 52 min · Usual: 1h 10m", "Sono profundo", mark = "•"),
                bold("REM · Noite: 88 min", "REM", mark = "•"),
                Block("Fim."),
            ),
            blocks(
                """
                Veja:

                | Medida | Noite | Usual |
                |:---|---:|:---:|
                | **Sono profundo** | 52 min | 1h 10m |
                | REM | 88 min | |

                Fim.
                """,
            ),
        )
        assertEquals(
            listOf(bold("Pulso: 52 bpm", "Pulso", mark = "•"), bold("HRV: 48 ms", "HRV", mark = "•")),
            blocks(
                """
                Medida | Valor
                --- | ---
                Pulso | 52 bpm
                HRV | 48 ms
                """,
            ),
        )
        assertEquals(listOf(Block("a | b não é tabela")), blocks("a | b não é tabela"))
    }

    @Test
    fun `lines, fences and quotes that only draw are left out`() {
        assertEquals(
            listOf(Block("Antes"), Block("Citado"), Block("sono = 402\n**cru**"), Block("Depois")),
            blocks(
                """
                Antes

                ---
                > Citado

                ```json
                sono = 402
                **cru**
                ```
                * * *
                Depois
                """,
            ),
        )
        assertEquals(listOf(Block("Uma linha\ne outra")), blocks("Uma linha<br>e outra"))
    }

    @Test
    fun `the address of a link stays in sight`() {
        assertEquals(
            listOf(Block("Veja a Sleep Foundation (https://www.sleepfoundation.org/a_b_c) e https://who.int/x_y_z.")),
            blocks("Veja a [Sleep Foundation](https://www.sleepfoundation.org/a_b_c) e [https://who.int/x_y_z](https://who.int/x_y_z)."),
        )
        assertEquals(listOf(Block("Segundo a OMS [1] (https://who.int/a).")), blocks("Segundo a OMS [[1]](https://who.int/a)."))
        assertEquals(
            listOf(Block("Fontes:\n[1] https://a.org/x_1_y\n[3] https://b.org/*c*")),
            blocks("Fontes:\n[1] https://a.org/x_1_y\n[3] https://b.org/*c*"),
        )
    }

    /** A page opens by its address alone, without the dot that ends the sentence or the bracket around it. */
    @Test
    fun `an address is whole and has nothing else in it`() {
        fun pages(answer: String) = AssistantAnswerText.blocks(answer).flatMap { block -> block.pages.map(block.text::substring) }
        assertEquals(listOf("https://a.org/sono", "https://b.org/x?y=1&z=2"), pages("Veja https://a.org/sono. E também (https://b.org/x?y=1&z=2), do mesmo autor."))
        assertEquals(listOf("https://pt.wikipedia.org/wiki/Sono_(biologia)"), pages("Veja [Sono](https://pt.wikipedia.org/wiki/Sono_(biologia))."))
        assertEquals(listOf(Block("Veja Sono (https://pt.wikipedia.org/wiki/Sono_(biologia)).")), blocks("Veja [Sono](https://pt.wikipedia.org/wiki/Sono_(biologia))."))
        assertEquals(listOf("https://a.org/1", "https://b.org/2"), pages("Fontes:\n[1] https://a.org/1\n[3] https://b.org/2"))
        // Only what can't be changed on the way opens.
        assertEquals(emptyList(), pages("Veja http://a.org/sono e a.org."))
    }

    @Test
    fun `a line never ends between a number and its unit or its name, nor before the mark between two facts`() {
        assertEquals(
            listOf("Foram 6h\u00A042m, ou 7\u00A0h\u00A05\u00A0min, com 52\u00A0bpm e 97\u00A0%, em 3 de maio.", "REM\u00A0· Noite:\u00A088\u00A0min\u00A0· Usual:\u00A090\u00A0min"),
            AssistantAnswerText.blocks("Foram 6h 42m, ou 7 h 5 min, com **52** bpm e 97 %, em 3 de maio.\n|a|Noite|Usual|\n|-|-|-|\n|REM|88 min|90 min|").map { it.text },
        )
    }

    @Test
    fun `a note gets the words in their order`() {
        assertEquals(
            "Resumo\nVocê dormiu 6h 42m.\n1. Deitar às 23h\n  • sem telas\nPulso: 52 bpm",
            AssistantAnswerText.plain("## Resumo\n\nVocê dormiu **6h 42m**.\n\n1. Deitar às 23h\n   - sem telas\n\n**Pulso:** 52 bpm\n\n---").plainSpaces(),
        )
    }
}
