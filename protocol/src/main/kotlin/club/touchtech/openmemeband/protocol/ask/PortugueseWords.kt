package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.ask.Limit.Than
import club.touchtech.openmemeband.protocol.ask.Understood.Why

/** The pulse, by any of its names. */
private const val PULSE = "(frequencia cardiaca|frequencia|fc|batimento|batimentos|batimento cardiaco|batimentos cardiacos|batida|batidas|pulso|pulsacao|pulsacoes|bpm|ritmo cardiaco|freq|freq cardiaca)"

/** How much a workout takes, or a day. */
private const val TOUGH = "pesado|pesada|pesados|pesadas|intenso|intensa|intensos|intensas|puxado|puxada|puxados|puxadas|duro|dura|dificil|cansativo|cansativa"
private const val EASY = "leve|leves|facil|tranquilo|tranquila"

/** While one sleeps. */
private const val ASLEEP = "(dormindo|da noite|na noite|a noite|de noite|noturno|noturna|noturnos|durante o sono|no sono|do sono|durante a noite)"
private const val MINE = "(meu|minha|meus|minhas|o|a|os|as)"

internal fun Lexicon.portugueseWords() {
    nights()
    numbers()
    doings()
    workouts()
    notes()
    asking()
    comparing()
    causing()
    refusing()
    fillers()
}

private fun Lexicon.thing(key: String, patterns: String) = say(Sense.Thing(key), patterns)
private fun Lexicon.act(verb: Verb, patterns: String) = say(patterns) { Sense.Act(verb, tense) }

private fun Lexicon.nights() {
    thing("sleep", "sono; sonos; (horas|hora|minutos|tempo|tempo total|duracao|duracao total|quantidade|total de horas) (de|do) [$MINE] sono; (horas|hora|tempo) (dormidas|dormida|dormido|dormidos); sono total")
    say(listOf(Sense.Thing("sleep"), Sense.Of(Measure.NIGHTS)), "(noite|noites) de sono; (noite|noites) dormidas; (noite|noites) dormida")
    say("(minha|essa|nessa|desta|dessa|a) noite de sono") { calendar.night(now.today)?.let { listOf(Sense.Thing("sleep"), Sense.Time(it)) } }
    thing("deep", "profundo; [(horas|hora|tempo|quantidade|minutos|fase|fases|estagio)] [(de|do)] [$MINE] sono (profundo|pesado|reparador); sono mais profundo; (fase|fases|estagio) (profunda|profundas|profundo)")
    thing("rem", "[(horas|hora|tempo|quantidade|minutos|fase|fases|estagio)] [(de|do)] [$MINE] sono rem; (fase|fases|estagio) rem; rem; sono dos sonhos")
    thing("light", "[(horas|hora|tempo|quantidade|minutos|fase|fases|estagio)] [(de|do)] [$MINE] sono (leve|superficial); (fase|fases|estagio) (leve|leves)")
    thing("awake", "(tempo|minutos|horas) (acordado|acordada|desperto|desperta|em vigilia); vigilia; tempo sem dormir")
    act(Verb.STAY_AWAKE, "({ficar}|{estar}|{passar}) (acordado|acordada|desperto|desperta); {ficar} sem dormir")
    thing("bedtime", "(horario|horarios|hora) (de|para|pra|que eu|que|em que|em que eu) [(ir|vou)] [me] [(para a|pra|pra a|a|para)] (dormir|deitar|durmo|deito|adormecer|adormeco|cama); (inicio|comeco) do [meu] sono; hora do [meu] sono; hora de pegar no sono; horario do [meu] sono")
    say("(horario|hora) (que|em que) [eu] [{ir}] [me] ({dormir}|{deitar}|{adormecer})") { listOf(Sense.Thing("bedtime"), Sense.Told(tense)) }
    thing("wake", "(horario|horarios|hora) (de|para|pra|que eu|que|em que|em que eu) [me] (acordar|levantar|despertar|acordo|levanto|desperto); (horario|hora) do despertar; (fim|final|termino) do [meu] sono")
    say("(horario|hora) (que|em que) [eu] [me] ({acordar}|{levantar}|{despertar})") { listOf(Sense.Thing("wake"), Sense.Told(tense)) }
    thing("bedtime_off", "(regularidade|constancia|consistencia|irregularidade|variacao|rotina) (do|de|no|dos|da|nos) [$MINE] (sono|horario|horarios|hora) [de (dormir|sono)]; rotina de sono; jet lag social")
    for ((words, more) in listOf("" to null, "mais" to Cue.MORE, "menos" to Cue.LESS, "muito" to Cue.MUCH, "pouco" to Cue.LITTLE)) {
        say("({demorar}|{levar}|{gastar}|{custar}) $words (para|pra|a|ate|p) [(conseguir|eu)] (dormir|adormecer|pegar no sono|cair no sono)") { listOfNotNull(Sense.Act(Verb.DOZE_OFF, tense), more) }
    }
    thing("until_asleep", "(tempo|minutos) (para|pra|ate|p) [eu] (adormecer|dormir|pegar no sono|cair no sono); latencia [(do|de) sono]; tempo de latencia")
    thing("sleep_score", "(pontuacao|nota|score|qualidade|pontos) (do|de|no|da|na|em|das|dos) [$MINE] (sono|noite|noites|sonos)")
    say("(pontuacao|score)") { listOf(Sense.Thing("sleep_score"), Sense.Of(Measure.POINTS)) }
    thing("rating", "(avaliacao|nota) (que|q) [eu] (dei|dou) (para|pra|a|ao|pro|para o|para a) [$MINE] (sono|noite|noites)")
    act(Verb.MOVE, "[me] {mexer} [na cama]; me {mexer} [(dormindo|a noite|de noite|durante o sono|no sono)]")
    thing("wakeups", "despertares; (numero|quantidade) de despertares; microdespertares; (interrupcao|interrupcoes) [(do|no) [$MINE] sono]")
    say(listOf(Sense.Thing("sleep"), Cue.NEED), "(divida|deficit|debito|falta|atraso) de [horas de] sono; sono (atrasado|acumulado|em atraso); (devendo|devo) [horas de] sono")
    thing("moves", "(movimentos|movimento|movimentacao|agitacao) (dormindo|no sono|durante o sono|no meu sono|a noite|da noite|na cama)")
    thing("evening_light", "luz antes de dormir; luz a noite antes de dormir")
    thing("night_light", "luz (durante o sono|enquanto durmo|dormindo|de noite|a noite|no quarto|de madrugada)")
    thing("bright_light", "luz (forte|do dia|natural|do sol|solar); (tempo|minutos|horas) (de|na|no|ao) (luz|sol|claridade)")
}

