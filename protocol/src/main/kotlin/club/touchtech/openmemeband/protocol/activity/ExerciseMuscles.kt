package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.Muscle.ABS
import club.touchtech.openmemeband.protocol.activity.Muscle.ADDUCTORS
import club.touchtech.openmemeband.protocol.activity.Muscle.BACK
import club.touchtech.openmemeband.protocol.activity.Muscle.BICEPS
import club.touchtech.openmemeband.protocol.activity.Muscle.CALVES
import club.touchtech.openmemeband.protocol.activity.Muscle.CHEST
import club.touchtech.openmemeband.protocol.activity.Muscle.FOREARMS
import club.touchtech.openmemeband.protocol.activity.Muscle.GLUTES
import club.touchtech.openmemeband.protocol.activity.Muscle.HAMSTRINGS
import club.touchtech.openmemeband.protocol.activity.Muscle.LOWER_BACK
import club.touchtech.openmemeband.protocol.activity.Muscle.QUADS
import club.touchtech.openmemeband.protocol.activity.Muscle.SHOULDERS
import club.touchtech.openmemeband.protocol.activity.Muscle.TRAPS
import club.touchtech.openmemeband.protocol.activity.Muscle.TRICEPS
import java.text.Normalizer

/** The muscles a strength exercise can train, as people who lift speak of them. A week is asked about those that are [asked]; the others are told when something trains them. */
public enum class Muscle(public val asked: Boolean = true) {
    CHEST,
    BACK,
    SHOULDERS,
    BICEPS,
    TRICEPS,
    ABS,
    GLUTES,
    QUADS,
    HAMSTRINGS,
    CALVES,
    FOREARMS(false),
    LOWER_BACK(false),
    ADDUCTORS(false),
    TRAPS(false),
}

/** What an exercise trains, told from the name it was given. */
public object ExerciseMuscles {
    /** The [main] muscles do the work of the exercise; those that [help] do part of it. */
    public data class Trained(public val main: Set<Muscle>, public val help: Set<Muscle> = emptySet()) {
        /** With the [muscle] doing the work, or only helping when it [helps]; without it when that is what it did. */
        public fun toggled(muscle: Muscle, helps: Boolean): Trained {
            val was = muscle in if (helps) help else main
            val without = Trained(main - muscle, help - muscle)
            return if (was) without else if (helps) without.copy(help = without.help + muscle) else without.copy(main = without.main + muscle)
        }
    }

    /** What the exercise called [name] trains, or null when the name doesn't say it. */
    public fun of(name: String): Trained? {
        val words = words(name)
        return if (words.isEmpty()) null else rules.firstOrNull { it.fits(words) }?.trained
    }

    /** The words of [text] with no accents, figures or plurals, so that "Flexões" and "flexao" are one. */
    internal fun words(text: String): List<String> = plain(text).split(NOT_A_LETTER).filter { it.isNotEmpty() }.map(::singular)

