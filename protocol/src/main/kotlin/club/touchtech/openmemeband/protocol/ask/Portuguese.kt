package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.DayKind
import java.time.DayOfWeek
import java.time.LocalDate

internal val PORTUGUESE_NUMBERS = NumberWords(
    small = listOf(
        "zero", "", "dois duas", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez", "onze", "doze", "treze", "quatorze catorze", "quinze", "dezesseis", "dezessete", "dezoito",
        "dezenove",
    ).flatMapIndexed { value, names -> names.split(' ').filter { it.isNotEmpty() }.map { it to value } }.toMap(),
    tens = mapOf("vinte" to 20, "trinta" to 30, "quarenta" to 40, "cinquenta" to 50, "sessenta" to 60, "setenta" to 70, "oitenta" to 80, "noventa" to 90),
    hundreds = mapOf(
        "cem" to 100, "cento" to 100, "duzentos" to 200, "duzentas" to 200, "trezentos" to 300, "trezentas" to 300, "quatrocentos" to 400, "quatrocentas" to 400, "quinhentos" to 500,
        "quinhentas" to 500, "seiscentos" to 600, "setecentos" to 700, "oitocentos" to 800, "novecentos" to 900,
    ),
    thousand = setOf("mil", "k"),
    one = setOf("um", "uma"),
    and = setOf("e"),
    half = listOf(listOf("e", "meia"), listOf("e", "meio")),
    halfOf = listOf(listOf("meia"), listOf("meio")),
    units = units(
        Measure.HOURS to "hora horas h hs hr hrs", Measure.MINUTES to "minuto minutos min mins", Measure.SECONDS to "segundo segundos", Measure.STEPS to "passo passos",
        Measure.KM to "km kms quilometro quilometros kilometro kilometros", Measure.METERS to "metro metros m", Measure.MILES to "milha milhas", Measure.KCAL to "caloria calorias kcal cal kcals",
        Measure.KG to "kg kgs quilo quilos kilo kilos", Measure.GRAMS to "grama gramas g", Measure.LITERS to "litro litros l", Measure.MILLILITERS to "ml mls mililitros",
        Measure.GLASSES to "copo copos", Measure.BPM to "bpm bpms batimentos", Measure.PERCENT to "%", Measure.POINTS to "ponto pontos", Measure.DEGREES to "grau graus",
        Measure.FLOORS to "andar andares lances", Measure.TIMES to "vez vezes x", Measure.DAYS to "dia dias", Measure.NIGHTS to "noite noites", Measure.WEEKS to "semana semanas",
        Measure.MONTHS to "mes meses", Measure.YEARS to "ano anos", Measure.KMH to "kmh", Measure.MPH to "mph",
    ),
    rows = rows(
        Measure.KMH to "km h; km por hora; kms por hora; quilometros por hora; quilometro por hora", Measure.MPH to "milhas por hora",
        Measure.PACE to "min km; min por km; min o km; minutos km; minutos por km; minutos o km; minutos por quilometro; minutos o quilometro; min por quilometro; minuto por km",
        Measure.MILE_PACE to "min por milha; minutos por milha", Measure.BPM to "batimentos por minuto; batidas por minuto; vezes por minuto",
    ),
    paces = rows(Measure.PACE to "km; por km; o km; min km; min por km; por quilometro; o quilometro; minutos por km; minutos por quilometro", Measure.MILE_PACE to "por milha; a milha; milha"),
    over = setOf("por", "x"),
    percent = listOf(listOf("%"), listOf("por", "cento")),
    midnight = listOf(listOf("meia", "noite")),
    noon = listOf(listOf("meio", "dia")),
    morning = listOf(listOf("da", "manha"), listOf("da", "madrugada"), listOf("de", "manha"), listOf("de", "madrugada"), listOf("am")),
    afternoon = listOf(listOf("da", "tarde"), listOf("de", "tarde"), listOf("pm")),
    evening = listOf(listOf("da", "noite"), listOf("de", "noite")),
    oClock = listOf(listOf("h"), listOf("hs"), listOf("hrs"), listOf("hora"), listOf("horas")),
)

/** The words people here use for their own health, and how they use them. */
internal fun portuguese(): Language = Language("pt", Lexicon().apply {
    common(Numbers(PORTUGUESE_NUMBERS))
    verbs()
    times()
    portugueseWords()
}, PORTUGUESE_REAL, ::settlePortuguese)