private fun Lexicon.numbers() {
    // The heart
    thing("resting_hr", "$PULSE (de|em|no|do) [meu] repouso; [em] repouso; fcr; frequencia basal; $PULSE (parado|parada); coracao [(bate|batendo|esta batendo|anda batendo|batia|tem batido)]")
    thing("sleep_hr", "$PULSE $ASLEEP")
    say(listOf(Sense.Thing("sleep_hr"), Cue.AVERAGE), "$PULSE (medio|media|medios|medias) $ASLEEP")
    thing("night_low", "$PULSE (minima|minimo|mais baixa|mais baixo) $ASLEEP; minima da noite")
    say(listOf(Sense.Thing("night_low"), Cue.SMALLEST), "(menor|menores|minima|minimo) $PULSE $ASLEEP")
    say("(menor|minima|minimo) $PULSE (da noite|na noite)") { calendar.night(now.today)?.let { listOf(Sense.Thing("night_low"), Cue.SMALLEST, Sense.Time(it)) } }
    thing("heart_rate", "$PULSE; $PULSE do [meu] coracao; (batimentos|batidas) por minuto")
    say(listOf(Sense.Thing("heart_rate"), Cue.MORE), "coracao (bate|bateu|batia|batendo|acelera|acelerou) mais [(rapido|forte|acelerado)]")
    say(listOf(Sense.Thing("heart_rate"), Cue.LESS), "coracao (bate|bateu|batia|batendo) (menos|mais (devagar|lento|calmo))")
    thing("hr_max", "$PULSE (maxima|maximo|maximos|maximas); (pico|picos) (de|do|da) [$MINE] $PULSE; $PULSE de pico; fcmax; fc max")
    say(listOf(Sense.Thing("hr_max"), Cue.GREATEST), "(maior|maiores) $PULSE; $PULSE (mais alta|mais alto|mais altos|mais altas)")
    thing("hr_min", "$PULSE (minima|minimo|minimos|minimas); fcmin; fc min")
    say(listOf(Sense.Thing("hr_min"), Cue.SMALLEST), "(menor|menores) $PULSE; $PULSE (mais baixa|mais baixo|mais baixos|mais baixas)")
    thing("hrv", "vfc; hrv; vrc; (variabilidade|variacao) (cardiaca|da frequencia cardiaca|de frequencia cardiaca|da frequencia|dos batimentos|dos batimentos cardiacos|do coracao|da fc|do ritmo cardiaco)")
    say(listOf(Sense.Thing("hrv"), Cue.SPREAD), "variabilidade")
    say(
        listOf(Sense.Thing("alerts"), Sense.Of(Measure.TIMES)),
        "(alerta|alertas|aviso|avisos|notificacao|notificacoes) [(de|do|da|sobre)] [$MINE] [$PULSE] [(alto|alta|altos|altas|baixo|baixa|baixos|baixas)]; " +
            "[a pulseira] [me] (avisou|alertou|avisa|alerta) [(de|do|da|sobre|que)] [$MINE] [$PULSE] [(estava|ficou|passou)] [(alto|alta|altos|baixo|baixa|baixos)]",
    )

    thing("pressure", "pressao; pressao (arterial|sanguinea); pressoes; pa")
    thing("systolic", "[pressao] [arterial] sistolica; pressao maxima; maxima da pressao; pressao alta e baixa")
    thing("diastolic", "[pressao] [arterial] diastolica; pressao minima; minima da pressao")

    // Breathing
    thing("spo2", "spo2; sp o2; spo 2; spo; o 2; o2; [(nivel|niveis) de] oxigenio [(no|do) sangue]; oxigenio sanguineo; saturacao [(de|do) oxigenio] [no sangue]; [(nivel|niveis) de] oxigenacao [(do|no) sangue]; sat")
    say(Sense.Thing("spo2_alerts"), "(alerta|alertas|aviso|avisos) (de|do) oxigenio [baixo]")
    thing("breathing", "respiracao; respiracoes; (respiracoes|respiracao) por minuto; [(frequencia|taxa)] (respiratoria|respiratorio|de respiracao); frequencia da respiracao; ritmo respiratorio")
    act(Verb.BREATHE, "{respirar} [por minuto]")
    thing("cpap_use", "cpap; bipap; (uso|horas|hora|tempo|minutos) (de|do|no|com o|com) [uso do] (cpap|aparelho|mascara|bipap); mascara")
    thing("cpap_events", "iah; ahi; (apneias|apneia|eventos|hipopneias|pausas) (por|a cada) hora [(no|do|com o|usando o) cpap]; apneias; (apneias|eventos|pausas) (respiratorias|respiratorios); indice (de|das) (apneia|apneias) [e (hipopneia|hipopneias)]; eventos (de apneia|respiratorios)")

    // Moving
    thing("steps", "passos; passo; (numero|contagem|quantidade) de passos; passadas")
    thing("active", "(minutos|minuto|tempo|horas) (ativos|ativo|ativas|em atividade|de atividade|de atividade fisica|de movimento|em movimento); (nivel|niveis) de (atividade|atividades) [(fisica|fisicas)]; atividade [fisica]; ativo; ativa; (sedentario|sedentaria|sedentarismo)")
    say("(sedentario|sedentaria|sedentarismo)") { listOf(Sense.Thing("active"), Cue.LOW) }
    act(Verb.STAND, "({ficar}|{estar}|{passar}) [(em|de)] pe")
    thing("standing", "(hora|horas|tempo|minutos) (em|de) pe; (em|de) pe")
    thing("distance", "distancia; distancias; quilometragem; distancia (percorrida|andada|caminhada|total)")
    thing("active_kcal", "caloria; calorias; kcal; (calorias|caloria|kcal) (ativas|ativa|gastas|gasta|queimadas|queimada|perdidas); (gasto|queima) (calorico|calorica|de calorias|energetico); energia gasta; calorias (de|em) atividade")
    thing("total_kcal", "(caloria|calorias|kcal) (total|totais) [(gastas|queimadas)]; (gasto|queima) (calorico|calorica|de calorias|energetico) total; total de (calorias|kcal) [(gastas|queimadas)]; (gasto|consumo) total de (calorias|energia); gasto total")
    thing("floors", "andares; lances; (lance|lances) de (escada|escadas); escada; escadas; degraus; pisos")
    act(Verb.CLIMB, "{subir}; {subir} [(de|a|as|pelas|pela)] (escada|escadas)")
    thing("climb", "elevacao; altimetria; (ganho|ganhos) de elevacao; subida; subidas; subida acumulada; desnivel")
    thing("movement", "(indice|pontuacao) de movimento")

    // What the body can do
    thing("vo2", "vo2; vo2max; (vo2|vo 2|vo) (max|maximo|maxima); vo 2; [(nivel de|meu)] (condicionamento|preparo|aptidao|capacidade) [(fisico|fisica|cardio|cardiaco|cardiorrespiratorio|cardiorrespiratoria|aerobico|aerobica|cardiovascular)]; folego; forma fisica; cardio")
    thing("effort", "esforco [(do dia|diario|fisico)]; carga [(do dia|diaria|de treino|de esforco)]")

    // The body
    thing("weight", "peso; pesos; massa corporal; peso corporal; balanca; quilos; quilo; kg")
    thing("body_fat", "[(percentual|porcentagem|taxa|indice|nivel|percentagem|%) de] gordura [(corporal|do corpo)]; bf")
    thing("visceral", "[(nivel|indice) de] gordura visceral; visceral")
    thing("muscle", "[(percentual|porcentagem|quantidade|percentagem|%) de] (massa muscular|musculo|musculos|musculatura)")
    thing("lean_mass", "massa magra")
    thing("bmi", "imc; indice de massa [corporal]")
    thing("bmr", "metabolismo [(basal|de repouso)]; taxa metabolica [basal]; tmb; gasto basal; (calorias|caloria) basais")
    thing("body_water", "agua (corporal|no corpo|do corpo)")
    thing("bone_mass", "massa ossea")
    thing("height", "altura; estatura")

    // How rested it is
    thing("readiness", "recuperacao; prontidao; [{estar}] (recuperado|recuperada); disposicao fisica")
    act(Verb.REST, "[me] {descansar}; [me] {recuperar}")
    say(
        listOf(Sense.Thing("readiness"), Cue.HOW),
        "[{estar}] (pronto|pronta|apto|apta|recuperado|recuperada|descansado|descansada|em condicoes) (para|pra|de) [(um|o|meu)] (treinar|treino|correr|malhar|exercicio|corrida|me exercitar|pedalar); " +
            "(devo|posso|deveria|poderia|da pra|da para|vale a pena|e bom|e melhor|melhor) [eu] (treinar|correr|malhar|descansar|me exercitar|pegar leve|pegar pesado|pedalar|nadar|fazer exercicio)",
    )
    say("[{estar}] (descansado|descansada|recuperado|recuperada)") { Sense.Act(Verb.REST, tense) }
    thing("stress", "[(nivel|niveis) (de|do)] [$MINE] (estresse|stress|estres|tensao); (estressado|estressada|stressado|stressada|tenso|tensa); estressante; estressantes")
    act(Verb.STRESS, "me {estressar}; {estressar}")
    say(Sense.Thing("stress_alerts"), "(alerta|alertas|aviso|avisos) (de|do) (estresse|stress)")

    // What is measured by others, or typed
    thing("glucose", "glicose; glicemia; acucar no sangue; glicose no sangue; acucar")
    thing("skin_temp", "temperatura (da|na) [minha] pele; temperatura (dormindo|da noite|do pulso|a noite|durante o sono|no pulso)")
    thing("body_temp", "temperatura [(corporal|do corpo)]; febre")
    thing("basal_temp", "temperatura basal")
    thing("water", "agua; hidratacao; (copos|litros|copo|litro|quantidade|consumo|ml) de agua; liquido; liquidos")
    thing("food", "(calorias|kcal|caloria) (ingeridas|consumidas|comidas|que comi|que como); alimentacao; comida; (ingestao|consumo) [(calorico|calorica|de calorias)]; dieta")
    thing("protein", "proteina; proteinas; (gramas|quantidade) de (proteina|proteinas)")
    thing("carbs", "(carboidrato|carboidratos|carbo|carbos); (gramas|quantidade) de (carboidrato|carboidratos)")
    thing("energy", "disposicao [(de|da|pela) manha]; energia [(de|da|pela) manha]")
    say(listOf(Sense.Thing("energy"), Cue.HIGH), "disposto; disposta")
    say(listOf(Sense.Thing("energy"), Cue.LOW), "cansaco; cansado; cansada; exausto; exausta")
    thing("mood", "humor; estado de espirito; animo; estado emocional")
    thing("mindfulness", "meditacao; meditacoes; (minutos|tempo) de meditacao; mindfulness; atencao plena")
    act(Verb.MEDITATE, "{meditar}")
    thing("symptoms", "sintoma; sintomas")
}