    internal fun plain(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()

    internal fun singular(word: String): String = when {
        word.length > 4 && word.endsWith("oes") -> word.dropLast(3) + "ao"
        word.length > 4 && word.endsWith("ais") -> word.dropLast(3) + "al"
        word.endsWith("ches") || word.endsWith("sses") -> word.dropLast(2)
        word.endsWith("ss") -> word
        else -> word.removeSuffix("s")
    }

    private val ACCENTS = Regex("\\p{M}+")
    private val NOT_A_LETTER = Regex("[^a-z]+")

    /**
     * The names of one exercise, or of several that train the same. Each of [ways], between commas, is the words that a name must have, in any order;
     * "polia+alta" is two words that come one right after the other, and "=martelo" is a name with nothing else.
     */
    private class Rule(ways: String, val trained: Trained?) {
        private class Way(val whole: Boolean, val runs: List<List<String>>)

        private val ways = ways.split(",").map { way -> Way(way.contains('='), way.replace("=", "").trim().split(" ").map { run -> run.split("+").flatMap(::words) }) }

        fun fits(name: List<String>): Boolean = ways.any { way ->
            if (way.whole) name == way.runs.flatten() else way.runs.all { run -> run.size == 1 && run[0] in name || name.windowed(run.size).any { it == run } }
        }
    }

    private fun MutableList<Rule>.rule(ways: String, main: Set<Muscle>, help: Set<Muscle> = emptySet()) = add(Rule(ways, Trained(main, help)))

    /** Names of other things, or that may be more than one exercise: no rule after this one is asked about them. */
    private fun MutableList<Rule>.unknown(ways: String) = add(Rule(ways, null))

    /**
     * The first that fits is the one. So what a word says beside another comes before what it says alone: "remada alta" is no "remada", and
     * "elevação pélvica com uma perna" is no "elevação de pernas". What does the work and what helps are the app's choice, by the joints that move in each
     * exercise; the person can change it.
     */
    private val rules: List<Rule> = buildList {
        unknown("alongamento, alongar, stretch, stretching, mobilidade, mobility, liberacao, foam, aquecimento, warm+up, corrida, esteira, treadmill, running, ergometro, ergometrico, ergometrica, neck+curl, neck+extension, shoulder tap")

        rule("panturrilha, panturilha, gemeo, soleo, calf, calve, flexao plantar, elevacao calcanhar, heel raise, burrinho", setOf(CALVES))
        rule("farmer, fazendeiro", setOf(FOREARMS), setOf(TRAPS))
        rule("punho, antebraco, wrist, forearm, finger, hand+grip, handgrip, dead+hang", setOf(FOREARMS))
        rule("rosca inversa, rosca invertida, reverse curl", setOf(FOREARMS), setOf(BICEPS))

        rule("elevacao pelvica, elevacao quadril, elevacao gluteo, hip thrust, extensao quadril, hip extension", setOf(GLUTES), setOf(HAMSTRINGS))
        rule("elevacao lateral perna, abducao perna, side leg+raise, lateral+leg+raise, clamshell, band walk", setOf(GLUTES))
        rule(
            "abdominal, abdomen, abdomem, ab, core, crunch, sit+up, situp, v+up, curl+up, prancha, plank, ponte lateral, infra, supra, obliquo, oblique, elevacao perna, elevacao joelho, " +
                "leg+raise, knee+raise, flexao tronco, flexao lateral, rotacao tronco, russian twist, rotacao russa, giro russo, rollout, mountain climber, escalador, canivete, hollow, " +
                "dead+bug, pallof, woodchop, wood+chop, lenhador, toe bar, knee elbow, flutter kick, side bend, jack+knife, torso rotation",
            setOf(ABS),
        )

        rule("encolhimento, shrug, trapezio, =trap", setOf(TRAPS))
        rule("remada polia+alta", setOf(BACK), setOf(BICEPS))
        rule("remada alta, upright row", setOf(SHOULDERS, TRAPS), setOf(BICEPS))
        rule(
            "crucifixo inverso, crucifixo invertido, crucifixo reverso, voador inverso, voador invertido, voador reverso, voador dorsal, voador posterior, deck inverso, deck invertido, " +
                "deck reverso, reverse deck, crossover inverso, crossover invertido, fly inverso, reverse fly, reverse flye, reverse butterfly, rear delt, rear fly, rear raise, " +
                "bent over raise, posterior ombro, deltoide posterior, face pull, pull+apart, pullapart",
            setOf(SHOULDERS), setOf(BACK),
        )

        rule("bicep femoral, glute ham, gluteo ham", setOf(HAMSTRINGS), setOf(GLUTES))
        rule("supino fechado, supino fechada, close grip bench, close grip press", setOf(TRICEPS), setOf(CHEST, SHOULDERS))
        rule("flexao diamante, flexao fechada, diamond push+up, diamond pushup, close push+up", setOf(TRICEPS, CHEST), setOf(SHOULDERS))
        rule("tricep, testa, frances, francesa, skull crusher, skullcrusher, pushdown, push+down, overhead extension, extensao cotovelo, jm press", setOf(TRICEPS))
        rule("paralela", setOf(TRICEPS, CHEST), setOf(SHOULDERS))
        rule("mergulho, bench dip", setOf(TRICEPS), setOf(CHEST, SHOULDERS))
        rule("dip", setOf(TRICEPS, CHEST), setOf(SHOULDERS))

        rule("flexora, leg+curl, hamstring, nordica, nordico, nordic, posterior coxa, posterior perna, cadeira flexor, mesa flexor, flexor joelho", setOf(HAMSTRINGS))
        rule("stiff, romeno, romena, romanian, rdl, straight+leg deadlift", setOf(HAMSTRINGS, GLUTES), setOf(LOWER_BACK))
        rule("bom+dia, good+morning", setOf(HAMSTRINGS, LOWER_BACK), setOf(GLUTES))
        rule("adutora, adutor, aducao, adductor, adduction", setOf(ADDUCTORS))
        rule("abducao ombro, shoulder abduction", setOf(SHOULDERS))
        rule("abdutora, abdutor, abducao, abductor, abduction", setOf(GLUTES))
        rule("extensora, estensora, leg+extension, knee extension, extensao joelho, extensao perna, cadeira extensor, extensor joelho, sissy, wall+sit", setOf(QUADS))
        rule("thruster, wall+ball", setOf(QUADS, GLUTES, SHOULDERS), setOf(TRICEPS))
        rule(
            "agachamento, agachar, squat, leg+press, prensa perna, =leg, =leg horizontal, =leg unilateral, =leg articulado, =leg inclinado, =leg maquina, hack, afundo, avanco, recuo, passada, " +
                "lunge, bulgaro, bulgara, bulgarian, step+up, stepup, subida banco, subida caixa, subida caixote, subida step",
            setOf(QUADS, GLUTES), setOf(ADDUCTORS),
        )
        rule("terra sumo, deadlift sumo", setOf(GLUTES, HAMSTRINGS, QUADS), setOf(ADDUCTORS, LOWER_BACK, BACK))
        rule("terra, deadlift, rack pull", setOf(GLUTES, HAMSTRINGS, LOWER_BACK), setOf(QUADS, BACK))
        rule("swing", setOf(GLUTES, HAMSTRINGS), setOf(LOWER_BACK))
        rule("gluteo, glute, ponte, bridge, quatro apoio, donkey kick, pull+through", setOf(GLUTES), setOf(HAMSTRINGS))
        rule("lombar, hiperextensao, hyperextension, back extension, extensao tronco, superman, lower+back", setOf(LOWER_BACK), setOf(GLUTES, HAMSTRINGS))

        rule("pullover polia, pullover cabo, pullover maquina, pullover machine, pullover cable, braco reto, braco estendido, straight arm", setOf(BACK))
        rule("pullover, pull+over", setOf(CHEST), setOf(BACK))
        rule("rosca martelo, hammer curl, bicep martelo, =martelo", setOf(BICEPS), setOf(FOREARMS))
        rule("rosca, bicep, curl, scott, flexao cotovelo", setOf(BICEPS))

        rule("pike push+up, pike pushup, handstand push+up, handstand pushup, flexao parada mao", setOf(SHOULDERS), setOf(TRICEPS, CHEST))
        rule(
            "remada, row, serrote, cavalinho, puxada, puxador, puchada, puchador, pulldown, pull+down, barra fixa, =barra supinada, =barra pronada, =barra neutra, pull+up, pullup, " +
                "chin+up, chinup, bench+pull",
            setOf(BACK), setOf(BICEPS),
        )
        rule("desenvolvimento, militar, military, shoulder press, overhead press, push+press, ohp, arnold", setOf(SHOULDERS), setOf(TRICEPS))
        rule(
            "elevacao lateral, elevacao frontal, lateral raise, front raise, side raise, levantamento lateral, levantamento frontal, rotacao externa, rotacao interna, external rotation, " +
                "internal rotation, manguito, rotator cuff, ombro, deltoide, shoulder, delt",
            setOf(SHOULDERS),
        )

        unknown("flexao+joelho, flexao+de+joelho, flexao quadril, flexao pescoco, flexao+perna, flexao+de+perna, flexao barra")
        rule("crucifixo, voador, peck deck, pec deck, peck, crossover, cross+over, fly, flye, butterfly", setOf(CHEST), setOf(SHOULDERS))
        rule("supino, bench, chest press, incline press, decline press, floor press, flexao, push+up, pushup, apoio frente, apoio solo", setOf(CHEST), setOf(SHOULDERS, TRICEPS))
        rule("peito, peitoral, chest, pec", setOf(CHEST), setOf(SHOULDERS))
        rule("pulley, costa, dorsal, lat", setOf(BACK), setOf(BICEPS))
        rule("quadricep, quad", setOf(QUADS))
    }
}
