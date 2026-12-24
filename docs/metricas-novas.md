# Métricas novas: de onde sai cada número

Contas puras em `protocol/activity`, com testes. Regra de todas: faltando dado, a função devolve nulo ou marca `NOT_ENOUGH`, e a tela diz que não há dado suficiente. Nada é preenchido por estimativa.

| Métrica | Função | Conta | Mínimo | Base |
| --- | --- | --- | --- | --- |
| Marca de qualidade | `MetricQuality` | parte do período com leitura: boa ≥ 80%, média ≥ 50%, fraca ≥ 20%. O que ainda está em andamento (10 minutos, hora, dia ou noite de agora) só entra na conta quando já tem leitura, a não ser que seja o único trecho | 3 leituras | limites são escolha do app |
| Esforço do dia | `DayEffort.of` | minutos por zona de FC × 1 a 5 | dia comparável: 10 h medidas | zonas somadas de Edwards (1993), feitas para treino; somar o dia inteiro é extensão nossa. 10 h: Troiano et al. 2008 |
| Alvo do esforço | `DayEffort.target` | faixa dos seus próprios últimos 28 dias, mais leve ou mais forte conforme a prontidão | 14 dias válidos | [Kiviniemi et al. 2007](https://doi.org/10.1007/s00421-007-0552-2); as faixas são escolha do app |
| Necessidade de sono | `SleepNeed.of` | mediana de 90 dias, sem os marcados como atípicos, nunca abaixo de 7 h nem acima de 9 h 30 | 14 dias | piso: [Watson et al. 2015](https://doi.org/10.5665/sleep.4716); teto é escolha do app |
| Débito de sono | `SleepDebt.of` | soma de 14 dias de necessidade menos sono; noite longa paga noite curta. Os dias marcados como atípicos contam: o sono que faltou neles faltou de verdade | 10 dos 14 dias | [Van Dongen et al. 2003](https://doi.org/10.1093/sleep/26.2.117) |
| O que é normal numa noite: repouso, VFC, oxigênio, respiração, tempo de sono, movimento e menor frequência | `PersonalRange.before`, `wholeBefore` | a faixa em que caem cerca de nove em cada dez noites dos 42 dias anteriores. Ficam de fora os cochilos, as noites que o diário marca como atípicas (doença, viagem, mudança de turno) e os dias de um modo de vida (`unusualDays`). É a mesma na nota de recuperação, em todas as telas, nos avisos e na pulseira | 7 noites | escolha do app, medida em anos inventados: [motor de descobertas](motor-de-descobertas.md#uma-conta-só-do-que-é-normal) |
| Hora habitual de dormir | `usualBefore` com `SleepTiming`; a última noite em `SleepReferences.latest` | o meio das noites dos 14 dias anteriores, com as mesmas noites de fora. É uma hora só para a Hoje, a tela Sono, os avisos, os ajustes e a pulseira | 3 noites | escolha do app |
| Passos e calorias ativas de um dia | `DailyTotals.resolve` | o maior entre o total que a pulseira manda e a soma dos minutos guardados. Quando duas pulseiras contam o mesmo dia, vale em cada minuto a que contou mais: os passos são a soma desses minutos, e nunca menos do que uma delas contou sozinha. As calorias são as da que contou mais passos e, de cada outra, a parte dos passos que ninguém tinha contado ainda | o total ou um minuto | medida da pulseira; dividir as calorias pelos passos é escolha do app |
| Passos habituais | `DayPace` | a metade do meio dos 42 dias anteriores, sem os dias marcados como atípicos. O dia inteiro vem do total de cada dia, o mesmo da página dele. Até uma hora do dia contam só os dias com 80% ou mais dos passos guardados minuto a minuto, porque a pulseira pode mandar o total de um dia sem os minutos dele | 10 dias com 500 passos ou mais | escolha do app |
| Jet lag social | `SocialJetLag.of` | diferença entre dias livres e de trabalho, sem os marcados como atípicos, corrigida pelo sono recuperado | 5 noites de trabalho e 4 livres em 28 dias | [Jankowski 2017](https://doi.org/10.1080/07420528.2017.1299162) |
| Menor frequência da noite | `HealthStore.nightLow` | `NightHeart` sobre as leituras de todo o dia | leituras em 3 horas diferentes | escolha do app; nenhum limite de saúde é afirmado |
| Respiração no sono | `NightBreathing.compute`, trechos em `SleepMotion` | a pulseira dá uma taxa para cada trecho em que o pulso ficou parado; a média pesa cada um pelo tempo que durou, e a menor e a maior são de um trecho inteiro. A marca é a parte do sono que esses trechos cobrem | trechos de 1 min ou mais, que somem 30 min e um quinto do sono | o acerto por duração do trecho foi medido nos arquivos da Band 10 (`docs/protocol/spec-activity-sleep-workouts.md`, §2.5). Contar por pouco tempo erra: a olho, por 15 s, o desvio médio foi de 1,85 por minuto ([Nakitende et al. 2020](https://pubmed.ncbi.nlm.nih.gov/32226952/), resumo no PubMed). Os mínimos são escolha do app |
| Movimento no sono | `NightMotion`, dados em `nightMoves` | movimentos por hora: os da noite divididos pelas horas com registro. O que começa menos de 30 s depois de outro é o mesmo movimento. O tempo de pé entre dois sonos aparece só na faixa. A marca é a parte do sono com registro | 30 min e um quinto do sono com registro; semana e mês com 3 noites e um quinto dos dias | a pulseira anota segundo a segundo se o pulso se mexeu (§2.5 do mesmo documento). Os 30 s, as barras de 5 min e a barra cheia com 30 s de movimento são escolha do app |
| Tempo para adormecer | `TimeInBed`, dados em `nightInBed` | do deitar (`sleep.in_bed`) ao dormir; as horas que o usuário ajustou valem. O normal (`usualOf`) é o valor do meio das mesmas noites do `PersonalRange`, e não uma faixa: a maioria das noites fica perto de zero e algumas passam de uma hora | a hora de deitar; normal com 7 noites; semana e mês com 3 noites e um quinto dos dias | até 30 min é sinal de sono de boa qualidade: [Ohayon et al. 2017](https://doi.org/10.1016/j.sleh.2016.11.006), da National Sleep Foundation. Os mínimos são escolha do app |
| Parcela da cama que foi sono | `TimeInBed.efficiency` | minutos das fases dormindo ÷ minutos entre deitar e acordar de vez | fases em 90% do tempo na cama; semana e mês com 3 noites | 85% ou mais é sinal de sono de boa qualidade, na mesma fonte |
| Intensidade da atividade | `ActivityIntensity.levels` | vale a que a pulseira dá a cada minuto (3 moderado, 4 intenso, 7 nenhum dos dois; a prova está em `docs/protocol/spec-activity-daily.md`). Sem ela, por passos: moderado a partir de 100/min, intenso a partir de 130/min; dentro de um treino gravado, também por FC: 64% e 77% da máxima | minuto sem a medida da pulseira, passos nem FC não conta | [Tudor-Locke et al. 2019](https://doi.org/10.1186/s12966-019-0769-6), [McAvoy et al. 2021](https://doi.org/10.1186/s12966-021-01096-w) |
| Minutos ativos da semana | `ActiveWeek`, dados em `ActiveCalc` | moderados + 2 × intensos, contra 150 a 300 min e força em 2 dias | número com selo fraco ou melhor; a média habitual usa as 4 semanas anteriores com selo médio ou melhor, 2 no mínimo | [OMS 2020](https://www.ncbi.nlm.nih.gov/books/NBK566046/); o dobro do minuto intenso é a [regra prática do CDC](https://www.cdc.gov/physical-activity-basics/adding-adults/what-counts.html) |
| Horas em pé | `StandingDay`, dados em `StandingCalc` | as horas que a pulseira marca (`summaries.standing_mask`). Das outras: dormindo com 30 min ou mais de sono registrado, parada com leitura e sem marca, em branco sem leitura. Depois da última leitura a marca ainda pode chegar, e a hora fica em aberto | o normal é a mediana dos dias com 10 h de uso nos 42 anteriores, sem os marcados como atípicos, 7 no mínimo; na semana e no mês contam os dias com 10 h medidas, 3 no mínimo | a pulseira marca a hora por passos junto com o movimento do braço: [Xiaomi](https://www.mi.com/sa-en/support/faq/details/KA-592839/). Os limites são escolha do app |
| Mais alto e mais baixo do dia | `Extreme`, `DayExtremes` | o mais extremo entre o resumo do dia que a pulseira manda, as leituras guardadas e o pulso ouvido ao vivo; com valores iguais, vale a hora do resumo | uma leitura, ou o resumo; sem hora, a tela diz "Hora não informada" | medida da pulseira |
| Calorias por minuto do treino | `WorkoutCalories`, `UsualCalories` | soma das calorias de cada segundo, em barras de 1 min ou mais (até 60 barras); o normal é a mediana dos treinos parecidos | a soma dos segundos precisa bater com o total de atividade da pulseira; normal com 4 treinos parecidos | medida da pulseira. Em outros 7 aparelhos de pulso, nenhum errou menos de 20% nas calorias: [Shcherbina et al. 2017](https://doi.org/10.3390/jpm7020003) |
| Pulso médio e máximo de um treino | `HealthStore.told` | os que vieram com o treino. Faltando um dos dois, o das leituras: as do próprio treino ou, sem elas, as de cada minuto do dia. É o mesmo na lista, na página, nas comparações, no relatório em PDF, no arquivo exportado e no que outros apps leem | uma leitura durante o treino | medida da pulseira |
| Média por dia do que se soma da meia-noite à meia-noite: passos, calorias, carga | `DailyAverage`, também em `MonthlyPatterns.weekly` e `ExternalDays.points` | média dos dias com registro. O de hoje ainda não acabou e fica fora, a não ser que seja o único. É a mesma no Histórico (as barras de 3 meses também), nas páginas de semana e mês, no relatório de saúde e em Dados de outros apps | um dia com registro | aritmética sobre a medida da pulseira ou do outro app |
| Dias com dados e meta atingida em "5 de 7 dias" | `DaysSoFar` | quantos dos dias até agora têm o que se procura: uma leitura ou a meta cumprida. O dia de hoje ainda não acabou e só entra quando já tem, a não ser que seja o único. Um dia sem dados nada diz sobre a meta. A meta de sono conta também a última noite, que já acabou | um dia com registro | contagem sobre a medida da pulseira |
| Repouso e gasto total do dia | `RestingBurn` | repouso em 24 h: 10 × kg + 6,25 × cm − 5 × idade, + 5 para homem ou − 161 para mulher; hoje, só a parte do dia que já passou. O peso é o último conhecido até o fim do dia, digitado no perfil ou medido por outro app (`Weights`). O total soma as calorias ativas da pulseira | peso, altura, nascimento e sexo no perfil; sem eles nada aparece | [Mifflin et al. 1990](https://pubmed.ncbi.nlm.nih.gov/2305711/), 498 adultos saudáveis. Erra mais de 10% em cerca de 1 de cada 5 pessoas: [Frankenfield et al. 2003](https://pubmed.ncbi.nlm.nih.gov/12963943/). A tela chama os dois de estimativa |
| Recuperação que falta | `Readiness.recoveryLeft`, `recoveryShown` | as horas que a pulseira deu no resumo do dia, menos o tempo que passou desde então. A hora já começada conta inteira, em Hoje e no Histórico. Terminado o tempo, nada aparece | a pulseira dar as horas | medida da pulseira |
| Previsão de prova | `RacePrediction` | tempos que a pulseira manda no resumo da corrida; o app não calcula nada | cada tempo dá um ritmo entre 2:30 e 15:00 por km e cresce com a distância; senão nenhum aparece | a pulseira não diz como calcula, e a tela avisa |
| Treino ao vivo | `LiveSession` | ritmo, cadência, parciais, zonas e esforço a partir de FC, passos e distância | 15 s de leitura para ritmo | aritmética sobre os campos confirmados de 8/50 |
| Distância do treino começado pelo celular | `RouteMeter`, `PhoneRecord` | ao ar livre, soma dos trechos entre as posições do GPS do celular. Só conta como avanço o que passa da margem de erro da própria posição (5 m no mínimo; 20 m para quem está parado). Fora ficam posições com erro acima de 30 m e saltos impossíveis para o esporte. Onde o GPS some por mais de 5 s, vale a linha reta ou os passos da pulseira, o que for maior. Dentro de casa, a distância que a pulseira tira dos passos | guardado a partir de 60 s ou 100 m, como na pulseira e no Mi Fitness | os limites são escolha do app, testados com percursos simulados; falta comparar com um percurso medido |
| Calorias e passos do treino começado pelo celular | `PhoneRecord` | os da pulseira, somados mensagem a mensagem. Ela recomeça do zero quando a conexão cai no meio, e o que já tinha contado fica. O que ela conta numa pausa não entra | a pulseira contar em voz alta (8/50) | medida da pulseira |

## Onde aparece

- **Hoje:** cartão do esforço (`EffortCard`, dados em `EffortCalc`) e a marca nos números da noite.
- **Sono:** sono em atraso, jet lag social (dias livres em `WorkWeekStore`, fim de semana até o usuário mudar), menor frequência da noite e tempo para adormecer, com a faixa do deitar ao acordar (`NightInBedCard`; na semana e no mês, `inBedPeriod`). Sem a hora de deitar, o cartão não aparece. A respiração de cada trecho parado fica em **Leituras da noite** (`NightBreathingCard`). A faixa **Movimento** fica junto das fases (`MotionLane`), porque quem dorme se mexe mais no sono leve que no profundo ([Wilde-Frenz e Schulz 1983](https://doi.org/10.2466/pms.1983.56.1.275), resumo no PubMed). O cartão **Movimento no sono** diz quantas vezes por hora, por quanto tempo ao todo e qual foi o maior tempo parado (`NightMotionCard`; na semana e no mês, `motionPeriod`).
- **Treinos:** o cartão ao vivo ganha ritmo, passos por minuto, média, máxima, esforço, zonas e parciais.
- **Um treino:** as calorias por minuto (`WorkoutCaloriesCard`) e, só quando a pulseira preenche, os números do esporte (`WorkoutMeasuresCard`: piscinas, braçadas, SWOLF, remadas, pulos, socos, contato com o solo) e a previsão de prova (`RaceForecastCard`).
- **Detalhe de FC, oxigênio e estresse:** a marca na cobertura das leituras. Hoje conta só até agora, e a hora que acabou de começar só quando já tem leitura. O mais alto e o mais baixo do dia trazem a hora e o treino ou o sono em que caíram (`DayExtremesParts`), e um dia que só tem o resumo mostra o resumo em vez de "sem dados".
- **Passos:** as 24 horas do dia, em pé ou não (`StandingCard`), e na semana e no mês a que horas isso acontece (`standingPeriod`).
- **Minutos ativos:** página da semana (`ActiveScreen`), aberta pelo cartão do Hoje e pela linha de Histórico. A Conexão Saúde recebe os mesmos minutos, em trechos.
- **Explorador:** põe dois números lado a lado, dia a dia, até um ano para trás (`Measures.kt`). Além de passos, estresse, sono, repouso, VFC, respiração e oxigênio, compara minutos ativos, horas em pé, esforço, tempo para adormecer, menor frequência da noite e movimento no sono. Cada um é o número que a própria tela mostra. Minutos ativos, horas em pé e esforço são somas do dia: entram só os dias com 10 h ou mais de leituras, porque um dia mal medido pareceria um dia parado. O esforço de todos os dias usa as zonas de hoje, senão uma troca de zonas pareceria uma mudança de esforço; sem zonas, a tela diz o que falta no perfil. A respiração antiga não se mistura com a nova. Só os dois números escolhidos são lidos.

A menor frequência usa sempre as leituras de todo o dia, também para esta noite: o arquivo de sono mede mais vezes e acha um valor mais baixo, e misturar os dois pareceria uma mudança no corpo. Repouso, oxigênio e sono chegam prontos da pulseira: ficam sem marca.

## O que a pulseira manda e o app agora guarda (schema 11)

Só o que a Band 10 mede. O histórico é preenchido uma vez pelos arquivos já guardados (`HealthStore.fillSummaryFields`), sem mudar nada do que existe.

| O quê | Onde fica | Como foi conferido |
| --- | --- | --- |
| Hora do maior e do menor batimento e oxigênio do dia | `summaries.*_ts` | cai no minuto que tem aquele valor. A hora acompanha o valor guardado: se o maior veio de um importado, não há hora |
| Hora em que deitou | `sleep.in_bed` | os três números do cabeçalho do arquivo precisam concordar entre si; senão fica vazia |
| Todos os campos do resumo do treino | `workout_fields`, pelo número da pulseira | nome em `WorkoutField`; sem nome, a tela não mostra e o diagnóstico diz só em quantos treinos veio |

O diagnóstico traz as linhas **Filled in by the band**: quantos minutos, dias, noites e treinos têm cada campo, sem nenhum valor.

## O movimento e a respiração de cada noite (schema 12)

O arquivo de sono diz, segundo a segundo, se o pulso se mexeu, e dá a respiração de cada trecho parado. O app guarda uma linha por noite em `sleep_motion`. O histórico é preenchido uma vez pelos arquivos já guardados (`HealthStore.fillMotion`), sem mudar nada do que existe.

| O quê | Coluna | Conta |
| --- | --- | --- |
| Tempo com registro | `seconds` | segundos do sono que a pulseira anotou; um buraco no registro não vira tempo parado |
| Tempo em movimento | `moving` | segundos com movimento |
| Movimentos | `moves` | o que começa menos de 30 s depois de outro é o mesmo. Escolha do app: entre 20 e 60 s a contagem quase não muda |
| Maior tempo parado | `longest_still` | o trecho parado mais longo |
| Respiração | `breaths`, `breaths_low`, `breaths_high`, `breaths_seconds` | a da tabela do começo desta página; vazia quando faltou tempo parado |

As horas de cada movimento não têm coluna: a tela lê o arquivo da noite, que fica guardado inteiro (`HealthStore.motionStretches`). Numa noite que o usuário corrigiu, a conta é refeita só com as horas que ele deu (`nightMotion`). Sem o arquivo ficam os números da tabela, sem as horas e sem a faixa.

- A tabela `breathing` (schema 8) tem a conta antiga, em que toda leitura valia igual, até a de poucos segundos. Nada mais é escrito nela. Ela só responde por uma noite sem arquivo ou sem registro de movimento, e a tela avisa e tira a marca.
- Nas duas noites conferidas, a média antiga dava cerca de 1 por minuto a mais.
- Uma noite medida de novo que ficou sem número para de mostrar o antigo, e o registro sai da Conexão Saúde (`breathingGone`).

## O que não dizer

- O hábito não é a necessidade: em laboratório, jovens dormiram cerca de 1 h além do hábito ([Kitamura et al. 2016](https://doi.org/10.1038/srep35812)). A tela chama o número de estimativa e avisa quando o hábito foi elevado para 7 h (`Basis.RAISED`) ou quando o sono dos dias livres é bem maior (`freeDayExtraMinutes`).
- O alvo de esforço não promete evitar lesão. A razão aguda:crônica ficou de fora porque [não há evidência para guiar treino por ela](https://doi.org/10.1123/ijspp.2019-0864).
- Minuto intenso no treino de força não é o mesmo que na corrida: na musculação o batimento sobe mais que o consumo de oxigênio ([Collins et al. 1991](https://pubmed.ncbi.nlm.nih.gov/2072844/)). A tela conta os dois e diz isso.
- O total de calorias do treino não está provado como atividade mais repouso: nos arquivos conferidos da Band 10, a diferença não segue a conta do gasto em repouso. A tela diz só que a pulseira não explica a diferença.
- O que a pulseira chama de calorias totais do dia não é o gasto do corpo inteiro: nos minutos dormindo é zero. O app não mostra esse número nem o manda para a Conexão Saúde, que faz a própria conta a partir das calorias ativas.
- A respiração no sono não foi comparada com outro aparelho, e a tela diz isso. Também não diga que ela muda com a fase do sono: nas duas noites conferidas a diferença foi fraca.
- A pulseira usa dois códigos para movimento e ninguém provou o que os separa: não chame um de leve e o outro de forte.
- Não há um número certo de movimentos por hora. Os estudos contam outra coisa, virar o corpo: de 2,1 a 4,7 vezes por hora conforme a idade ([De Koninck et al. 1992](https://doi.org/10.1093/sleep/15.2.143)), ou 1,6 com um sensor no braço ([Skarpsno et al. 2017](https://doi.org/10.2147/NSS.S145777)), lidos no PubMed. Aqui conta qualquer movimento do pulso, então a tela só compara a noite com as outras da mesma pessoa.
- Dia sem leitura não é dia parado: a semana diz que teve "pelo menos isso".
- Quantos minutos de movimento uma hora precisa para ganhar a marca de em pé: a Xiaomi não publica, e a tela diz só o que a pulseira percebe.
- O maior oxigênio do dia fica guardado com a hora e não aparece: a tela mostra o menor, que é o lado em que o número muda o que se entende do dia. Escolha do app.
- Débito sem peso por dia: não achei valores de peso validados para uma pessoa.
- Jet lag social descreve o horário; não é diagnóstico.
- Tempo para adormecer e parcela de sono são estimativas: em 24 estudos contra o exame de sono em laboratório, a diferença média foi de 2,6 min e de 4,7 pontos ([Lee et al. 2025](https://doi.org/10.5664/jcsm.11460), lido no resumo). A tela diz o tamanho da diferença e não chama noite nenhuma de insônia.
- A pulseira também manda uma eficiência pronta. Nas duas noites conferidas ela é o tempo entre dormir e acordar dividido pelo tempo na cama, e não se sabe se desconta os minutos acordados no meio. A tela usa a própria conta, que desconta, e diz qual é.

## Campos de 8/50 ainda não confirmados

`LiveRaw` guarda os campos 6 a 15 como chegam. `LiveSession.check` compara velocidade, ritmo, cadência e passada com o que a distância e os passos dizem, e só dá a unidade depois de 60 comparações com 70% de acerto. Impacto, contato com o solo e tempo no ar não têm como ser conferidos assim: ficam só no diagnóstico.

## Ainda não verificado

- Nenhuma conta rodou com os dados reais do Paulo.
- Nenhum treino real mostrou se a Band 10 envia os campos além de 1 a 4. No programa da 3.2.7 ela preenche só esses quatro, e só num treino começado pelo celular.
- FC medida a cada 30 min cobre um terço do dia: o esforço sai com marca fraca, de propósito.