private fun Lexicon.doings() {
    act(Verb.SLEEP, "{dormir}")
    act(Verb.GO_TO_BED, "[me] {deitar}; {ir} [me] (dormir|deitar); {ir} (para a|pra a|pra|para|a|pro) cama; {cair} na cama")
    act(Verb.FALL_ASLEEP, "{adormecer}; {pegar} no sono; {cair} no sono")
    act(Verb.WAKE, "[me] {acordar}; [me] {levantar} [da cama]; {despertar}; {sair} da cama")
    say(Sense.Act(Verb.WAKE, Tense.PRESENT), "(tenho|venho|ando) [me] (acordado|levantado|despertado)")
    act(Verb.WALK, "{andar}; {caminhar}; {andar} a pe")
    act(Verb.WEIGH, "[me] {pesar}")
    act(Verb.LOSE, "{perder}; {emagrecer}; {perder} (peso|quilos|quilo|kg)")
    act(Verb.GAIN, "{ganhar}; {engordar}; {ganhar} (peso|quilos|quilo|kg)")
    act(Verb.DRINK, "{beber}; {tomar}; {ingerir}; {consumir}")
    act(Verb.EAT, "{comer}; {ingerir}; {consumir}")
    act(Verb.BURN, "{queimar}; {gastar}")
    act(Verb.USE, "{usar}")
    act(Verb.MEASURE, "{medir}; {aferir}; {anotar}; {registrar}; {tirar} [a] pressao")
}

private fun Lexicon.workouts() {
    say(Sense.Sport(null), "treino; treinos; treinamento; treinamentos; exercicio; exercicios; exercicio fisico; exercicios fisicos; malhacao; ginastica; aula; aulas; sessao; sessoes [de (treino|treinos|exercicio)]")
    say(listOf(Sense.Sport(null), Sense.Of(Measure.SPORTS)), "esporte; modalidade; atividade fisica; tipo de (treino|exercicio|esporte|atividade)")
    say(listOf(Sense.Sport(null), Sense.Of(Measure.SPORTS, many = true)), "(esportes|modalidades|atividades fisicas|atividades) [diferentes]; tipos [diferentes] de (treino|treinos|exercicio|exercicios|esporte|esportes|atividade)")
    say(listOf(Sense.Sport(null), Sense.Of(Measure.SPORTS), Cue.OF_ALL), "(treino|exercicio|esporte|modalidade|atividade) (favorito|favorita|preferido|preferida)")
    say(listOf(Sense.Sport(null), Sense.Per(Grain.SPORT, each = true)), "(por|cada|em cada|de cada|com cada) (esporte|modalidade|atividade|tipo de (treino|exercicio|esporte|atividade))")
    act(Verb.TRAIN, "{treinar}; {praticar}; [me] {exercitar}; {fazer} [um|algum] (exercicio|exercicios|atividade fisica|ginastica|esporte|esportes)")
    act(Verb.LIFT, "{malhar}")
    fun sport(name: String, patterns: String) = say(Sense.Sport(name), patterns)
    sport(Sports.RUN, "corrida; corridas; cooper; jogging; corridinha; trote")
    sport(Sports.TREADMILL, "esteira; esteira ergometrica; (corrida|corridas) (na|de|em) esteira")
    sport(Sports.TRAIL_RUN, "(corrida|corridas) (na|de|em) (trilha|trilhas); trail run; trail running")
    act(Verb.RUN, "{correr}")
    sport(Sports.WALK, "caminhada; caminhadas")
    sport(Sports.RIDE, "pedal; pedais; pedalada; pedaladas; bicicleta; bike; bici; ciclismo; pedalar")
    sport(Sports.INDOOR_RIDE, "[bicicleta] ergometrica; spinning; (aula|aulas) de (spinning|bike); (bike|bicicleta|ciclismo) indoor")
    act(Verb.RIDE, "{pedalar}; {andar} de (bicicleta|bike|bici)")
    sport(Sports.SWIM, "natacao; piscina")
    act(Verb.SWIM, "{nadar}")
    sport(Sports.STRENGTH, "musculacao; academia; treino de (forca|musculacao|peso|pesos); treinos de (forca|musculacao|peso|pesos); (levantamento|levantar) (de peso|peso|pesos); levantei peso")
    sport(Sports.FOOTBALL, "futebol; pelada; peladas; futsal; bola; (jogo|jogos|partida|partidas) de (futebol|bola|futsal)")
    sport(Sports.YOGA, "ioga; yoga")
    sport(Sports.HIKE, "trilha; trilhas")
    say(Sense.Fig(Figure.PACE), "ritmo; pace")
    say(listOf(Sense.Fig(Figure.PACE), Sense.Of(Measure.KMH)), "velocidade; velocidades")
    say(Sense.Of(Measure.HOURS), "duracao; tempo; hora; horas; demora")
    say("{durar}") { listOf(Sense.Of(Measure.HOURS), Sense.Told(tense)) }
    say(Sense.Of(Measure.MINUTES), "minuto; minutos; min")
    say(Sense.Of(Measure.KM), "km; kms; quilometro; quilometros; kilometros")
    say(Sense.Of(Measure.METERS), "metro; metros")
    say(Sense.Of(Measure.KG), "quilos; quilo; kg; kilos")
    say(Sense.Of(Measure.LITERS), "litro; litros")
    say(Sense.Of(Measure.GLASSES), "copo; copos")
    say(Sense.Of(Measure.KCAL), "calorias; caloria; kcal")
    say(Sense.Of(Measure.GRAMS), "grama; gramas")
    say(Sense.Of(Measure.TIMES), "vez; vezes")
    say(Sense.Of(Measure.DAYS), "dia; data; em (um|1) [(unico|so|mesmo)] dia; num [(unico|so|mesmo)] dia; no mesmo dia")
    say(Sense.Of(Measure.WEEKS), "na mesma semana")
    say(Sense.Of(Measure.MONTHS), "no mesmo mes")
    say(Sense.Of(Measure.NIGHTS), "noite; a noite; em uma [(unica|so)] noite; numa [(unica|so)] noite")
    say(Sense.Of(Measure.DAYS, many = true), "dias; datas")
    say(Sense.Of(Measure.NIGHTS, many = true), "noites")
    for ((one, many, unit) in listOf(Triple("semana", "semanas", Measure.WEEKS), Triple("mes", "meses", Measure.MONTHS), Triple("ano", "anos", Measure.YEARS))) {
        say(Sense.Of(unit), one)
        say(Sense.Of(unit, many = true), many)
    }
    say(Sense.Of(Measure.WEEKDAYS), "(dia|dias) da semana")
    say(Sense.Days(Which.Workouts(null, there = false)), "[(em|nos|os|aos|dos)] (dia|dias) de descanso")
    say(listOf(Sense.Sport(Sports.RUN), Sense.Value(21_097.5, Measure.METERS)), "meia maratona; meias maratonas")
    say(listOf(Sense.Sport(Sports.RUN), Sense.Value(42_195.0, Measure.METERS)), "maratona; maratonas")
}

private fun Lexicon.notes() {
    fun tag(key: String, patterns: String) = say(Sense.Tag(key), patterns)
    tag("alcohol", "alcool; alcoolica; [(bebida|bebidas)] (alcoolica|alcoolicas); bebida; bebidas; bebedeira; cerveja; cervejas; vinho; vinhos; chope; chopp; drinque; drinques; drink; drinks; cachaca; whisky; uisque; destilado; destilados; ressaca; (cachacinha|cervejinha|birita)")
    tag("caffeine", "(cafe|cafes|cafezinho|cafezinhos|cafeina|cappuccino|capuccino|energetico|energeticos) [(a|de|da) (tarde|noite)]; cafe tarde; cafe [bem] tarde; cafe depois do almoco; cafe antes de dormir")
    tag("late_workout", "({treinar}|{malhar}|{correr}|{exercitar}) (a noite|de noite|tarde|tarde da noite|antes de dormir|no fim do dia); (treino|treinos|exercicio|exercicios|corrida|academia) (a noite|de noite|noturno|noturnos|noturna|tarde|tarde da noite|antes de dormir); {fazer} (exercicio|exercicios) (a noite|de noite|tarde)")
    tag("screen", "[({usar}|{mexer}|{ficar})] [(o|a|no|na|com o)] (celular|tela|telas|televisao|tv|telefone|telinha) [(antes de dormir|a noite|na cama|de noite|tarde|ate tarde|antes de deitar)]")
    tag("travel", "viagem; viagens; {viajar}; (estou|estava) viajando; {estar} fora de casa")
    say(Sense.Tag("travel", there = false), "em casa; na minha casa")
    tag("illness", "[({estar}|{ficar})] (doente|doentes|gripado|gripada|resfriado|resfriada|mal de saude); doenca; doencas; gripe; resfriado; covid; adoeco; adoeci")
    tag("shift_work", "plantao; plantoes; (mudanca|troca) de turno; turno; turnos; turno da noite; {trabalhar} (a noite|de noite|de madrugada)")
    tag("atypical", "(noite|noites) (atipica|atipicas|estranha)")
    tag("noise", "barulho; barulhos; ruido; ruidos")
    tag("nap", "cochilo; cochilos; soneca; sonecas; sesta; {cochilar}; {tirar} (um|uma) (cochilo|soneca|sesta); {dormir} (a|de) tarde; {dormir} depois do almoco")
    tag("stress", "dia estressante; dias estressantes")
}

