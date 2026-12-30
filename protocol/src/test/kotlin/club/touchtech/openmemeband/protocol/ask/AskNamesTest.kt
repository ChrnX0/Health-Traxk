package club.touchtech.openmemeband.protocol.ask

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/** What only who answers can tell the reader: the sports of the band and what the user calls things in the diary. */
class AskNamesTest {
    private val now = AskNow(LocalDate.of(2026, 12, 16))
    private val base = QuestionReader(QuestionReader.PORTUGUESE)

    private fun read(text: String, names: AskNames): Question = (base.knowing(names).read(text, now) as Understood.Asked).questions.single()
    private fun refused(text: String, names: AskNames = AskNames()) = (base.knowing(names).read(text, now) as Understood.Refused).why

    @Test
    fun `a name that no word stands for is only known once it was told`() {
        val names = AskNames(sports = mapOf("Stand up paddle" to "sup"))
        assertEquals(About.Workouts("sup"), read("quantas vezes fiz stand up paddle este ano?", names).about)
        assertEquals(listOf("stand", "up", "paddle"), (base.read("quantos treinos de stand up paddle fiz este ano?", now) as Understood.Asked).unknown)
    }

    @Test
    fun `the words of the language keep what they say`() {
        // The game of Go is no reason to stop going to bed.
        val names = AskNames(sports = mapOf("Go" to "game", "Corrida" to "other"))
        assertEquals(About.Workouts(Sports.RUN), read("quantas corridas fiz?", names).about)
        val english = QuestionReader(QuestionReader.ENGLISH).knowing(names)
        assertEquals(About.Number("bedtime"), (english.read("what time did I go to bed yesterday?", now) as Understood.Asked).questions.single().about)
    }

    @Test
    fun `what the user calls it in the diary goes before what it is called here`() {
        val own = AskNames(tags = mapOf("Vinho" to "own:Vinho", "Dor nas costas" to "own:Dor nas costas"))
        assertEquals(Which.Tag("own:Vinho"), read("durmo pior quando bebo vinho?", own).beside)
        assertEquals(Which.Tag("alcohol"), read("durmo pior quando bebo vinho?", AskNames()).beside)
        assertEquals(About.Tag("own:Dor nas costas"), read("quantas vezes tive dor nas costas em novembro?", own).about)
    }

    @Test
    fun `a note of a medicine asks for no advice`() {
        assertEquals(Understood.Why.ADVICE, refused("devo tomar remédio?"))
        assertEquals(About.Tag("own:Remédio"), read("em quantos dias tomei remédio?", AskNames(tags = mapOf("Remédio" to "own:Remédio"))).about)
    }

    @Test
    fun `a name without a letter names nothing`() {
        val names = AskNames(sports = mapOf("" to "none", "🙂" to "smile"), tags = mapOf("!!" to "own:!!", " " to "own: "))
        assertEquals(About.Number("steps"), read("passos de ontem", names).about)
    }

    @Test
    fun `a mistyped name is mended too`() {
        val names = AskNames(sports = mapOf("Badminton" to "#614"))
        val read = base.knowing(names).read("quantas vezes joguei badmintom?", now) as Understood.Asked
        assertEquals(About.Workouts("#614"), read.questions.single().about)
        assertEquals(listOf("badmintom" to "badminton"), read.fixed)
    }
}