/** Found by trying the repair of [Typos] on the 60 thousand most used words: these are the ones that it would have taken for something else. */
private val PORTUGUESE_REAL = (
    "acordes acusar aderir aderiu alterado andrei andres anula aperta apertou aqueles arteria ativamente atlas avidos baita cacula caminhao canada caos cargos caridade casaco casada casado caudas celula " +
        "centro cercas cereja cerejas cintra coacao comando comica comoda comodo compadre compra comprada comprado comprados comprando comprar compro concelho coreia corpos correia corrija cotacao cresci " +
        "cruzes cumprida dardos decido dentes depressa descaso deserta desertar deserto desertou desvia direta disparo ditado ditando divide divido divisa domino elevadores engodo erram espetado estaca " +
        "estadio estatua evento exigir falando falava falavam ferias ferido feridos fixado fixando fixaram focado focando focaram folhas frasco freira freiras gastro historias hordas hortas interior " +
        "lancer lavado lavando legado leitora macro marcio marque massas mediado medina merito mexida negar novena pagado pagando pagava paguei parcelas partia partira passaro passaros passeando " +
        "passear passeio pecado pedidas pedido pedrao penico perdes perdiz perdoa pintos pisada pisadas pisado pisando planta podre pousos preciosa precioso precisao preco pregar pregou presos pressa pulos " +
        "queijo reacao recorre ruinas rumi sadio sari seguidores sentou serei sereia series serra superficie templo templos tendao tirano topico torca trade trenos trio vagens vapores versos vesperas " +
        "viabilidade"
).split(' ').toSet()