private fun Lexicon.asking() {
    say(Cue.HOW_MUCH, "quanto; quantos; quanta; quantas; qto; qtos; qta; qtas; qnt; qnts; qntos; qntas; qts; qnto; qnta; (de|a|em|por|com) (quanto|quantos|quanta|quantas); quanto (e|foi) [que]; (numero|quantidade) de")
    say(listOf(Cue.HOW_MUCH, Sense.Of(Measure.HOURS)), "(quanto|qto|qnt|qnto) tempo; por quanto tempo; durante quanto tempo")
    say(Cue.WHAT, "qual; quais; que; q; (a|o|as|os|em|na|no|de|com|para) (qual|quais|que); qual (e|foi|era|sera) [(o|a)]; quais (sao|foram) [(os|as)]; o que (e|foi); qual que e")
    say(listOf(Cue.WHAT, Cue.WHAT_DOES), "o que; oque; o q; oq; quem")
    say(Cue.WHAT_TIME, "horario; horarios; [(a|as)] (que|q) (horas|hora) [(e que|que|foi que)]; [(em|a)] qual (horario|hora); [(em|a)] que horario")
    say(Cue.HOUR_OF_DAY, "[(em|a)] (que|qual) (horas|hora|horario|parte|periodo|momento|turno) do dia; [(em|a)] (que|qual) (periodo|turno); [(a|na)] hora do dia; [(a|na)] (hora|horario) [(em que|que|q)]")
    say(Cue.WHEN, "quando; qdo; qnd; qndo; quando (e|foi) [que]; em que (momento|epoca|altura|data)")
    say(Cue.IF, "quando; qdo; qnd; qndo; se; caso; sempre que; toda vez que; todas as vezes que; cada vez que; nas vezes (que|em que); enquanto; ao")
    say(listOf(Cue.IF, Sense.Of(Measure.DAYS)), "[(nos|em|os|aos|dos|no|ao|do|o)] (dias|dia) (em que|que|q|de|com|quando|onde|do|da) [eu]")
    say(listOf(Cue.IF, Sense.Of(Measure.NIGHTS)), "[(nas|em|as|das|na|a|da)] (noites|noite) (em que|que|q|de|com|quando|onde|do|da) [eu]")
    say(listOf(Cue.WITHOUT, Sense.Of(Measure.DAYS)), "[(nos|em|os|aos|dos|no|do|o)] (dias|dia) sem")
    say(listOf(Cue.WITHOUT, Sense.Of(Measure.NIGHTS)), "[(nas|em|as|das|na|da|a)] (noites|noite) sem")
    say(Cue.HOW, "o que (aconteceu|houve|esta acontecendo|ta acontecendo) com; como; cm; como (e|foi|esta|estao|vai|vao|anda|andam|ta|tao|estava|ficou|fica) [que]; como e que (esta|vai|anda|estao|foi); de que (jeito|forma|maneira); a quantas anda")
    say(Cue.WHY, "(por que|porque|pq|por q|porq) [(motivo|razao|sera que)]; qual (o|a|foi o|foi a|e o|e a) (motivo|causa|razao|explicacao) [(de|do|da)]; o que (causou|explica); (motivo|motivos|razao|causa|causas) (de|do|da|para|pra)")
    say(Cue.HOW_LONG_AGO, "(ha|a|faz|fazem|tem) quanto tempo [que]; (ha|a|faz|fazem|tem) (quantos|quantas|qts|qnts) (dias|noites|anos) [(que|eu)]; quanto tempo (faz|tem|ha) [que]; (quantos|quantas) (dias|noites) (faz|fazem|tem|ha) [que]; desde quando; (ha|faz) [muito] tempo [que]; faz tempo [que]")
    for ((unit, name) in listOf(Measure.WEEKS to "semanas", Measure.MONTHS to "meses")) {
        say(listOf(Cue.HOW_LONG_AGO, Sense.Of(unit, many = true)), "(ha|a|faz|fazem|tem) (quantos|quantas|qts|qnts) $name [(que|eu)]; (quantos|quantas) $name (faz|fazem|tem|ha) [que]")
    }
    say(Cue.HOW_OFTEN, "com (que|qual) frequencia; de quanto em quanto tempo; quao (frequentemente|frequente)")

    say(Cue.AVERAGE, "media; medio; medias; medios; [(em|na|de)] media; (media|valor medio|tempo medio) [(de|do|da|dos|das)] [(tempo|horas)]; valor medio; medio de; por media")
    say(Cue.TOTAL, "total; totais; [ao] todo; ao todo; no total; no todo; soma; somando; somado; somados; somadas; somatorio; acumulado; acumulada; tudo junto; soma (de|do|da|dos|das); total (de|do|da|dos|das)")
    say(Cue.MEDIAN, "mediana; valor mediano; mediano")
    say(Cue.SPREAD, "varia; variam; variou; variaram; variando; variacao; variacoes; oscila; oscilou; oscilacao; oscilam; oscilando; desvio; desvio padrao; amplitude; variar; oscilar")
    say(Cue.SHARE, "[(em|a|o|de)] [que] (porcentagem|percentual|percentagem|proporcao|fracao|parte|parcela) [(de|do|da|dos|das)]; que parte (de|do|da|dos|das); %; por cento")
    say(Cue.REGULAR, "[sempre] (no|nos|na|nas) (mesmo|mesmos|mesma|mesmas) (horario|horarios|hora|horas); regular; regulares; constante; consistente; irregular; irregulares; estavel; baguncado")
    say(Cue.TREND, "tendencia; tendencias; trajetoria; rumo")
    say(Cue.HISTORY, "evolucao; historico; historia; grafico; graficos; progresso; progressao; serie historica; curva; ao longo (do tempo|dos dias|das semanas|dos meses|do mes|do ano); linha do tempo; tabela; lista; listar; liste; detalhe; detalhes")
    say(Cue.NORMAL, "normal; normais; habitual; habituais; tipico; tipica; tipicos; usual; usuais; padrao; esperado; esperada; dentro (do normal|da media|do esperado|do padrao|da normalidade); de costume; comum; [(e|esta)] normal para mim; normal (para|pra) mim")
    say(Cue.USUALLY, "normalmente; geralmente; em geral; no geral; tipicamente; habitualmente; usualmente; de costume; costumeiramente; quase sempre; sempre")
    say("{costumar}") { listOf(Cue.USUALLY, Sense.Told(tense)) }
    say(Cue.ENOUGH, "suficiente; suficientes; suficientemente; [(o|a)] (suficiente|bastante|necessario|recomendado|ideal); adequado; adequada; direito; que chega; como deveria; como devia")
    say(Cue.GOOD, "controlado; controlada; controlados; controladas; sob controle; equilibrado; equilibrada; bem; bom; boa; bons; boas; otimo; otima; otimos; otimas; saudavel; saudaveis; legal; ok; em ordem; em dia; excelente; satisfatorio; satisfatoria; direitinho; melhorzinho; tranquilo; tranquila")
    say(Cue.BAD, "mal; mau; ruim; ruins; pessimo; pessima; pessimos; pessimas; horrivel; horriveis; terrivel; terriveis; preocupante; fraco; fraca; malzao; mal pra caramba")
    say(Cue.HIGH, "alto; alta; altos; altas; elevado; elevada; elevados; elevadas; acelerado; acelerada; (acima|maior|maiores|mais alto|mais alta|mais|mais rapido|mais rapida|mais acelerado|mais acelerada|mais forte) [(do|da|de|que|que o|do que o|do que a|que a|do que|do que de)] [$MINE] (normal|media|habitual|esperado|costume|usual|padrao|recomendado)")
    say(Cue.LOW, "baixo; baixa; baixos; baixas; reduzido; reduzida; baixinho; baixinha; (abaixo|menor|menores|mais baixo|mais baixa|menos|mais devagar|mais lento|mais lenta) [(do|da|de|que|que o|do que o|do que a|que a|do que|do que de)] [$MINE] (normal|media|habitual|esperado|costume|usual|padrao|recomendado)")
    say(Cue.MUCH, "muito; muita; muitos; muitas; mto; mta; mt; demais; bastante; tanto; tanta")
    say(Cue.LITTLE, "pouco; pouca; poucos; poucas; pouquinho; quase nada; insuficiente; insuficientes; de menos; mal da")
    say(Cue.LATE, "tarde; muito tarde; tarde demais; tardiamente")
    say(Cue.EARLY, "cedo; muito cedo; cedo demais; cedinho")
    say("({dever}|{precisar}|{ter} (que|de))") { listOf(Cue.NEED, Sense.Told(tense)) }
    say(Cue.NEED, "recomendado; recomendada; recomendavel; ideal; necessario; necessaria; necessidade [de]; seria bom; preciso de")
    say(Cue.EVER, "ja; alguma vez; algum dia; na vida; na minha vida; nunca [na vida]; jamais")
    say(Cue.ALL_OF_IT, "saude; minha saude; [(faca|faz|fazer) [(um|uma)]] (resumo|resuma|balanco|panorama|visao geral|relatorio|apanhado|retrospectiva|parecer|avaliacao|avaliar|avalie|avalia) [(geral|completo|completa)] [(de|do|da|dos|das|sobre)] [$MINE] [saude]; de modo geral; meu corpo; tudo; meus dados; meus numeros; minhas metricas; meu organismo; destaque; destaques; o que [(se|me)] (destaca|destacou|destacam|chama [a] atencao|chamou [a] atencao)")
    say(listOf(Cue.ALL_OF_IT, Sense.Of(Measure.DAYS)), "meu dia")
    say(listOf(Cue.ALL_OF_IT, Sense.Of(Measure.DAYS, many = true)), "meus dias")
    say("(relatorio|resumo|balanco) semanal") { listOf(Cue.ALL_OF_IT, Sense.Time(calendar.last(7, Grain.DAY)!!)) }
    say("(relatorio|resumo|balanco) mensal") { listOf(Cue.ALL_OF_IT, Sense.Time(calendar.last(1, Grain.MONTH)!!)) }
    say(Cue.AT_NIGHT, "a noite; de noite; durante a noite; de madrugada; na madrugada; durante a madrugada; no meio da noite; pela noite; dormindo; enquanto durmo; no sono; durante o sono; por madrugada; da madrugada")
    say(Cue.BY_DAY, "de manha; pela manha; a tarde; de tarde; de dia; durante o dia; pela tarde; da manha; da tarde; na parte da (manha|tarde); acordado; acordada")
    say(Sense.At(HomePressure.Part.MORNING), "de manha; pela manha; da manha; na parte da manha")
    say(Sense.At(HomePressure.Part.AFTERNOON), "a tarde; de tarde; pela tarde; da tarde; na parte da tarde")
    say(Sense.At(HomePressure.Part.EVENING), "a noite; de noite; pela noite")

    say(Sense.Per(Grain.DAY), "por (dia|noite|diaria); ao dia; a cada (dia|noite); (diario|diaria|diarios|diarias); a noite toda; p dia")
    say(listOf(Cue.EACH, Sense.Per(Grain.DAY)), "(todo|todos os) (dia|dias); (toda|todas as) (noite|noites); diariamente")
    say(Sense.Per(Grain.WEEK), "por semana; na semana; semanal; semanais; a cada semana; em uma semana normal")
    say(listOf(Cue.EACH, Sense.Per(Grain.WEEK)), "(toda|todas as) (semana|semanas); semanalmente")
    say(Sense.Per(Grain.MONTH), "por mes; ao mes; mensal; mensais; a cada mes")
    say(listOf(Cue.EACH, Sense.Per(Grain.MONTH)), "(todo|todos os) (mes|meses); mensalmente")
    say(Sense.Per(Grain.YEAR), "por ano; ao ano; anual; anuais; a cada ano")
    say(listOf(Cue.EACH, Sense.Per(Grain.YEAR)), "(todo|todos os) (ano|anos); anualmente")
    say(Sense.Per(Grain.WORKOUT), "por (treino|corrida|pedal|caminhada|sessao|exercicio); (em|a) cada (treino|corrida|pedal|caminhada|sessao); cada (treino|corrida|pedal|caminhada)")
    say(Sense.Per(Grain.DAY, each = true), "[(em|de|a|por)] cada (dia|noite|um dos dias|uma das noites); dia (a|por|apos) dia; noite (a|por|apos) noite")
    say(Sense.Per(Grain.WEEK, each = true), "[(em|de|a|por)] cada semana; semana (a|por|apos) semana")
    say(Sense.Per(Grain.MONTH, each = true), "[(em|de|a|por)] cada mes; mes (a|por|apos) mes")
    say(Sense.Per(Grain.YEAR, each = true), "[(em|de|a|por)] cada ano; ano (a|por|apos) ano")
    say(Sense.Per(Grain.WEEKDAY, each = true), "(por|em cada|a cada|cada|segundo o|conforme o|de acordo com o) dia da semana; (nos|entre os|pelos) dias da semana")
}

