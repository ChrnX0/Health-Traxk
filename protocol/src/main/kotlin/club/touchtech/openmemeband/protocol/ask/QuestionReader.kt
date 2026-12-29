package club.touchtech.openmemeband.protocol.ask

/**
 * Reads what somebody asks of their own history, said as they would say it to a person: "quantas noites dormi menos de 6 horas em novembro?".
 *
 * It does so by rules alone, on the phone: a dictionary of each language tells what the words can mean, and [Reading] makes one question of them. What it could
 * not use it says ([Understood.unknown]), so that no answer passes for one to something else.
 */
public class QuestionReader private constructor(private val languages: List<Language>, private val named: List<Language> = languages) {
    /** [language] is that of the phone, which is the one a question is taken for where it could be of two. */
    public constructor(language: String = PORTUGUESE) : this(listOf(portuguese(), english()).sortedByDescending { it.tag == language })

    /** The same reader, which also knows some [names]. It shares the words of the languages with this one, which take their time to put together. */
    public fun knowing(names: AskNames): QuestionReader = QuestionReader(languages, languages.map { it.knowing(names) })

    /** What [text] asks, seen from [now]. [before] is what it may go on from: "e no mês passado?". */
    public fun read(text: String, now: AskNow, before: Understood.Asked? = null): Understood {
        val words = Tokens.of(text)
        if (words.isEmpty()) return Understood.Refused(Understood.Why.NOTHING)
        val cover = named.map { Cover.of(words, it, now) }.minBy { it.misfit }
        return Reading(cover, now, before).understood()
    }

    public companion object {
        public const val PORTUGUESE: String = "pt"
        public const val ENGLISH: String = "en"
    }
}