private fun Lexicon.verbs() {
    forms("dormir", "durmo dorme dormimos dormem dormindo dormido", "dormi dormiu dormiram dormia dormiam", "dormir durma dormisse")
    forms("acordar", "acordo acorda acordamos acordando", "acordei acordou acordaram acordava", "acordar acorde")
    forms("levantar", "levanto levanta levantando levantado", "levantei levantou levantava", "levantar")
    forms("despertar", "desperto desperta despertando", "despertei despertou despertava", "despertar")
    forms("deitar", "deito deita deitando deitado", "deitei deitou deitava", "deitar")
    forms("adormecer", "adormeco adormece adormecendo", "adormeci adormeceu adormecia", "adormecer")
    forms("ir", "vou vamos indo ido", "fui fomos ia", "ir for")
    forms("andar", "ando andamos andando andado", "andei andou andava", "andar ande")
    forms("caminhar", "caminho caminha caminhando caminhado", "caminhei caminhou caminhava", "caminhar caminhe")
    forms("correr", "corro corre corremos correndo corrido", "corri correu corria", "correr corra")
    forms("pedalar", "pedalo pedala pedalando pedalado", "pedalei pedalou pedalava", "pedalar")
    forms("nadar", "nado nadando nadado", "nadei nadou nadava", "nadar")
    forms("treinar", "treino treina treinando treinado", "treinei treinou treinava", "treinar treine")
    forms("malhar", "malho malha malhando malhado", "malhei malhou malhava", "malhar")
    forms("praticar", "pratico pratica praticamos praticando praticado", "pratiquei praticou praticava", "praticar pratique")
    forms("exercitar", "exercito exercita exercitando exercitado", "exercitei exercitou exercitava", "exercitar exercite")
    forms("jogar", "jogo joga jogando jogado", "joguei jogou jogava", "jogar")
    forms("pesar", "peso pesa pesando pesado", "pesei pesou pesava", "pesar pese")
    forms("emagrecer", "emagreco emagrece emagrecendo emagrecido", "emagreci emagreceu emagrecia", "emagrecer")
    forms("engordar", "engordo engorda engordando engordado", "engordei engordou engordava", "engordar")
    forms("perder", "perco perde perdendo perdido", "perdi perdeu perdia", "perder")
    forms("ganhar", "ganho ganha ganhando ganhado", "ganhei ganhou ganhava", "ganhar")
    forms("beber", "bebo bebe bebendo bebido", "bebi bebeu bebia", "beber beba")
    forms("tomar", "tomo toma tomando tomado", "tomei tomou tomava", "tomar tome")
    forms("comer", "come comendo comido", "comi comeu comia", "comer coma")
    forms("ingerir", "ingiro ingere ingerindo ingerido", "ingeri ingeriu ingeria", "ingerir")
    forms("consumir", "consumo consome consumindo consumido", "consumi consumiu consumia", "consumir")
    forms("gastar", "gasto gasta gastam gastando gastado", "gastei gastou gastaram gastava", "gastar")
    forms("queimar", "queimo queima queimam queimando queimado", "queimei queimou queimaram queimava", "queimar")
    forms("usar", "uso usa usando usado", "usei usou usava", "usar use")
    forms("viajar", "viajo viaja viajando viajado", "viajei viajou viajava", "viajar viaje")
    forms("cochilar", "cochilo cochila cochilando cochilado", "cochilei cochilou cochilava", "cochilar")
    forms("meditar", "medito medita meditando meditado", "meditei meditou meditava", "meditar")
    forms("recuperar", "recupero recupera recuperando", "recuperei recuperou recuperava", "recuperar recupere")
    forms("medir", "meco mede medindo medido", "medi mediu", "medir")
    forms("anotar", "anoto anota anotando anotado", "anotei anotou anotava", "anotar")
    // "Meu registro" is a list of them.
    forms("registrar", "registra registrando", "registrei registrou registrava", "registrar")
    forms("aferir", "afiro afere aferindo aferido", "aferi aferiu", "aferir")
    forms("respirar", "respiro respira respirando", "respirei respirou respirava", "respirar")
    forms("descansar", "descanso descansa descansando descansado descansada", "descansei descansou descansava", "descansar")
    forms("mexer", "mexo mexe mexendo mexido", "mexi mexeu mexia", "mexer")
    forms("ficar", "fico fica ficam ficando ficado", "fiquei ficou ficava ficaram", "ficar")
    forms("estar", "estou to tou esta estamos estao ta tao", "estive esteve estava estavam estivemos tava", "estar estiver")
    forms("ter", "tenho tem temos tendo tido", "tive teve tinha tiveram tivemos", "ter tiver")
    forms("ser", "sou sao somos sendo sido", "foi foram era eram", "ser seria seriam")
    forms("dar", "dou damos dando dado", "dei deu dava deram demos", "dar")
    forms("fazer", "faco faz fazemos fazendo feito fazem", "fiz fez fazia fizeram fizemos", "fazer")
    forms("conseguir", "consigo consegue conseguindo", "consegui conseguiu conseguia", "conseguir")
    forms("costumar", "costumo costuma costumamos costumam", "costumava costumavam", "costumar")
    forms("bater", "bato bate batendo batido", "bati bateu batia", "bater")
    forms("atingir", "atinjo atinge atingindo atingido", "atingi atingiu atingia", "atingir")
    forms("alcancar", "alcanco alcanca alcancando alcancado", "alcancei alcancou alcancava", "alcancar")
    forms("cumprir", "cumpro cumpre cumprindo cumprido", "cumpri cumpriu cumpria", "cumprir")
    forms("chegar", "chego chega chegando chegado", "cheguei chegou chegava", "chegar")
    forms("passar", "passo passa passando passado", "passei passou passava passaram", "passar")
    forms("ultrapassar", "ultrapasso ultrapassa ultrapassando ultrapassado", "ultrapassei ultrapassou ultrapassava", "ultrapassar")
    forms("demorar", "demoro demora demorando demorado", "demorei demorou demorava", "demorar")
    forms("levar", "levo leva levando levado", "levei levou levava", "levar")
    forms("durar", "dura duram durando", "durou duraram durava", "durar")
    forms("dever", "devo deve", "devia deveria", "dever")
    forms("trabalhar", "trabalho trabalha trabalhando", "trabalhei trabalhou trabalhava", "trabalhar")
    forms("folgar", "folgo folga folgando", "folguei folgou folgava", "folgar")
    forms("subir", "subo sobe sobem subindo subido", "subi subiu subia subiram", "subir")
    forms("cair", "caio cai caem caindo caido", "caiu caia cairam", "cair")
    forms("pegar", "pego pega pegando pegado", "peguei pegou pegava", "pegar")
    forms("sair", "saio saindo saido", "saiu saia", "sair")
    forms("tirar", "tiro tira tirando tirado", "tirei tirou tirava", "tirar")
    forms("custar", "custo custa custando", "custei custou custava", "custar")
    forms("estressar", "estresso estressa estressando", "estressei estressou estressava", "estressar")
    forms("precisar", "preciso precisa precisamos", "precisei precisava precisou", "precisar")
    forms("sofrer", "sofro sofre sofrendo", "sofri", "sofrer")
    forms("sentir", "sinto sente sentindo sentido", "senti sentiu sentia", "sentir")
}