private fun Lexicon.comparing() {
    say(Cue.MORE, "+; mais; a mais; bem mais; muito mais; mais de tempo")
    say(listOf(Cue.MORE, Sense.Of(Measure.HOURS)), "mais tempo")
    say(Cue.LESS, "menos; a menos; bem menos; muito menos")
    say(listOf(Cue.LESS, Sense.Of(Measure.HOURS)), "menos tempo")
    say(Cue.BETTER, "melhor; melhores; mais bem; melhorzinho; bem melhor; muito melhor")
    say(Cue.WORSE, "pior; piores; mais mal; bem pior; muito pior")
    say(listOf(Cue.GREATEST, Cue.MORE), "maior; maiores; (mais|bem mais|muito mais) (alto|alta|altos|altas|elevado|elevada|elevados|elevadas|forte|fortes)")
    say(listOf(Cue.SMALLEST, Cue.LESS), "menor; menores; (mais|bem mais|muito mais) (baixo|baixa|baixos|baixas|fraco|fraca)")
    say(listOf(Cue.GREATEST, Cue.MORE, Cue.HARD), "[(bem|muito)] mais ($TOUGH)")
    say(listOf(Cue.SMALLEST, Cue.LESS, Cue.HARD), "[(bem|muito)] mais ($EASY); [(bem|muito)] menos ($TOUGH)")
    say(Cue.GREATEST, "maximo; maxima; maximos; maximas; pico; picos; auge; topo; max; [(o|a)] maximo (de|do|da|que)")
    say(Cue.SMALLEST, "minimo; minima; minimos; minimas; [(o|a)] minimo (de|do|da|que); piso")
    say(Cue.LATER, "mais tarde; bem mais tarde; muito mais tarde")
    say(Cue.EARLIER, "mais cedo; bem mais cedo; muito mais cedo")
    say(listOf(Cue.LONGEST, Cue.MORE), "mais (longo|longa|longos|longas|comprido|comprida|demorado|demorada); (maior|maiores) (duracao|tempo)")
    say(listOf(Cue.SHORTEST, Cue.LESS), "mais (curto|curta|curtos|curtas); (menor|menores) (duracao|tempo)")
    say(Cue.FASTEST, "mais (rapido|rapida|rapidos|rapidas|veloz)")
    say(listOf(Cue.FASTEST, Cue.WHAT), "(a|as|o|os) mais (rapida|rapidas|rapidos|veloz)")
    say(Cue.SLOWEST, "mais (lento|lenta|lentos|lentas|devagar)")
    say(listOf(Cue.BETTER, Sense.Filler()), "top")
    say(Cue.RECORD, "recorde; recordes; record; records; melhor marca; melhores marcas; marca")

    say(Cue.UP, "subindo; sobe; sobem; subiu; subiram; subido; aumentando; aumenta; aumentam; aumentou; aumentaram; aumentado; crescendo; cresce; cresceu; crescido; elevou; eleva; elevando; acelera; aceleram; acelerou; acelerando; acelerar; dispara; disparou; disparando; aumentar; subir; crescer; em alta")
    say(Cue.DOWN, "caindo; cai; caem; caiu; cairam; caido; diminuindo; diminui; diminuem; diminuiu; diminuiram; diminuido; baixando; baixa; baixam; baixou; baixaram; baixado; reduzindo; reduz; reduziu; reduziram; reduzido; descendo; desce; desceu; despencou; diminuir; cair; baixar; reduzir; em queda; em baixa")
    say(Cue.IMPROVES, "melhorando; melhora; melhoram; melhorou; melhoraram; melhorado; melhorar; melhorei; melhoria; melhorias")
    say(Cue.WORSENS, "piorando; piora; pioram; piorou; pioraram; piorado; piorar; piorei")
    say(Cue.CHANGES, "mudou; muda; mudam; mudando; mudaram; mudado; mudar; mudanca; mudancas; alterou; alteracao; alteracoes; alterando; alteraram")

    say(Cue.THAN, "do que; que; que o; que a; do que (o|a|os|as|em|no|na|nos|nas); em relacao (a|ao|aos|as); comparado (com|a|ao|as|aos) [(o|a|os|as)]; comparada (com|a|ao|as) [(o|a)]; comparados (com|a|ao|as|aos); comparando (com|a|ao) [(o|a)]; em comparacao (com|a|ao) [(o|a)]; frente (a|ao); se comparado (com|a|ao) [(o|a)]")
    say(listOf(Cue.THAN, Cue.VERSUS), "contra [(o|a|os|as)]; vs; versus; x")
    say(Cue.COMPARE, "compare; comparar; compara; comparacao [(de|do|da|entre)]; comparativo [(de|do|da|entre)]; comparando; diferenca [(de|do|da|entre|dos|das)]; diferencas; diferente; diferentes; confronte; contraste")
    say(Cue.OR, "ou; ou (no|na|nos|nas|em)")
    say(Cue.AND, "e")
    say(Cue.NOT, "nao; n; num; nem; deixei de")
    say(listOf(Cue.NOT, Cue.EVER), "nunca")
    say(Cue.THE_ONE_BEFORE, "[(na|no|a|o|da|do)] (passada|passado|anterior|retrasada|retrasado)")
    say(Cue.THAN_BEFORE, "(do que|que|que|em relacao a|comparado com|comparado a) (antes|antigamente|o passado); antes; que antes; antigamente")
    say(Cue.OR_MORE, "ou mais; ou (acima|alem|superior); para cima; pra cima; no minimo; ou maior")
    say(Cue.OR_LESS, "ou menos; ou (abaixo|inferior|menor); para baixo; pra baixo; no maximo")

    fun than(than: Than, patterns: String) = say(Sense.Compare(than), patterns)
    say(listOf(Sense.Compare(Than.MORE), Cue.LEVEL), "(acima|alem) (de|dos|das|do|da)")
    say(listOf(Sense.Compare(Than.LESS), Cue.LEVEL), "abaixo (de|dos|das|do|da)")
    than(Than.MORE, "mais (de|que|do que|dos|das|q); (maior|maiores|superior|superiores) (que|do que|a|ao|aos|de); (mais alto|mais alta|mais altos|mais altas) (que|do que|de); >; passados (de|os); por mais de")
    than(Than.AT_LEAST, "pelo menos; ao menos; no minimo; a partir de; ≥; >=; (minimo|minima) de; nao menos (de|que); um minimo de")
    than(Than.LESS, "menos (de|que|do que|dos|das|q); (menor|menores|inferior|inferiores) (que|do que|a|ao|aos|de); (mais baixo|mais baixa|mais baixos|mais baixas) (que|do que|de); <; por menos de; nem")
    than(Than.AT_MOST, "no maximo; ate; ≤; <=; (maximo|maxima) de; nao mais (de|que)")
    say("({passar}|{ultrapassar}) [(de|dos|das|os|as|do|da|a|o)]; {ficar} (acima|alem) (de|dos|das|do|da)") { listOf(Cue.REACHES, Sense.Compare(Than.MORE), Sense.Told(tense)) }
    say("({bater}|{atingir}|{alcancar}|{cumprir}) [(a|os|as|o)]; {chegar} [(a|aos|as|em|nos|nas|na|no|ao|ate)]") { listOf(Cue.REACHES, Sense.Compare(Than.AT_LEAST), Sense.Told(tense)) }
    say("{ficar} abaixo (de|dos|das|do|da)") { listOf(Sense.Compare(Than.LESS), Sense.Told(tense)) }
    say("(mais de|mais que|mais do que) (um|uma)") { listOf(Sense.Compare(Than.MORE), Sense.Value(1.0)) }
    say("(pelo menos|ao menos|no minimo) (um|uma)") { listOf(Sense.Compare(Than.AT_LEAST), Sense.Value(1.0)) }
    say("(so|apenas|somente) @value") { listOf(Sense.Compare(Than.AT_MOST), at<Sense.Value>(0)) }
    say("entre [(as|os|a|o)] @value e [(as|os|a|o)] @value; de @value (a|ate) @value; @value a @value") { Sense.Between(at(0), at(1)) }
    say("entre [(as|a|o)] @clock e [(as|a|o)] @clock; das @clock as @clock") { Sense.Between(at(0), at(1)) }
    say("(por volta|perto) (das|da) @clock; [la] pelas @clock") { listOf(at<Sense.Clock>(0), Cue.O_CLOCK) }
    say(Sense.Side(true), "(depois|apos|passado|passada) [(da|das|de|do|as|a|o)]; mais tarde (que|do que) [(as|a|o)]; a partir (da|das|de|do); acima (da|das|de|do)")
    say(Sense.Side(false), "antes [(da|das|de|do)]; ate (as|a|o); mais cedo (que|do que) [(as|a|o)]")

    say(Cue.GOAL, "[$MINE] (meta|objetivo|alvo) [(diaria|diario|do dia|semanal)] [(de|do|dos|da|das|para|em)]")
    say(listOf(Cue.GOAL, Cue.GOALS), "[$MINE] (metas|objetivos) [(diarias|diarios|do dia|semanais)] [(de|do|dos|da|das|para|em)]")
    say(Cue.MISSING, "falta; faltam; faltava; faltavam; faltou; faltando; resta; restam")
    say(Cue.IN_A_ROW, "seguido; seguidos; seguida; seguidas; consecutivo; consecutivos; consecutiva; consecutivas; em sequencia; [(maior|melhor|minha maior|atual)] (sequencia|sequencias) [(de|em|com)]; em seguida; sem (parar|falhar|falha|interrupcao); direto; streak; ofensiva")
    say(Cue.LAST_TIME, "[(a|na|pela|da)] (ultima vez|ultimas vezes) [(que|q|em que|na qual)]; por ultimo")
    say(Cue.FIRST_TIME, "[(a|na|pela|da)] (primeira vez|primeiras vezes) [(que|q|em que|na qual)]; [(a|o|minha|meu)] (primeira|primeiro)")
    say(Cue.LAST_ONE, "desde [(o|a)] [(meu|minha)] (ultimo|ultima); ultimo; ultima; ultimos; ultimas; mais recente; mais recentes; atual; atuais; recente; recentes; de agora")
}

