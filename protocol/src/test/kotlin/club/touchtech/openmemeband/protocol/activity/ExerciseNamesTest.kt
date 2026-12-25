package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExerciseNamesTest {
    private val own = listOf("Rosca Scott", "supino reto", "Remada do Zé")
    private val common = listOf("Supino reto", "Agachamento livre", "Tríceps na polia", "Supino inclinado", "Supino reto com halteres", "Rosca direta", "Leg press", "Remada baixa")

    private fun offered(typed: String, own: List<String> = this.own, typing: Boolean = true) = ExerciseNames.offered(typed, own, common, typing)

    @Test
    fun `with nothing typed the person's own names come first, and the most common ones fill the rest`() {
        assertEquals(listOf("Rosca Scott", "supino reto", "Remada do Zé", "Agachamento livre", "Tríceps na polia", "Supino inclinado"), offered(""))
        assertEquals(common.take(6), offered("  ", own = emptyList()))
    }

    @Test
    fun `what is being typed is looked for at the start of any word, in any order`() {
        assertEquals(listOf("supino reto", "Supino inclinado", "Supino reto com halteres"), offered("sup"))
        assertEquals(listOf("Supino inclinado"), offered("incl supino"))
        assertEquals(listOf("Supino reto com halteres"), offered("Supino com halter"))
        assertEquals(listOf("Rosca Scott", "Rosca direta"), offered("ROSC"))
        assertEquals(emptyList(), offered("osca"), "not in the middle of a word")
        assertEquals(emptyList(), offered("supino zé"))
    }

    @Test
    fun `accents and plurals change nothing`() {
        assertEquals(listOf("Tríceps na polia"), offered("triceps"))
        assertEquals(listOf("Tríceps na polia"), offered("tríc"))
        assertEquals(listOf("Remada do Zé"), offered("ze"))
        assertEquals(listOf("Agachamento livre"), offered("agachamentos"))
        assertEquals(listOf("supino reto", "Supino inclinado", "Supino reto com halteres", "Rosca Scott"), offered("s"), "a letter alone is no plural")
    }

    @Test
    fun `what begins with it comes before what has it further on`() {
        assertEquals(listOf("Remada do Zé", "Remada baixa", "supino reto", "Supino reto com halteres"), offered("re"))
    }

    @Test
    fun `figures and other alphabets tell one name from another`() {
        val own = listOf("Leg 45", "Leg 90", "Присед", "Жим лёжа", "???")
        assertEquals(own + "Supino reto", offered("", own))
        assertEquals(listOf("Leg 90"), offered("leg 9", own))
        assertEquals(listOf("Присед"), offered("при", own))
    }

    @Test
    fun `once a whole name is typed the others come after what it may still become`() {
        assertEquals(listOf("Supino reto com halteres", "Rosca Scott", "Remada do Zé", "Agachamento livre", "Tríceps na polia", "Supino inclinado"), offered("Supino reto"))
        assertEquals(listOf("supino reto", "Remada do Zé", "Agachamento livre", "Tríceps na polia", "Supino inclinado", "Supino reto com halteres"), offered("Rosca Scott "))
        assertEquals(listOf("Rosca Scott", "supino reto", "Remada do Zé", "Agachamento livre", "Tríceps na polia", "Supino inclinado"), offered("leg press"))
    }

    @Test
    fun `once one is chosen those that come next are offered`() {
        assertEquals(listOf("Rosca Scott", "Remada do Zé", "Agachamento livre", "Tríceps na polia", "Supino inclinado", "Supino reto com halteres"), offered("Supino reto", typing = false))
        assertEquals(listOf("Rosca Scott", "supino reto", "Remada do Zé", "Agachamento livre", "Tríceps na polia", "Supino inclinado"), offered("Rosca", typing = false))
        assertEquals(common.take(6), offered("", own = emptyList(), typing = false))
    }

    @Test
    fun `a name written in two ways is offered as the person last wrote it`() {
        assertEquals(listOf("Tricep na polia"), offered("tri", own = listOf("Tricep na polia", "Tríceps  na Polia")))
    }

    @Test
    fun `no more than six are offered`() {
        assertEquals((1..6).map { "Rosca $it" }, ExerciseNames.offered("rosca", own = List(9) { "Rosca ${it + 1}" }, common = listOf("Rosca direta")))
    }

    private val push = listOf("Supino", "Desenvolvimento", "Tríceps")
    private val pull = listOf("Barra fixa", "Remada", "Rosca")
    private val legs = listOf("Agachamento", "Leg press", "Panturrilha")

    /** A session with one set of each of [names], in this order. That of a name with a star is a warm-up. */
    private fun on(day: Int, vararg names: String) = on(day, names.toList())

    private fun on(day: Int, names: List<String>) = (day * 86_400L).let { start ->
        val sets = names.withIndex().groupBy({ it.value.removeSuffix("*") }) { StrengthLog.Entry(10, 40.0, start + it.index * 60, warmUp = it.value.endsWith("*")) }
        StrengthLog.Session("$day", start, sets.map { (name, entries) -> StrengthLog.Exercise(name, entries) })
    }

    @Test
    fun `a session with nothing in it goes on like the one that came after the last like the latest`() {
        val log = listOf(on(1, push), on(3, pull), on(5, legs), on(8, push), on(10, pull))
        assertEquals(legs + pull + push, ExerciseNames.own(log, on(12)))
        assertEquals(push + legs + pull, ExerciseNames.own(log + on(12, legs), on(15)))
        assertEquals(push, ExerciseNames.own(listOf(on(1, push), on(3, push)), on(5)), "always the same one")
        assertEquals(legs, ExerciseNames.own(log.dropLast(1) + on(10, "Remada", "Barra fixa", "Pullover"), on(12)).take(3), "most of the same exercises")
    }

    @Test
    fun `in the first round of a routine the session it began with comes next`() {
        assertEquals(push + legs + pull, ExerciseNames.own(listOf(on(1, push), on(3, pull), on(5, legs)), on(8)))
        assertEquals(push + pull, ExerciseNames.own(listOf(on(1, push), on(3, pull)), on(5)))
        assertEquals(push, ExerciseNames.own(listOf(on(1, push)), on(3)))
        assertEquals(listOf(3, 9, 8, 7, 6, 5, 4, 2, 1).map { "Rosca $it" }, ExerciseNames.own((1..9).map { on(it, "Rosca $it") }, on(10)), "no more than seven back")
    }

    @Test
    fun `what is left of the session it goes on like comes first, in the order of then`() {
        val log = listOf(on(1, push), on(3, pull), on(5, legs), on(8, push), on(10, pull))
        assertEquals(listOf("Desenvolvimento", "Tríceps", "Supino") + pull + legs, ExerciseNames.own(log, on(12, "Supino")))
        assertEquals(listOf("Tríceps", "Supino", "Desenvolvimento") + pull + legs, ExerciseNames.own(log, on(12, "Supino", "Desenvolvimento")))
        assertEquals(listOf("Rosca", "Barra fixa", "Remada") + push + legs, ExerciseNames.own(log, on(12), current = " remada"), "the one chosen counts as done")
        assertEquals(legs + pull + push, ExerciseNames.own(log, on(12), current = "rem"), "what is still being typed doesn't")
    }

    @Test
    fun `two done in turns are offered in turns, for as many sets as then`() {
        val log = listOf(on(1, "Supino", "Remada", "Supino", "Remada", "Rosca"))
        fun next(vararg done: String, current: String = done.last()) = ExerciseNames.own(log, on(3, *done), current).first { it != current }
        assertEquals("Remada", next("Supino"))
        assertEquals("Supino", next("Supino", current = "Remada"))
        assertEquals("Supino", next("Supino", "Remada"))
        assertEquals("Remada", next("Supino", "Remada", "Supino"))
        assertEquals("Rosca", next("Supino", "Remada", "Supino", "Remada"))
        assertEquals("Rosca", next("Supino", "Remada", "Supino", "Remada", "Remada"), "one set more than then")
    }

    @Test
    fun `a warm-up is no set of the routine, and after one comes its exercise`() {
        val log = listOf(on(1, "Supino*", "Supino", "Supino", "Remada*", "Remada", "Rosca"))
        fun next(vararg done: String) = on(3, *done).let { ExerciseNames.own(log + it, it).first() }
        assertEquals("Supino", next("Supino*"))
        assertEquals("Supino", next("Supino*", "Supino*", "Supino"), "one warm-up more than then")
        assertEquals("Remada", next("Supino", "Supino"), "none this time")
        assertEquals("Rosca", next("Supino", "Supino", "Rosca*"), "what was passed over waits")
        assertEquals("Prancha", next("Supino", "Prancha*"), "one that isn't of the routine")
        assertEquals(listOf("Rosca", "Supino"), on(3, "Supino", "Rosca*").let { ExerciseNames.own(log + it, it, current = "Remada") } - "Remada", "another one was chosen since")
    }

    @Test
    fun `what comes next is told while the session it goes on like has something left`() {
        val log = listOf(on(1, "Supino*", "Supino", "Supino", "Remada"))
        assertEquals("Supino", ExerciseNames.next(log, on(3)))
        assertEquals("Supino", ExerciseNames.next(log, on(3, "Supino")), "a second set")
        assertEquals("Remada", ExerciseNames.next(log, on(3, "Supino", "Supino")))
        assertEquals("Supino", ExerciseNames.next(log, on(3, "Supino", "Remada")), "a set left out")
        assertNull(ExerciseNames.next(log, on(3, "Supino", "Supino", "Remada")))
        assertEquals("Prancha", on(3, "Supino", "Supino", "Remada", "Prancha*").let { ExerciseNames.next(log + it, it) }, "after a warm-up there is always one more")
        assertNull(ExerciseNames.next(emptyList(), on(3, "Supino")), "nothing to go on like")
    }

    @Test
    fun `an exercise that the routine doesn't have goes on for as many sets as the last time, and one never done before until another is begun`() {
        val log = listOf(on(1, "Prancha", "Prancha", "Terra"), on(2, "Supino", "Remada", "Rosca"))
        fun next(vararg done: String) = on(4, *done).let { ExerciseNames.next(log + it, it) }
        assertEquals("Prancha", next("Supino", "Remada", "Prancha*", "Prancha"))
        assertEquals("Rosca", next("Supino", "Remada", "Prancha*", "Prancha", "Prancha"))
        assertEquals("Mergulho", next("Mergulho"))
        assertEquals("Mergulho", next("Supino", "Remada", "Mergulho", "Mergulho", "Mergulho"))
        assertEquals("Remada", next("Mergulho", "Supino"))
    }

    @Test
    fun `a set left out is not asked for before what comes next`() {
        val log = listOf(on(1, "Supino", "Supino", "Supino", "Remada", "Remada", "Rosca", "Prancha"))
        assertEquals(listOf("Remada", "Rosca", "Prancha", "Supino"), ExerciseNames.own(log, on(3, "Supino", "Supino", "Remada")))
        assertEquals(listOf("Prancha", "Supino", "Remada", "Rosca"), ExerciseNames.own(log, on(3, "Rosca")), "nor one that was passed over")
    }

    @Test
    fun `an exercise gone back to at the end keeps its place in the order of then`() {
        val log = listOf(on(1, "Supino", "Remada", "Rosca", "Supino"))
        assertEquals(listOf("Supino", "Remada", "Rosca"), ExerciseNames.own(log, on(3)))
        assertEquals(listOf("Rosca", "Supino", "Remada"), ExerciseNames.own(log, on(3, "Supino", "Remada", "Supino")), "what wasn't done yet comes before what was")
    }

    @Test
    fun `an exercise of two routines goes on like the one whose turn it is, until another shows it isn't`() {
        val a = listOf("Agachamento", "Supino", "Remada")
        val b = listOf("Agachamento", "Desenvolvimento", "Terra")
        val log = listOf(on(1, a), on(3, b), on(5, a), on(8, b))
        assertEquals(listOf("Supino", "Remada", "Agachamento", "Desenvolvimento", "Terra"), ExerciseNames.own(log, on(10, "Agachamento")))
        assertEquals(listOf("Terra", "Agachamento", "Desenvolvimento", "Supino", "Remada"), ExerciseNames.own(log, on(10, "Agachamento", "Desenvolvimento")))
        assertEquals(listOf("Terra", "Agachamento", "Desenvolvimento", "Supino", "Remada"), ExerciseNames.own(log, on(10, "Agachamento"), "Desenvolvimento"))
    }

    @Test
    fun `one exercise of each of two routines goes on like that of the last one`() {
        val log = listOf(on(1, push), on(3, pull), on(5, legs), on(8, push), on(10, pull))
        assertEquals(listOf("Desenvolvimento", "Tríceps", "Supino") + pull + legs, ExerciseNames.own(log, on(12, "Barra fixa"), "Supino"))
        assertEquals(listOf("Remada", "Rosca", "Barra fixa") + push + legs, ExerciseNames.own(log, on(12, "Supino"), "Barra fixa"))
    }

    @Test
    fun `a session of long ago says nothing of the routine of now`() {
        val log = listOf(on(1, "Supino", "Barra fixa", "Mergulho")) + (2..61).map { on(it, push) }
        assertEquals("Desenvolvimento", ExerciseNames.own(log, on(70, "Supino", "Barra fixa")).first())
        assertEquals("Mergulho", ExerciseNames.own(log.dropLast(1), on(70, "Supino", "Barra fixa")).first())
    }

    @Test
    fun `each name comes once, as it was last written`() {
        val log = listOf(on(1, "supino", "Remada"), on(3, "Rosca"), on(5, "SUPINO "))
        assertEquals(listOf("SUPINO", "Remada", "Rosca"), ExerciseNames.own(log, on(7)))
        assertEquals(emptyList(), ExerciseNames.own(emptyList(), on(7)))
        val named = StrengthLog.Session("6", 6 * 86_400L, listOf(StrengthLog.Exercise("Prancha", emptyList()), StrengthLog.Exercise("  ", emptyList())))
        assertEquals(listOf("SUPINO", "Remada", "Prancha", "Rosca"), ExerciseNames.own(log + named, on(7)), "one with no sets is no session, but a name")
    }

    @Test
    fun `a session of the past goes on like those before it`() {
        val log = listOf(on(1, push), on(3, pull), on(5, push), on(8, "Desenvolvimento", "Leg press"))
        assertEquals(listOf("Desenvolvimento", "Tríceps", "Supino", "Leg press") + pull, ExerciseNames.own(log, on(5, "Supino")))
    }

    @Test
    fun `the routines come in their turn, from the one of the session to come`() {
        val log = listOf(on(1, push), on(3, pull), on(5, legs), on(8, push), on(10, pull))
        assertEquals(listOf(legs, push, pull), ExerciseNames.turns(log))
        assertEquals(listOf(push, pull, legs), ExerciseNames.turns((log + on(12, legs)).shuffled()))
        assertEquals(listOf(push, pull), ExerciseNames.turns(log.take(2)), "the first round")
        assertEquals(listOf(push), ExerciseNames.turns(listOf(on(1, push), on(3, push))), "always the same one")
        assertEquals(emptyList(), ExerciseNames.turns(emptyList()))
        assertEquals(emptyList(), ExerciseNames.turns(listOf(on(1, "Supino*"))), "a warm-up alone is no routine")
    }

    @Test
    fun `a routine that was passed over is still one of them`() {
        val log = listOf(on(1, push), on(3, pull), on(5, legs), on(8, push), on(10, pull), on(12, push))
        assertEquals(listOf(pull, push, legs), ExerciseNames.turns(log))
    }

    @Test
    fun `a routine is what was done the last time, set by set, with the names as they were last written`() {
        val log = listOf(on(1, "supino", "Remada", "Rosca"), on(3, "SUPINO*", "SUPINO", "Remada ", "SUPINO", "Remada"))
        assertEquals(listOf(listOf("SUPINO", "Remada", "SUPINO", "Remada")), ExerciseNames.turns(log))
    }

    @Test
    fun `an older plan stops being a routine once two rounds have gone by without it, and there are seven at most`() {
        val old = listOf("Terra", "Mergulho")
        val log = listOf(on(1, old)) + (2..15).map { on(it, if (it % 2 == 0) push else pull) }
        assertEquals(listOf(pull, push, old), ExerciseNames.turns(log.dropLast(1)))
        assertEquals(listOf(push, pull), ExerciseNames.turns(log))
        assertEquals((3..9).map { listOf("Rosca $it") }, ExerciseNames.turns((1..9).map { on(it, "Rosca $it") }))
    }
}