private val MONTHS = listOf("janeiro jan", "fevereiro fev", "marco mar", "abril abr", "maio mai", "junho jun", "julho jul", "agosto ago", "setembro set", "outubro out", "novembro nov", "dezembro dez")

/** "Ter" is left out: it is also "to have". */
private val WEEKDAYS = listOf("segunda seg", "terca", "quarta qua", "quinta qui", "sexta sex", "sabado sab", "domingo dom")

private fun Lexicon.times() {
    val units = mapOf(Grain.WEEK to Measure.WEEKS, Grain.MONTH to Measure.MONTHS, Grain.YEAR to Measure.YEARS)
    slot("@month") { MONTHS.forEachIndexed { i, names -> say(i + 1, names.substringBefore(' ')) } }
    // Short names are months only within a date: "dez" is also ten, and "set" and "mar" other words.
    slot("@mon") { MONTHS.forEachIndexed { i, names -> say(i + 1, names.replace(' ', ';')) } }
    slot("@day") { WEEKDAYS.forEachIndexed { i, names -> names.split(' ').forEach { say(DayOfWeek.of(i + 1), if (i < 5) "$it [feira]" else it) } } }
    slot("@days") { WEEKDAYS.forEachIndexed { i, names -> say(DayOfWeek.of(i + 1), "${names.substringBefore(' ')}s" + if (i < 5) " [feiras]" else "") } }
    slot("@unit") {
        say(Grain.WEEK, "semana")
        say(Grain.MONTH, "mes")
        say(Grain.YEAR, "ano")
    }
    slot("@units") {
        say(Grain.DAY, "dia; dias; noite; noites")
        say(Grain.WEEK, "semana; semanas")
        say(Grain.MONTH, "mes; meses")
        say(Grain.YEAR, "ano; anos")
    }
    // The year a month or a date is of.
    slot("@of") {
        say("(de|do|em|/) @year; @year") { at(0) }
        say("(do|no|de) ano passado") { now.today.year - 1 }
        say("(deste|desse|neste|nesse|do|este|esse) ano") { now.today.year }
    }
    slot("@holiday") {
        say(BrazilHoliday.CHRISTMAS, "[dia de] natal")
        say(BrazilHoliday.CHRISTMAS_EVE, "vespera de natal")
        say(BrazilHoliday.NEW_YEARS_EVE, "reveillon; virada [do ano]; vespera de ano novo; ultimo dia do ano")
        say(BrazilHoliday.NEW_YEAR, "[dia de] ano novo; primeiro dia do ano")
        say(BrazilHoliday.GOOD_FRIDAY, "sexta feira santa; sexta santa")
        say(BrazilHoliday.TIRADENTES, "tiradentes")
        say(BrazilHoliday.LABOUR_DAY, "dia do trabalho; dia do trabalhador")
        say(BrazilHoliday.CORPUS_CHRISTI, "corpus christi")
        say(BrazilHoliday.INDEPENDENCE, "dia da independencia")
        say(BrazilHoliday.ALL_SOULS, "finados; dia de finados")
        say(BrazilHoliday.BLACK_AWARENESS, "consciencia negra; dia da consciencia negra")
    }
    slot("@date") {
        say("[o] [dia] @written") { at<LocalDate>(0) }
        say("[o] [dia] @n [o] de @mon [@of]; [o] [dia] @n [o] @mon [@of]") { calendar.date(at(0), at(1), values.getOrNull(2) as Int?) }
        say("[o] [dia] primeiro de @mon [@of]") { calendar.date(1, at(0), values.getOrNull(1) as Int?) }
        say("[o] dia @n [(deste|desse) mes]") { calendar.date(at(0)) }
        say("[o] dia primeiro") { calendar.date(1) }
        say("[o] dia @n do mes passado") { calendar.one(Grain.MONTH, 1).first?.let { first -> at<Int>(0).takeIf { it <= first.lengthOfMonth() }?.let(first::withDayOfMonth) } }
        say("@holiday [@of]") { calendar.holiday(at(0), values.getOrNull(1) as Int?) }
    }

    fun one(patterns: String, make: Found.() -> Period?) = say(patterns) { make()?.let(Sense::Time) }

    one("hoje; hj; [n]o dia de hoje; do dia") { calendar.day(now.today, near = true) }
    one("ontem; onti; [n]o dia de ontem") { calendar.day(now.today.minusDays(1), near = true) }
    one("anteontem; antes de ontem; antiontem; antionti") { calendar.day(now.today.minusDays(2), near = true) }
    one("[(a|na|da)] noite passada; (nessa|nesta|essa|esta|dessa|desta) [ultima] noite; ontem [(a|de|na|pela)] noite; [(a|na|da)] noite de ontem [(para|pra|a) hoje]; de ontem (para|pra|p) hoje") {
        calendar.night(now.today)
    }
    one("(nessa|nesta|essa|esta|dessa|desta) madrugada; hoje de madrugada; [(a|na)] madrugada de hoje; minha noite") { calendar.night(now.today) }
    one("[(a|na|da|minha)] ultima noite") { calendar.night(now.today, lastOne = true) }
    one("[(a|na|da)] noite [de] (anteontem|retrasada); [(a|na)] noite anterior") { calendar.night(now.today.minusDays(1)) }
    one("[(a|na|da)] [noite] (de|do) @day (para|pra|p|ao) [(o|a)] @day; [(a|na|da)] noite (de|do) @day [(passado|passada)]") { calendar.night(calendar.weekday(at(0)).plusDays(1)) }
    one("@day [(a|de)] noite") { calendar.night(calendar.weekday(at(0)).plusDays(1)) }
    one("[(a|na|da)] madrugada (de|do) @day") { calendar.night(calendar.weekday(at(0))) }
    one("[(a|na|da)] noite (de|do) @date; [(a|na|da)] noite (de|do) @date (para|pra|a|ao) [o] @date") { calendar.night(at<LocalDate>(0).plusDays(1)) }
    one("[(a|na|da)] noite (de|do) [dia] @n (para|pra) [o] @date") { calendar.night(at(1)) }

    one("[(no|do|em|em o|a)] @date") { calendar.day(at(0)) }
    one("[(no|do)] carnaval [@of]") {
        val tuesday = calendar.holiday(BrazilHoliday.CARNIVAL_TUESDAY, values.getOrNull(0) as Int?)
        calendar.span(tuesday.minusDays(3), tuesday)
    }
    one("[(na|da)] pascoa [@of]") { calendar.day(calendar.holiday(BrazilHoliday.GOOD_FRIDAY, values.getOrNull(0) as Int?).plusDays(2)) }
    one("ha @n @units; @n @units atras; faz @n @units") { calendar.ago(at(0), at(1)) }
    // "Em um mês" is any one of them, or the last one.
    say("(em|num|numa) (um|uma|1) [(unico|unica|so)] @unit; (num|numa) [(unico|unica|so)] @unit") { listOfNotNull(Sense.Of(units.getValue(at(0))), calendar.last(1, at(0))?.let(Sense::Within)) }
    say("(em|durante|ao longo de|dentro de|no periodo de|num periodo de) @n @units") { if (at<Int>(0) == 1) null else calendar.last(at(0), at(1))?.let(Sense::Within) }

    one("(na|da|nesta|nessa|desta|dessa|esta|essa|neste|nesse|deste|desse|este|esse|no|do|minha|meu|na minha|no meu|da minha|do meu) @unit [atual]; @unit atual") { calendar.one(at(0)) }
    one("[(na|da)] semana (de|do) @date") { calendar.start(Grain.WEEK, at(0)).let { calendar.span(it, it.plusDays(6), Grain.WEEK) } }
    one("[(nos|dos|os)] primeiros @n dias de @month [@of]") { calendar.month(at(1), values.getOrNull(2) as Int?)?.first?.let { calendar.span(it, it.plusDays(at<Int>(0) - 1L)) } }
    one("[(na|da|a|no|do|o)] @unit (passada|passado)") { calendar.one(at(0), 1) }
    say("[(na|da|a|no|do|o|que a|que o)] @unit anterior") { listOf(Sense.Time(calendar.one(at(0), 1)), Cue.THE_ONE_BEFORE) }
    say("[(no|o|do|na|a|da|ao)] (mesmo|mesma|mesmos|mesmas) (periodo|intervalo|tempo|epoca|altura|data|dia|dias|semana) (de|do|da) @unit (passado|passada|anterior)") { Sense.SameTime(at(0)) }
    say(Sense.SameTime(Grain.YEAR, whole = true), "[(no|o|do|ao)] mesmo mes (de|do) ano (passado|anterior)")
    one("[(na|da|a|no|do|o)] @unit (retrasada|retrasado); [(na|da|a|no|do|o)] @unit antes (da passada|do passado)") { calendar.one(at(0), 2) }
    one("[(na|da|a|no|do|o|nesta|neste|nessa|nesse)] (ultima|ultimo) @unit") { calendar.last(1, at(0)) }
    one(
        "[(nos|nas|dos|das|os|as|durante os|durante as|ao longo dos|ao longo das|de|em)] (ultimos|ultimas) @n @units; [(nos|nas|dos|das|os|as)] @n (ultimos|ultimas) @units; " +
            "[(nos|nas|dos|das|os|as)] @n @units (passados|passadas|anteriores); (nesses|nessas|esses|essas|nestes|nestas) @n @units",
    ) { calendar.last(at(0), at(1)) }
    // "Em quantos dias dos últimos 30".
    say("dias (dos|nos) ultimos @n") { calendar.last(at(0), Grain.DAY)?.let { listOf(Sense.Of(Measure.DAYS, many = true), Sense.Time(it)) } }
    say("noites (das|nas) ultimas @n") { calendar.last(at(0), Grain.DAY)?.let { listOf(Sense.Of(Measure.NIGHTS, many = true), Sense.Time(it)) } }
    one("[(nos|nas|dos|das|os|as|esses|essas|nesses|nessas)] (ultimos|ultimas) @units") {
        when (at<Grain>(0)) {
            Grain.DAY -> calendar.last(7, Grain.DAY)
            Grain.WEEK -> calendar.last(4, Grain.WEEK)
            Grain.MONTH -> calendar.last(3, Grain.MONTH)
            else -> calendar.last(3, Grain.YEAR)
        }
    }
    one("[(na|da)] ultima quinzena; [(na|da|nesta|nessa)] quinzena") { calendar.last(15, Grain.DAY) }
    one("[(no|do|neste|nesse)] ultimo trimestre") { calendar.last(3, Grain.MONTH) }
    one("[(no|do|neste|nesse)] ultimo semestre") { calendar.last(6, Grain.MONTH) }
    one("(neste|nesse|este|esse|no|do) trimestre") { calendar.part(3, (now.today.monthValue - 1) / 3 + 1, now.today.year) }
    one("(neste|nesse|este|esse|no|do) semestre") { calendar.part(6, (now.today.monthValue - 1) / 6 + 1, now.today.year) }
    listOf("primeiro", "segundo", "terceiro", "quarto").forEachIndexed { i, name ->
        one("[(no|do|o)] $name trimestre [@of]") { calendar.part(3, i + 1, values.getOrNull(0) as Int?) }
        if (i < 2) one("[(no|do|o)] $name semestre [@of]") { calendar.part(6, i + 1, values.getOrNull(0) as Int?) }
    }
    one("[(na|da)] primeira quinzena de @month [@of]") { calendar.month(at(0), values.getOrNull(1) as Int?)?.first?.let { calendar.span(it, it.plusDays(14)) } }
    one("[(na|da)] segunda quinzena de @month [@of]") { calendar.month(at(0), values.getOrNull(1) as Int?)?.first?.let { calendar.span(it.plusDays(15), it.plusMonths(1).minusDays(1)) } }
    one("[(no|do|desde o)] (comeco|inicio) (de|do mes de) @month [@of]") { calendar.month(at(0), values.getOrNull(1) as Int?)?.first?.let { calendar.span(it, it.plusDays(9)) } }
    one("[(no|do)] (fim|final) (de|do mes de) @month [@of]") { calendar.month(at(0), values.getOrNull(1) as Int?)?.first?.plusMonths(1)?.let { calendar.span(it.minusDays(10), it.minusDays(1)) } }
    one("[(no|do)] (comeco|inicio) (do|deste|desse) ano; [(no|do)] (comeco|inicio) do ano") { calendar.part(3, 1) }
    one("[(no|do)] (comeco|inicio) do ano passado") { calendar.part(3, 1, now.today.year - 1) }
    one("[(no|do)] meio do ano") { calendar.part(4, 2) }
    one("[(no|do)] meio do ano passado") { calendar.part(4, 2, now.today.year - 1) }
    one("[(no|do)] (fim|final) (do|deste|desse) ano") { calendar.part(3, 4) }
    one("[(no|do)] (fim|final) do ano passado") { calendar.part(3, 4, now.today.year - 1) }
    one("[(no|nas|do|das|as)] [festas de] (fim|final) de ano; [(nas|das|as)] festas [de fim de ano]") {
        calendar.holiday(BrazilHoliday.CHRISTMAS_EVE).let { calendar.span(it, it.plusDays(8)) }
    }
    one("[(no|do)] meio do mes") { calendar.one(Grain.MONTH).first?.let { if (now.today.dayOfMonth > 10) it else it.minusMonths(1) }?.let { calendar.span(it.plusDays(10), it.plusDays(19)) } }
    one("[(no|do)] (fim|final) do mes") { calendar.one(Grain.MONTH).first?.let { if (now.today.dayOfMonth > it.lengthOfMonth() - 10) it else it.minusMonths(1) }?.plusMonths(1)?.let { calendar.span(it.minusDays(10), it.minusDays(1)) } }
    one("[(no|do)] (comeco|inicio) do mes") { calendar.one(Grain.MONTH).first?.let { calendar.span(it, it.plusDays(9)) } }
    one("[(no|do)] (fim|final) do mes passado") { calendar.one(Grain.MONTH).first?.let { calendar.span(it.minusDays(10), it.minusDays(1)) } }

    one("[(em|de|no mes de|do mes de|o mes de|mes de|no|do|durante)] @month [@of]; [(em|de)] @mon @of") { calendar.month(at(0), values.getOrNull(1) as Int?) }
    one("(em|de|no ano de|do ano de|o ano de|durante|ano) @year; @year") { calendar.year(at(0)) }
    one("(desde|a partir de|a partir do) [(o|a|do|da)] @date [(ate|pra|para) (hoje|agora|ca)]; (de|do) @date (ate|pra|para|em) (hoje|agora|ca|diante)") { calendar.since(at(0)) }
    one("(desde|a partir de) [(o mes de|o comeco de|o inicio de)] @month [@of] [(ate|pra|para) (hoje|agora|ca)]; de @month [@of] (ate|pra|para) (hoje|agora|ca)") {
        calendar.month(at(0), values.getOrNull(1) as Int?)?.first?.let(calendar::since)
    }
    one("(desde|a partir de) @year; de @year (ate|pra|para) (hoje|agora|ca)") { calendar.since(LocalDate.of(at(0), 1, 1)) }
    one("desde [(a|o)] @day [(passada|passado)]; de @day (ate|pra|para) (hoje|agora|ca)") { calendar.since(calendar.weekday(at(0))) }
    one("desde (a|o) @unit (passada|passado)") { calendar.one(at(0), 1).first?.let(calendar::since) }
    one("desde [o] (comeco|inicio) (do|deste|desse|da|desta|dessa) @unit") { calendar.one(at(0)).first?.let(calendar::since) }
    one("desde ontem") { calendar.since(now.today.minusDays(1)) }
    one("(de|do) [dia] @n (a|ate|ao) [(o|dia|o dia)] @date") { ending(at(0), at(1)) }
    one("[(os|entre os)] dias @n (e|a|ate) @n de @month [@of]; (entre|de) [os dias] @n (e|a|ate) @n de @month [@of]; @n a @n de @month [@of]") {
        calendar.date(at(1), at(2), values.getOrNull(3) as Int?)?.let { ending(at(0), it) }
    }
    one("(de|do) @date (a|ate|ao) @date; entre [o] @date e [o] @date; @date (a|ate) @date") { between(calendar.day(at(0)), calendar.day(at(1))) }
    one("(de|entre) @month [@of] (a|ate|e) @month [@of]") {
        val months = values.withIndex().filter { (i, _) -> i == 0 || values.size > 1 && i == values.indexOfLast { it is Int && it in 1..12 } }.map { it.value as Int }
        val years = values.filterIsInstance<Int>().filter { it > 12 }
        val last = calendar.month(months.last(), years.lastOrNull())
        val first = calendar.month(months.first(), years.takeIf { it.size > 1 }?.first() ?: years.lastOrNull()?.let { if (months.first() > months.last()) it - 1 else it })
        // "Entre novembro e outubro" are two months where they are compared, and most of a year where they aren't.
        between(if (first != null && last != null && first.last > last.last) calendar.month(months.first(), (first.first?.year ?: 0) - 1) else first, last)?.let { all -> if (first != null && last != null) all.copy(ends = first to last) else all }
    }
    one("(de|entre) @year (a|ate|e) @year") { between(calendar.year(at(0)), calendar.year(at(1))) }
    one("entre [(o|a)] @unit (passada|passado) e [(o|a|este|esta|esse|essa)] @unit") { between(calendar.one(at(0), 1), calendar.one(at(1))) }
    one("de todos os tempos; [(na|da|em toda a|de toda a)] [minha] vida; desde sempre; desde (o comeco|o inicio|que comecei|que uso [(a pulseira|o app)]|que comprei [(a pulseira|o app)]); em todo o (historico|periodo); de toda a historia; (na|da) historia") {
        calendar.span(null, now.today)
    }
    one("agora; atualmente; ultimamente; recentemente; nos ultimos tempos; hoje em dia; no momento; esses dias; por agora; neste momento; nesse momento; de uns tempos para ca") {
        calendar.last(4, Grain.WEEK)?.copy(near = true)
    }

    // The same words say "every weekend" and "the last one": the verb tells which.
    fun days(which: Which, patterns: String, last: (Found.() -> Period?)? = null) = say(patterns) { Sense.Days(which, last?.invoke(this)) }
    val weekend = Which.Weekdays(Which.WEEKEND)
    val week = Which.Weekdays(Which.WEEK)
    days(weekend, "[(nos|aos|dos|os)] (fins|finais) de semana; todo (fim|final) de semana; [(nos|aos|dos)] fds")
    days(weekend, "[(no|do|o|neste|nesse|este|esse)] (fim|final) de semana; [(no|do|o|neste|nesse|este|esse)] fds") { calendar.weekend() }
    one("[(no|do|o|neste)] (fim|final) de semana passado; [(no|do|o|neste|nesse)] ultimo (fim|final) de semana; [(no|do|o)] fds passado; [(no|do|o)] ultimo fds") { calendar.weekend() }
    one("[(no|do|o)] (fim|final) de semana retrasado") { calendar.weekend(1) }
    days(week, "[(em|nos|os|aos|dos)] dias (de semana|uteis); durante a semana; no meio da semana; em dia (de semana|util); [(em|nos|os|aos|dos)] dias da semana normais; de (segunda|seg) a (sexta|sex)")
    days(Which.Kind(DayKind.WORK), "[(em|nos|os|aos|dos)] (dia|dias) (de|em|do) [que] trabalho; quando {trabalhar}; [(em|nos|os)] (dia|dias) (em que|que) {trabalhar}; no trabalho; trabalhando")
    days(Which.Kind(DayKind.OFF), "[(em|nos|os|aos|dos)] (dia|dias) (de folga|livre|livres|sem trabalho); [(nas|as|das|de|na|em)] (folga|folgas); quando (estou de folga|{folgar}); [(em|nos|os)] (dia|dias) (em que|que) nao {trabalhar}")
    days(Which.Holiday, "[(em|nos|os|aos|dos|no|o|do)] (feriado|feriados); [(em|nos)] dias de feriado")
    say("[(as|aos|nas|nos|das|dos|os|toda|todas|todas as|todo|todos|todos os|cada)] @days; (toda|todo|cada) @day; em (dia de|dias de) @day; em @days") { Sense.Days(Which.Weekdays(setOf(at(0)))) }
    say("[(na|no|da|do|a|o|de)] @day") { Sense.Days(Which.Weekdays(setOf(at(0))), calendar.day(calendar.weekday(at(0)))) }
    one("[(na|no|da|do|a|o|nesta|neste|nessa|nesse|esta|este)] [ultima] @day (passada|passado); [(na|no|da|do|a|o|nesta|neste)] (ultima|ultimo) @day; (nesta|neste|nessa|nesse|desta|deste|dessa|desse) @day") {
        calendar.day(calendar.weekday(at(0)))
    }
    one("[(na|no|da|do|a|o)] @day (retrasada|retrasado)") { calendar.day(calendar.weekday(at(0), 1)) }
    say("de @day a @day") {
        val (first, last) = at<DayOfWeek>(0) to at<DayOfWeek>(1)
        Sense.Days(Which.Weekdays(generateSequence(first) { if (it == last) null else it + 1 }.toSet()))
    }

    listOf("segunda segundo", "terceira terceiro", "quarta quarto", "quinta quinto", "sexta sexto").forEachIndexed { i, names -> say(Sense.Nth(i + 2), "[(a|o|as|os|minha|meu)] (${names.replace(' ', '|')})") }

    val future = Sense.No(Understood.Why.FUTURE)
    say(future, "amanha; depois de amanha; [(na|no|da|do|a|o)] @unit que vem; [(na|no|da|do|a|o|nos|nas)] (proximo|proxima|proximos|proximas) [@n] @units; no futuro; vou conseguir")
}