private fun Lexicon.causing() {
    say(
        Cue.AFFECTS,
        "afeta; afetam; afetou; atrapalha; atrapalham; atrapalhou; atrapalhando; influencia [(em|no|na|nos|nas)]; influenciam; influenciou; influencia (de|do|da); interfere [(em|no|na|nos|nas|com)]; interferem [(em|no|na)]; interferencia; " +
            "impacta [(em|no|na)]; impactam; impactou; impacto [(de|do|da|em|no|na)]; efeito [(de|do|da|em|no|na|sobre)]; efeitos [(de|do|da|em|no|na|sobre)]; mexe [(com|no|na)]; mexem [(com|no|na)]; altera; alteram; " +
            "prejudica; prejudicam; prejudicou; ajuda; ajudam; ajudou; favorece; favorecem; faz (mal|bem) [(para|pra|pro|a|ao)]; {ter} (efeito|impacto|influencia) [(em|no|na|sobre)]; provoca; provocam; causa; causam; faz diferenca [(em|no|na|para|pra)]",
    )
    say(Cue.AFFECTED_BY, "depende [(de|do|da)]; dependem [(de|do|da)]; (e|sao) (afetado|afetada|influenciado|influenciada|prejudicado|prejudicada) (por|pelo|pela|pelos|pelas); por causa (de|do|da|dos|das); por conta (de|do|da); devido (a|ao); acompanha; acompanham")
    say(Cue.RELATION, "relacao [(de|do|da|entre|com)]; relacoes; correlacao [(de|do|da|entre|com)]; ligacao [(de|do|da|entre|com)]; conexao [(entre|com)]; associacao [(entre|com)]; vinculo; tem [(a|algo|alguma coisa)] [a] ver [(com|um com o outro)]; relacionado; relacionada; relacionados; relacionadas; relacionam; andam juntos; andam juntas; cruzar; cruze; cruzamento")
    say(Cue.MAKES, "[me] (faz|fazem|fez|fazer) [com que eu]; [me] (ajuda|ajudam|ajudou|ajudar) a; me (deixa|deixam|deixou|da|dao|deu|traz|trazem); [me] (leva|levam) a")
    say(
        Cue.WHAT_AFFECTS,
        "(quais|que|qual) [(os|as|sao os|sao as|e o)] (habitos|habito|fatores|fator|coisas|coisa|costumes|atividades); (fatores|habitos|motivos|causas) [que]; " +
            "o que [(eu|que eu|e que eu)] (devo|deveria|posso|preciso|tenho que|poderia|da pra|da para) [fazer] (para|pra) [(eu|poder|conseguir)] [(ter|ficar com|manter)]; o que fazer (para|pra)",
    )
    say(listOf(Cue.WHAT_AFFECTS, Cue.IMPROVES), "como [(eu|que eu)] [(devo|posso|poderia|consigo|faco|faco para|faco pra|fazer para|fazer pra)] (melhorar|aumentar|subir|baixar|diminuir|reduzir); (dica|dicas|sugestao|sugestoes|conselho|conselhos) (para|pra) [(melhorar|aumentar|baixar|reduzir|diminuir)]")
    say(listOf(Cue.WHAT_AFFECTS, Cue.HOW), "como [(eu|que eu)] (devo|posso|poderia|consigo|faco|faco para|faco pra|fazer para|fazer pra)")
    say(
        Cue.GUIDE,
        "o que [(eu|que eu)] (devo|deveria|posso|preciso|tenho que) fazer [(hoje|agora)] [(para|pra) (ficar|estar|me manter) [mais] (saudavel|bem)]; o que [eu] faco [(hoje|agora)] [(para|pra) (ficar|estar|me manter) [mais] (saudavel|bem)]; " +
            "o que voce (recomenda|sugere|aconselha); como [(eu|que eu)] [(posso|devo)] (ficar|me manter) [mais] (saudavel|bem); [(me|da|de)] [(da|de)] [(uma|um|alguma|algum)] (dica|dicas|conselho|conselhos|sugestao|sugestoes|orientacao) [(de saude|para hoje|pra hoje)]; me (oriente|orienta|aconselha)",
    )
    say(Cue.WITH, "com; c; com (e|ou) sem; junto com; na companhia de; sob [efeito de]")
    say(Cue.WITHOUT, "sem; s; sem (e|ou) com; na ausencia de; quando nao; se nao; [(nos|em)] dias (em que|que) nao; [(nas|em)] noites (em que|que) nao")
    say(Cue.AFTER, "(depois|apos) [(de|do|da|que|dos|das)]; no dia (seguinte|depois) (a|ao|de|do|da)")
    say(Cue.THE_MORE, "quanto mais; quanto menos")
}

