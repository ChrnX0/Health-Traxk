package club.touchtech.openmemeband.protocol.ask

/**
 * Reads what somebody asks of their own history, said as they would say it to a person: "quantas noites dormi menos de 6 horas em novembro?".
 *
 * It does so by rules alone, on the phone: a dictionary of each language tells what the words can mean, and [Reading] makes one question of them. What it could
 * not use it says ([Understood.unknown]), so that no answer passes for one to something else.
 */
public class QuestionReader(
    /** The language of the phone, which is the one a question is taken for where it could be of two. */
    language: String = PORTUGUESE,
) {
    private val languages: List<Language> = listOf(portuguese()).sortedByDescending { it.tag == language }

    /** What [text] asks, seen from [now]. [before] is the question it may go on from: "e no mês passado?". */
    public fun read(text: String, now: AskNow, before: Question? = null): Understood {
        val words = Tokens.of(text)
        if (words.isEmpty()) return Understood.Refused(Understood.Why.NOTHING)
        val (cover, language) = languages.map { Cover.of(words, it, now) to it }.minBy { (cover) -> cover.misfit }
        return Reading(cover, language, now, before).understood()
    }

    public companion object {
        public const val PORTUGUESE: String = "pt"
        public const val ENGLISH: String = "en"
    }
}
