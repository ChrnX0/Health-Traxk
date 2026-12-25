package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.ExerciseMuscles.Trained
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExerciseMusclesTest {
    /** Each line is names that say the same exercise, the muscles that do the work and those that help. */
    private val known = """
        supino reto, Supino inclinado com halteres, supino declinado, supino no smith, Supino máquina, bench press, Incline Bench Press, incline dumbbell press, chest press, Hammer Strength Chest Press | CHEST | SHOULDERS TRICEPS
        flexão, Flexões, flexão de braço, flexão no solo, flexão com joelhos no chão, flexão com pernas elevadas, apoio de frente, push-up, Push ups, pushup | CHEST | SHOULDERS TRICEPS
        crucifixo, crucifixo inclinado, voador, peck deck, pec-deck, crossover, cross over na polia, cable fly, dumbbell flyes, flat bench fly, butterfly, peito máquina, Peito | CHEST | SHOULDERS
        pullover, pullover com halter | CHEST | BACK
        supino fechado, supino pegada fechada, close-grip bench press | TRICEPS | CHEST SHOULDERS
        flexão diamante, diamond push-up | TRICEPS CHEST | SHOULDERS
        paralelas, barras paralelas, mergulho nas paralelas, dips, weighted dip | TRICEPS CHEST | SHOULDERS
        mergulho no banco, bench dips, mergulho | TRICEPS | CHEST SHOULDERS
        tríceps na polia, triceps corda, Tríceps testa, testa com barra W, tríceps francês, rosca francesa, tríceps coice, triceps pushdown, skull crusher, overhead triceps extension, rope pushdown, triceps kickback, JM press, Tríceps | TRICEPS |

        puxada frontal, Puxada alta aberta, puxador costas, pulley frente, lat pulldown, barra fixa, flexão na barra fixa, pull-up, pullups, chin-up, chin ups, pull up pegada V, Costas | BACK | BICEPS
        remada curvada, remada baixa, remada unilateral, Remada cavalinho, serrote, remada na polia alta, barbell row, seated cable rows, T-bar row, chest-supported row, incline bench row, bench pull, barra supinada, barra pronada, puchada frontal | BACK | BICEPS
        pullover na polia, pulldown braço reto, straight-arm pulldown | BACK |
        remada alta, remada alta na polia, upright row | SHOULDERS TRAPS | BICEPS
        encolhimento de ombros, encolhimento, shrugs, trapézio, traps | TRAPS |

        desenvolvimento, desenvolvimento militar, desenvolvimento com halteres, desenvolvimento Arnold, shoulder press, single-leg shoulder press, overhead press, military press, OHP, press militar | SHOULDERS | TRICEPS
        pike push-up, handstand push-up | SHOULDERS | TRICEPS CHEST
        elevação lateral, elevações laterais, elevação frontal, lateral raise, lateral raises, front raise, elevação lateral no cross, ombro máquina, flexão de ombro, abdução de ombro, Ombros | SHOULDERS |
        crucifixo inverso, voador invertido, voador dorsal, peck deck inverso, posterior de ombro, reverse fly, rear delt fly, rear delt row, face pull, crossover inverso, band pull-apart, band pullaparts, bent-over lateral raise | SHOULDERS | BACK
        rotação externa, manguito rotador | SHOULDERS |

        rosca direta, rosca alternada, rosca concentrada, rosca Scott, rosca 21, bíceps na polia, barbell curl, preacher curl, biceps curl, Bíceps | BICEPS |
        rosca martelo, hammer curl, martelo | BICEPS | FOREARMS
        rosca inversa, reverse curl | FOREARMS | BICEPS
        rosca punho, flexão de punho, extensão de punho, antebraço, wrist curl, hand grip | FOREARMS |
        farmer's walk, caminhada do fazendeiro | FOREARMS | TRAPS

        agachamento, agachamento livre, Agachamento no Smith, agachamento sumô, agachamento frontal, agachamento búlgaro, back squat, goblet squats, bulgarian split squat, búlgaro com halteres | QUADS GLUTES | ADDUCTORS
        leg press, leg press 45°, leg press 45 graus, leg press unilateral, leg 45, leg horizontal, hack, hack machine | QUADS GLUTES | ADDUCTORS
        afundo, avanço, recuo, passada, lunges, walking lunge, step-up, subida no banco | QUADS GLUTES | ADDUCTORS
        cadeira extensora, extensora, leg extension, extensão de joelhos, extensão de pernas, Quadríceps | QUADS |
        cadeira flexora, mesa flexora, flexora em pé, leg curl, lying leg curls, nordic curl, flexão nórdica, posterior de coxa | HAMSTRINGS |
        bíceps femoral, glute-ham raise | HAMSTRINGS | GLUTES
        stiff, stiff com halteres, levantamento terra romeno, romanian deadlift, stiff-leg deadlift, straight leg deadlift, RDL | HAMSTRINGS GLUTES | LOWER_BACK
        good morning, bom dia | HAMSTRINGS LOWER_BACK | GLUTES
        levantamento terra, terra, deadlift, rack pull | GLUTES HAMSTRINGS LOWER_BACK | QUADS BACK
        terra sumô, levantamento terra sumô, sumo deadlift | GLUTES HAMSTRINGS QUADS | ADDUCTORS LOWER_BACK BACK
        elevação pélvica, elevação pélvica com uma perna, hip thrust, single-leg hip thrust, ponte de glúteo, glute bridge, ponte, elevação de quadril | GLUTES | HAMSTRINGS
        glúteo coice, coice de glúteo na polia, glute kickback, glúteo máquina, quatro apoios, extensão de quadril, single-leg hip extension, cable pull-through, Glúteos | GLUTES | HAMSTRINGS
        cadeira abdutora, abdução de quadril, hip abduction, elevação lateral de perna, side-lying leg raise, clamshell, lateral band walks | GLUTES |
        cadeira adutora, adução, hip adduction | ADDUCTORS |
        panturrilha em pé, panturrilha sentado, Panturrilha no leg press, gêmeos, standing calf raise, calf raises, single leg calf raise, flexão plantar, elevação de calcanhar, Panturrilhas | CALVES |
        kettlebell swing, swing | GLUTES HAMSTRINGS | LOWER_BACK
        thruster, wall ball | QUADS GLUTES SHOULDERS | TRICEPS

        abdominal, abdominal supra, abdominal infra, abdominais, abdominal remador, abdominal bicicleta, supra, crunch, crunches, sit-up, prancha, prancha lateral, ponte lateral, plank, Abdômen, abs, core | ABS |
        elevação de pernas, elevação de joelhos na barra, elevação de pernas nas paralelas, hanging leg raise, hanging knee raises, oblíquos, russian twist, roda abdominal, ab wheel, mountain climber, v-ups, curl-up, pallof press, flutter kicks, side bend, jack knife, torso rotation | ABS |
        extensão lombar, hiperextensão, lombar, back extension, single-leg back extension, superman, extensão de tronco | LOWER_BACK | GLUTES HAMSTRINGS
    """.trimIndent().lines().filter { it.isNotBlank() }.flatMap { line ->
        val (names, main, help) = line.split("|").map { it.trim() }
        names.split(", ").map { it to Trained(muscles(main), muscles(help)) }
    }

    private fun muscles(words: String): Set<Muscle> = words.split(" ").filter { it.isNotEmpty() }.map(Muscle::valueOf).toSet()

    @Test
    fun `an exercise is known by the names people give it, in Portuguese and in English`() {
        assertEquals("", known.mapNotNull { (name, trained) -> ExerciseMuscles.of(name).let { if (it == trained) null else "$name: $it" } }.joinToString("\n"))
        assertTrue(known.size > 200, "only ${known.size} names")
    }

    @Test
    fun `case, accents, hyphens, figures and the order of the words change nothing`() {
        val bench = ExerciseMuscles.of("Supino reto")
        for (name in listOf("SUPINO RETO", "  supino   reto ", "Reto, supino", "supino-reto", "Supino (reto) 4x10", "supíno reto")) assertEquals(bench, ExerciseMuscles.of(name), name)
    }

    @Test
    fun `a name that says too little, or nothing of muscles, is told as unknown`() {
        for (name in listOf(
            "", "   ", "45", "Exercício 1", "press", "dumbbell press", "barra", "flexão na barra", "flexão de joelhos", "flexão de quadril", "coice", "kickback", "posterior", "lateral",
            "polia", "máquina", "halteres", "pernas", "sumô", "corrida", "esteira", "bicicleta", "remo ergométrico", "remada ergômetro", "pular corda", "alongamento de peito", "chest stretch",
            "mobilidade de ombro", "burpee", "clean and jerk", "muscle-up", "box jump", "neck curl", "shoulder taps",
        )) assertNull(ExerciseMuscles.of(name), name)
    }

    @Test
    fun `no exercise has a muscle twice, nor none that does the work`() {
        for ((name, t) in known) {
            assertTrue(t.main.isNotEmpty(), name)
            assertEquals(emptySet(), t.main intersect t.help, name)
        }
    }

    @Test
    fun `every muscle is trained by some exercise`() {
        assertEquals(Muscle.entries.toSet(), known.flatMap { ExerciseMuscles.of(it.first)!!.main }.toSet())
    }

    @Test
    fun `a muscle does the work, or helps, or neither, and never two of them`() {
        val bench = Trained(setOf(Muscle.CHEST), setOf(Muscle.TRICEPS))
        assertEquals(Trained(setOf(Muscle.CHEST, Muscle.TRICEPS)), bench.toggled(Muscle.TRICEPS, helps = false))
        assertEquals(Trained(emptySet(), setOf(Muscle.TRICEPS, Muscle.CHEST)), bench.toggled(Muscle.CHEST, helps = true))
        assertEquals(Trained(setOf(Muscle.CHEST)), bench.toggled(Muscle.TRICEPS, helps = true))
        assertEquals(Trained(emptySet(), setOf(Muscle.TRICEPS)), bench.toggled(Muscle.CHEST, helps = false))
        assertEquals(Trained(setOf(Muscle.CHEST), setOf(Muscle.TRICEPS, Muscle.BACK)), bench.toggled(Muscle.BACK, helps = true))
    }
}