private fun Lexicon.refusing() {
    fun illness(about: String?, patterns: String, measured: Boolean = false) = say(Sense.Illness(about, measured), patterns)
    illness("cpap_events", "apneia [(do sono|obstrutiva)]; apneico", measured = true)
    illness("sleep", "insonia; narcolepsia; disturbio [do sono]; bruxismo; sonambulismo")
    illness("resting_hr", "arritmia; arritmias; fibrilacao [atrial]; taquicardia; bradicardia; infarto; infartar; infartando; problema (cardiaco|no coracao); doenca (cardiaca|do coracao); insuficiencia cardiaca; avc")
    illness("pressure", "hipertensao; hipertenso; hipertensa; hipotensao", measured = true)
    illness("glucose", "diabetes; diabetico; diabetica; pre diabetes; hipoglicemia", measured = true)
    illness("stress", "ansiedade; depressao; burnout; panico; ansioso; ansiosa; deprimido; deprimida")
    illness(null, "anemia; cancer; gripe suina; tireoide; pneumonia; asma; enxaqueca; colesterol; dengue")
    say("({estar} com|{ter}|{sofrer} [de]|sera que [eu] (tenho|estou com)|corro risco [de]|risco de|{ser}|(sintoma|sintomas|sinal|sinais) de)") { listOf(Cue.HAVE, Sense.Filler(tense)) }
    say(
        Sense.No(Why.ADVICE),
        "(devo|preciso|deveria|tenho que|devia|e bom|e melhor) (ir ao|ir no|ir a|procurar|consultar|ver|marcar) [(um|uma|o|a)] (medico|medica|cardiologista|hospital|pronto socorro|especialista|consulta); " +
            "(devo|posso|deveria|preciso|vale a pena|e bom|e seguro|faz mal) [(eu|parar de|comecar a)] (tomar|parar de tomar|usar|suspender|aumentar a dose|trocar) [(um|algum|o|meu|a)] (remedio|remedios|medicamento|medicamentos|medicacao|melatonina|suplemento|suplementos|calmante|dose|zolpidem|rivotril|insulina); " +
            "(que|qual) [(e o melhor|o melhor|e a melhor|a melhor)] (remedio|remedios|medicamento|dose|suplemento|dieta) [(devo|posso|tomar|para|pra)]; remedio; remedios; medicamento; medicamentos; medicacao; melatonina; suplemento; suplementos",
    )
}

private fun Lexicon.fillers() {
    say(
        Sense.Filler(),
        "o; a; os; as; um; uma; uns; umas; de; do; da; dos; das; em; no; na; nos; nas; num; numa; por; para; pra; pro; pros; pras; p; ao; aos; pelo; pela; pelos; pelas; per; me; mim; meu; minha; meus; minhas; eu; se; si; " +
            "seu; sua; seus; suas; voce; vc; ele; ela; que; q; so; apenas; somente; mesmo; mesma; tambem; tb; tbm; ai; la; aqui; entao; mas; pois; ne; tipo; assim; esse; essa; este; esta; esses; essas; aquele; aquela; nesse; nessa; neste; nesta; nesses; nessas; desse; dessa; deste; desta; desses; dessas; naquele; naquela; daquele; daquela; " +
            "algum; alguma; alguns; algumas; todo; toda; todos; todas; cada; qualquer; cerca; por volta de; aproximadamente; mais ou menos; exatamente; real; realmente; de fato; ainda; agorinha; ultimo dado; por favor; pf; pfv; pfvr; favor; " +
            "oi; ola; opa; eai; bom dia; boa tarde; boa noite; obrigado; obrigada; valeu; diz; diga; dizer; me diz; me diga; me dizer; me fala; me fale; fala; fale; falar; me conta; conta; conte; contar; me mostra; me mostre; mostra; mostre; mostrar; me da; me de; " +
            "me passa; me informa; informe; informar; exiba; exibir; calcula; calcule; calcular; verifica; verifique; verificar; veja; ver; vejo; quero; queria; gostaria; gostaria de; [(quero|queria|gostaria de|preciso|da pra|da para|pode|poderia|consegue|consigo)] (saber|ver|entender|conhecer|me dizer|me mostrar|dizer|mostrar); " +
            "sabe; sabe me dizer; voce sabe; pode; poderia; sera que; sera; acha que; voce acha que; de forma; foi que; e que; e se; valor; valores; nivel; niveis; numero; numeros; quantidade; taxa; indice; medida; medidas; medicao; medicoes; leitura; leituras; " +
            "ms; milissegundos; milisegundos; mmhg; mm hg; milimetros de mercurio; resultado; resultados; dado; dados; registro; registros; registrado; registrada; registrados; informacao; informacoes; gente; a gente; pessoa; comigo; cmg; atualmente; hoje em dia; aproximado; mostrando; durante; ao longo de; dentro de; periodo; feito; feita; dados de; " +
            "alem disso; no dia seguinte; ali; coisa; algo; ate (agora|hoje|o momento|aqui|entao); relogio; pulseira; band; app; aplicativo",
    )
    say(listOf(Sense.Filler(), Cue.THIS), "isso; isto")
    say(Sense.Filler(Tense.IS), "e; sao; estao; ta; tao; tem; fica; ficam; anda; andam; vai; vao; vem; vem sendo; continua; continuam; segue; seguem; esta; esta sendo; da; estou; to; tou")
    say(Sense.Filler(Tense.PRESENT), "tenho; temos; dou; faco; fico; venho; vivo; continuo; possuo; consigo")
    say(Sense.Filler(Tense.PAST), "foi; foram; era; eram; houve; rolou; veio; vieram; aconteceu; ocorreu; ocorreram; teve; deu; ja foi; registrei; marquei; marcou; fechei; somei; totalizei")
    say("{ter}; {dar}; {fazer}; {conseguir}; {ficar}; {ir}; {jogar}; {sentir}; me {sentir}; {tirar}; {estar}; {ser}") { Sense.Filler(tense.takeIf { it == Tense.PAST }) }
}

/** What makes "melhor" the best of all of them. */
private val BEFORE_BEST = setOf("o", "a", "os", "as", "do", "da", "dos", "das", "no", "na", "meu", "minha", "meus", "minhas", "qual", "quais", "que", "e", "ou")

/** What comes before a noun, which tells "o treino" from "eu treino". */
private val BEFORE_NOUNS = setOf(
    "o", "a", "os", "as", "um", "uma", "de", "do", "da", "dos", "das", "no", "na", "nos", "nas", "em", "ao", "aos", "por", "para", "pra", "pro", "com", "sem", "meu", "minha", "meus", "minhas", "ultimo", "ultima",
    "primeiro", "maior", "menor", "melhor", "pior", "cada", "qual", "que", "esse", "este", "nesse", "neste", "e", "ou", "apos", "algum", "nenhum", "mesmo",
)
private val JUDGES = arrayOf(Cue.GOOD, Cue.BAD, Cue.HIGH, Cue.LOW, Cue.NORMAL, Cue.ENOUGH, Cue.REGULAR)
private val BEING = setOf("e", "esta", "ta", "estao", "tao", "anda", "andam", "fica", "ficou", "ficam", "estava", "foi", "era", "muito", "mais", "bem", "meio", "pouco", "sempre", "continua", "segue")
private val DID = setOf("eu", "fiz", "faco", "fazia", "tive", "tenho", "pratiquei", "pratico")
private val OF_THEM = setOf("dos", "das")
private val AFTER_EAT = setOf("eu", "calorias", "caloria", "kcal", "proteina", "proteinas", "carboidrato", "carboidratos", "carbo")

/** "Até que horas dormi", "dormi até as 10" and "dormi até tarde", but "dormi até 6 horas" says for how long at most. */
private fun until(words: List<Token>, chunks: List<Chunk>) {
    val slept = chunks.firstOrNull { it.the<Sense.Act>()?.verb == Verb.SLEEP } ?: return
    val until = chunks.firstOrNull { words[it.from].word == "ate" } ?: return
    val clock = chunks.firstOrNull { it.from in until.from + 1..until.from + 2 && it.the<Sense.Clock>() != null && it.from > slept.from }
    when (words.getOrNull(until.from + 1)?.word) {
        "que", "tarde", "mais" -> wokeUp(slept, until.takeIf { it.to == it.from + 1 }, null)
        "as", "a", "o" -> clock?.let { wokeUp(slept, until, it) }
        else -> clock?.takeIf { it.the<Sense.Clock>()!!.sure }?.let { wokeUp(slept, until, it) }
    }
}

/** Tells apart the words that are written alike. */
internal fun settlePortuguese(words: List<Token>, chunks: List<Chunk>) {
    until(words, chunks)
    // Whoever writes accents means "e" where there is none.
    val accents = words.any { it.raw != it.word }
    val workouts = chunks.any { it.the<Sense.Sport>() != null || it.the<Sense.Act>()?.verb in setOf(Verb.RUN, Verb.RIDE, Verb.SWIM, Verb.TRAIN, Verb.LIFT) || it.the<Sense.Fig>() != null }
    val sleep = chunks.any { it.the<Sense.Thing>()?.key == "sleep" || it.the<Sense.Act>()?.verb == Verb.SLEEP }
    for ((i, chunk) in chunks.withIndex()) {
        val first = words[chunk.from]
        if (chunk.to == chunk.from + 1 && first.word == "e") {
            val before = chunks.getOrNull(i - 1)
            val after = chunks.drop(i + 1).firstOrNull { !it.filler }
            // "Qual e a media", "minha vfc e boa", but "dormi mal e pouco".
            val verb = before?.any(Cue.WHAT, Cue.HOW, Cue.WHEN, Cue.WHAT_TIME) == true || after?.any(*JUDGES) == true && before?.any(*JUDGES) != true
            chunk.means(if (if (accents) first.raw != "e" else verb) Sense.Filler(Tense.IS) else Cue.AND)
        }
        if (first.raw == "à" && Cue.AT_NIGHT in chunk) chunk.means(Cue.AT_NIGHT, Sense.At(HomePressure.Part.EVENING))
        val front = words.getOrNull(chunk.from - 1)
        // "Acordei às 7", but "as 5 melhores noites".
        val hour = when (front?.word) {
            "as" -> front.raw != "as" || chunks.getOrNull(i + 1)?.let { it.unit != null || it.the<Sense.Sport>() != null || it.any(Cue.LAST_ONE, *Cue.RANKING, *Cue.JUDGING) } != true
            "a", "ao" -> front.raw == "à" || chunk.the<Sense.Clock>()?.sure == true
            else -> false
        }
        if (hour) atClock(chunks, i)
        if (words.getOrNull(chunk.to)?.word in OF_THEM) ofThem(chunks, i)
        // "Caiu para 80 quilos".
        if (chunk.values.isNotEmpty() && front?.word in setOf("para", "pra")) chunk.means(*chunk.senses.toTypedArray(), Cue.LEVEL)
        if (Cue.HARD in chunk && !workouts) {
            // "Estou mais leve" speaks of the weight, "durmo mais pesado" of deep sleep and "o dia mais puxado" of the effort.
            val how = words[chunk.to - 1].word
            val heavy = how.startsWith("pesad")
            when {
                !heavy && !how.startsWith("leve") -> chunk.means(*(chunk.senses - Cue.HARD + Sense.Thing("effort")).toTypedArray())
                sleep -> chunk.means(if (words.subList(chunk.from, chunk.to).any { it.word == "menos" }) Cue.LESS else Cue.MORE, Sense.Thing(if (heavy) "deep" else "light"))
                else -> chunk.means(if (Cue.MORE in chunk) Cue.MORE else Cue.LESS, Sense.Act(Verb.WEIGH, Tense.PRESENT))
            }
        }
        // "Quais atividades fiz", but "quais atividades melhoram meu sono".
        if (Cue.WHAT_AFFECTS in chunk && words[chunk.to - 1].word == "atividades" && words.getOrNull(chunk.to)?.word in DID) chunk.means(Cue.WHAT, Sense.Sport(null), Sense.Of(Measure.SPORTS, many = true))
        val prior = chunks.getOrNull(i - 1)?.takeIf { it.to == chunk.from }
        val before = chunks.take(i).lastOrNull { !it.filler }
        // "O que faz meu sono melhorar", "qual esporte me dá mais sono".
        if (Cue.MAKES in chunk && chunk.filler && before != null && (Cue.WHAT_DOES in before || before.the<Sense.Sport>() == Sense.Sport(null))) chunk.means(Cue.MAKES)
        val word = words[chunk.from].word.takeIf { chunk.to == chunk.from + 1 } ?: continue
        val last = words.getOrNull(chunk.from - 1)?.word
        val next = chunks.getOrNull(i + 1)?.let { words[it.from].word }
        val after = chunks.drop(i + 1).firstOrNull { !it.filler }
        when {
            // "Está baixa" says how it is, "baixa quando durmo" what it does.
            Cue.LOW in chunk && Cue.DOWN in chunk -> chunk.means(if (last in BEING || after?.any(Cue.IF) != true && after?.the<Sense.Thing>() == null) Cue.LOW else Cue.DOWN)
            // "Como dormir melhor" asks what helps, "como dormi" how it was.
            Cue.HOW in chunk && word == "como" && next?.endsWith("r") == true && (next == "ter" || after?.the<Sense.Act>() != null) -> chunk.means(Cue.WHAT_AFFECTS, Cue.HOW)
            // "Top 10 noites" are the best of them, "top 10 dias com mais passos" those with the most.
            word == "top" -> chunk.means(if (chunks.any { it != chunk && it.any(Cue.MORE, *Cue.RANKING) }) Sense.Filler() else Cue.BETTER)
            // "Meu melhor sono" is the best of them all, but "tive um sono melhor" compares with before.
            chunk.any(Cue.BETTER, Cue.WORSE) && (front == null || (front.raw.lowercase() in BEFORE_BEST || prior?.values?.isNotEmpty() == true) && prior?.any(Cue.MAKES) != true) &&
                chunks.drop(i + 1).firstOrNull { !it.filler && !it.any(Cue.AND, Cue.OR, Cue.BETTER, Cue.WORSE) }?.the<Sense.Thing>() != null -> chunk.means(Cue.OF_ALL, *chunk.senses.toTypedArray())
            // "Qual atividade gasta mais energia", but "minha atividade" is about minutes.
            word == "atividade" && last in setOf("qual", "que") -> chunk.means(Sense.Sport(null), Sense.Of(Measure.SPORTS))
            word == "energia" && chunks.any { it.the<Sense.Act>()?.verb == Verb.BURN } -> chunk.means(Sense.Thing("active_kcal"))
            // "Ando dormindo mal" is not about walking.
            word in setOf("ando", "andei", "andava") && next?.endsWith("ndo") == true -> chunk.means(Sense.Filler(if (word == "ando") Tense.PRESENT else Tense.PAST))
            // "Quantas calorias como por dia", but "como estou".
            word == "como" && last in AFTER_EAT -> chunk.means(Sense.Act(Verb.EAT, Tense.PRESENT))
            // "Horas de treino" tells nothing of when, "quanto eu treino" does.
            chunk.the<Sense.Act>() != null && (chunk.the<Sense.Sport>() ?: chunk.the<Sense.Thing>()) != null -> {
                // "Treino 3 vezes por semana", but "treino mais longo".
                val does = chunks.getOrNull(i + 1)?.let { it.the<Sense.Compare>() != null || it.values.isNotEmpty() || Cue.EACH in it } == true
                val noun = if (last == null) !does else last in BEFORE_NOUNS
                chunk.means(*chunk.senses.filter { if (noun) it !is Sense.Act else it !is Sense.Sport && it !is Sense.Thing }.toTypedArray())
            }
        }
    }
}
