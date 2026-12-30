# Motor de descobertas

Contas puras em `protocol/discovery`, sem tela e sem leitura do banco. A tela é **Histórico > Descobertas**. A de `HeartMovers` tem a sua: **Histórico > O que mexe com o seu coração**. Cada função devolve o número, a margem (cerca de 95%) e quantas noites usou. Com pouca noite ela devolve nulo ou "não sei", em vez de um número fraco.

| O que responde | Função | Mínimo |
| --- | --- | --- |
| Constância: chance de estar no mesmo estado, dormindo ou acordado, 24 h depois | `SleepConstancy.of` | 7 pares de dias seguidos |
| Faixa pessoal de repouso, VFC, SpO₂, respiração ou sono | `PersonalRange.before` | 7 noites da mesma fonte, nos 42 dias anteriores |
| Sentinela: noites passadas em que teria avisado | `NightSentinel.replay` | 2 sinais na mesma noite, cada um com 14 noites anteriores |
| O dia em que o número mudou de patamar | `ChangeDay.find` | 42 noites |
| Noites parecidas e as etiquetas que elas têm | `NightSignature.of` | 20 noites com 3 sinais; por etiqueta, 20 noites em que se sabe se houve ou não, 5 delas com ela |
| Teste em mim: plano sorteado e resultado | `SelfTrial.plan` e `evaluate` | 6 blocos |
| O que vem junto com um hábito: as noites com ele contra as noites sem | `Habits.of` | 5 noites com e 4 sem, do mesmo tipo de dia e a no máximo 42 dias umas das outras |
| O que é muito e o que é pouco de algo que sempre existe, como os passos | `Habits.thirds` | 9 dias do mesmo tipo, a no máximo 42 dias |
| O que mudou nas últimas 4 semanas, contra as 4 anteriores | `Habits.lately` | 10 noites em cada período |
| O que mudou de um mês para outro | `Habits.between` | 10 noites em cada mês |
| O que mudou nas últimas 4 semanas em qualquer número de um dia: passos, estresse, pressão, o que vem de outro app | `DayNumbers.lately` | 10 dias com o número em cada período |
| O que vem junto com acordar com disposição, contra acordar com cansaço | `Habits.byOutcome` | 5 noites com disposição e 4 com cansaço, do mesmo tipo de dia e a no máximo 42 dias umas das outras |
| O que acelera ou acalma o coração durante o dia: uma reunião, uma pessoa, um app, um lugar, uma música | `HeartMovers.of` | 5 dias com a coisa, cada um contra pelo menos 5 dias sem ela, do mesmo tipo e a no máximo 42 dias |

## Como alimentar

- Uma leitura por dia de acordar (`Reading.day` = dias desde 1970). Para sonecas e noites partidas, use `SleepDays` antes.
- Preencha `source` (pulseira ou importação). A faixa pessoal nunca mistura fontes, menos no tempo de sono, que a pulseira calcula e a importação só repassa. `ChangeDay` aponta a troca de fonte como suspeita. Atualizações de firmware entram por `markers`.
- Preencha `NightHistory.unusual` com os dias que a pessoa marcou (`unusualDays`: doença, viagem, mudança de turno ou noite atípica no diário, e os dias de um modo de vida). Eles ficam fora do que é normal e continuam comparados com ele. Os dias que já passaram são marcados de uma vez em **Modos de vida** (`LifeModeSwitch.mark`), que se abre já com os dias de um aviso ou de uma noite do diário (`Route.MarkDays`). Isso muda só as contas do app: nada vai à pulseira.
- `NightHistory.tags` diz, de cada coisa que a pessoa contou de um dia, se ele a teve ou não. O que falta ali ninguém contou: é desconhecido, não "sem".
- Guarde o plano sorteado inteiro, não só a semente.

## Como o app liga

- `DiscoveryHistory` (`:app`) lê o banco, o diário e o registro de firmware e monta o `NightHistory`; `DiscoveryReport.of` roda as contas do último ano. `ChangeDay` roda depois, porque é a mais demorada.
- VFC e respiração só existem de arquivos da pulseira. Sono e SpO₂ levam a origem da noite; o repouso conta como importado quando nenhum arquivo da pulseira preencheu aquele dia.
- Uma versão de firmware vira suspeita no último dia em que respondeu, menos a mais nova. A atualização pode ter sido alguns dias depois.
- `DiscoveryStore` (`discoveries.json`, vai no backup) guarda só as respostas sobre os avisos e os testes. Apagar o diário de um período apaga também as respostas desse período.
- Marcar um dia de um aviso responde por ele, porque diz que houve motivo (`NightSentinel.reasons`): vale no cartão e na porcentagem dos avisos com motivo.
- O resultado do teste só aparece no fim (`SelfTrial.isOver`): olhar antes faz sorte parecer efeito.

## Uma conta só do que é normal

Cada parte do app tinha a sua conta, e duas telas podiam discordar da mesma noite: a média de 30 dias na recuperação e nos avisos de vários dias, a mediana de 14 dias no sono, os 60 dias da Hoje e de Descobertas, sem tirar as noites marcadas, e os 28 dias do tempo para adormecer. Agora toda tela, nota e aviso sobre a noite conta com as mesmas noites do `PersonalRange`:

- os 42 dias anteriores, sem os dias marcados, a partir de 7 noites. Se sobrarem menos de 7 noites comuns e houver 28 noites no período, as marcadas contam: para quem trabalha sempre à noite, isso é o normal;
- o centro é a média sem o quinto mais baixo e o quinto mais alto. A largura é o desvio com os décimos das pontas puxados para dentro, e é maior com poucas noites (27% com 7, 4% com 42);
- com menos noites que o mínimo não há faixa, e a tela diz isso.

Fica de fora a hora habitual de dormir (`SleepTiming`, o meio dos 14 dias anteriores, só com as noites antes do mesmo tipo de dia), porque a conta da faixa não serve para horas do relógio. O que se conta por dia tem conta própria, com os mesmos 42 dias e sem os mesmos dias marcados (`PersonalRange.ordinaryDays`): os passos até cada hora (`DayPace`, a metade do meio dos dias do mesmo tipo, de trabalho ou de folga), o pulso de cada hora na fita (`DayRibbon.normal`), as horas em pé (`StandingCalc.usual`, o valor do meio dos dias do mesmo tipo) e o estresse (`DayLevel`, com a faixa do `PersonalRange` sobre as mesmas horas dos dias do mesmo tipo).

A escolha saiu de anos inventados, em que o normal verdadeiro é conhecido: estação do ano, treino que muda o corpo aos poucos, mudanças de patamar, doenças, viagens e noites sem pulseira. A pessoa marca metade das doenças e viagens.

| O que foi medido | Contas antigas | Conta única |
| --- | --- | --- |
| Nota de recuperação, um ano: erro médio | 4,3 pontos | 3,6 pontos |
| Dias com 10 pontos ou mais de erro na nota | 11,5% | 7,5% |
| Dias com o nível da nota trocado | 15,0% | 12,4% |
| Noites comuns que o cartão do sono chamava de mais curtas ou mais longas | 55% | 7% |
| Noites comuns fora da faixa logo que ela aparece: repouso, VFC e sono (o ideal é 10%) | 11%, 15% e 16%, com 14 noites | 9%, 11% e 12%, com 7 noites |
| Doenças avisadas pelo aviso de 3 dias: repouso e VFC | 39% a 43% e 38% a 44% | 50% a 58% e 55% a 63% |
| Avisos de 3 dias sem motivo, por ano: repouso e VFC | 1,0 a 1,2 e 1,1 a 1,9 | 1,6 a 1,9 e 2,0 a 2,4 |

- **Por que 42 dias:** com 28 há poucas noites e com 90 o corpo já mudou. O erro foi de 0,39 desvio com 28 dias, 0,38 de 35 a 56 e 0,42 com 90. Seis semanas cheias têm o mesmo número de cada dia da semana.
- **O preço:** a nota de recuperação agora começa com 7 noites em vez de 14, e nesses dias erra mais: 4,8 pontos com 7 noites e 4,1 com 10. Com 14 já erra menos que a antiga (3,6 contra 3,9). Até lá, o cartão de recuperação diz de quantas noites o seu normal vem (`Readiness.SETTLED_NIGHTS`). Os avisos de vários dias acham mais doenças e também avisam à toa mais vezes.
- **As horas de sono também têm um normal a aprender.** Os números da nota de recuperação, na tabela e no preço, são de quando a parte do sono vinha de uma tabela igual para todos. Desde que as horas de sono são comparadas com o seu normal, medida de novo com o código do app em 200 anos inventados e em 4.000 pessoas por caso, ela erra em média 4,4 pontos num ano, contra 3,7 com a tabela, e 5,7 com 7 noites, 5,1 com 10, 4,5 com 14 e 3,0 com 42. Em troca, ficou mais perto do que as pessoas dizem ao acordar ([a pontuação, conferida em manhãs reais](#a-pontuação-de-recuperação-conferida-em-manhãs-reais)).
- **Os dias marcados também saem dos passos e da fita.** Medido em 150 pessoas inventadas, com uma doença de 5, 10 ou 14 dias entre os 42 anteriores. Com esses dias na conta, andar metade do normal era avisado como "menos" em 78,1%, 48,8% e 14,2% das vezes; sem eles, em 88,2%, 88,5% e 87,7%. E um dia comum era avisado como "mais" em 29,0%, 32,6% e 39,0%; sem eles, em 26,0%, 25,8% e 26,6% (o ideal é 25%). Na fita, as meias horas comuns pintadas bem abaixo do normal caem de 14,7%, 16,7% e 18,7% para 13,2%, 13,2% e 13,4%. O preço: com menos de 10 dias comuns no período, os passos ficam sem comparação.
- **Os passos de uma folga são comparados com os das outras folgas, e os de um dia de trabalho com os dos outros (`WorkCalendar.kind`).** São folgas os dias livres da semana, os feriados e as datas marcadas em **Feriados e folgas**. Medido em 1.500 pessoas inventadas por caso. Para quem anda 9.000 passos no trabalho e 5.000 na folga, um sábado comum era avisado como "menos" em 66% das vezes, e agora em 29% (o ideal é 25%); um sábado com uma vez e meia os passos de costume, como "mais", em 20%, e agora em 69%; uma quarta com metade dos passos, como "menos", em 75%, e agora em 90%. Quem anda o mesmo todo dia e só acorda mais tarde na folga ouvia "menos" às 10h de 87% dos sábados comuns, e agora em 29%. O preço, para quem é igual todo dia: metade dos passos num sábado, avisada em 92% das vezes, passa a 91%. Bastam 7 dias do mesmo tipo, umas quatro semanas de folgas; antes disso valem todos os dias, e a frase diz de quais ela fala. O pulso de cada hora na fita continua com todos os dias: com até 10 bpm de diferença entre folga e trabalho, separar quase não muda as meias horas comuns pintadas bem abaixo ou bem acima (de 14,9% e 19,9% para 15,4% e 18,8%).
- **O tempo de sono antes de uma folga também é comparado só com o de antes das outras (`PersonalRange.before` com o `calendar`).** A noite é do dia em que se acorda: a de sexta para sábado é de folga. Medido em 20.000 pessoas inventadas por caso. Quem dorme 1 h a mais na folga lia "acima do normal" em 26,0% das folgas comuns, e agora em 5,6% (o ideal é 5%). Uma noite 1 h mais curta era avisada em 9,8% das vezes antes de uma folga e em 41,9% antes do trabalho, e agora em 28,8% e 49,1%. O preço, para quem dorme igual todo dia: antes de uma folga, essa noite curta era avisada em 41,8% das vezes, e agora em 38,2%. Bastam 7 noites do mesmo tipo; antes disso valem todas. Repouso, VFC, oxigênio e respiração continuam com todas as noites: o despertador decide quanto se dorme, não o que o corpo faz dormindo.
- **A média de uma semana, de um mês ou de 13 semanas é comparada com o que é comum numa média (`NightHistory.usualAverage`).** O **Histórico** comparava a média só com a do período anterior, e dizia a diferença sempre que havia alguma. Uma média oscila menos que uma noite, então a faixa dela é mais estreita: quanto mais noites na média, mais estreita, e quanto menos noites conhecidas antes dela, mais larga. As 42 noites são as de antes da primeira noite do período. Medido em 600 anos inventados, com o repouso variando 2,5 bpm de uma noite para a outra. Quando o nível do corpo quase não mudou (menos de 0,6 bpm), a frase antiga aparecia em 79,6% das semanas e em 68,2% dos meses, e a conta nova tira do normal 7,1% e 6,4%. Quando ele mudou mais que isso, a frase antiga apontava para o lado errado em 30,6% das semanas, e a nova em 0,5%. A faixa de uma noite só não serviria: uma mudança de 2,5 a 3,75 bpm seria dita em 11,1% das semanas, e assim é em 37,7%, e em 66,9% dos meses; uma maior, em 32,7%, 72,8% e 88,5%. O preço: 2 bpm a mais de uma semana para a outra só são percebidos em 31,4% das semanas, e em 57,9% dos meses. E, quando cada noite se parece muito com a anterior (correlação de 0,6; a conta supõe 0,3), até 21% das médias comuns de VFC e 14% das de repouso seriam ditas fora do normal.
- **No tempo de sono, cada noite da média conta com o normal de um dia como o dela.** A semana começa no domingo, e na sexta ainda falta a noite antes do sábado: contra todas as noites juntas, uma semana pela metade pareceria curta. Medido em 1.500 pessoas inventadas em cada um de 12 casos, com 0 a 2 h a mais de sono antes de uma folga. Só com a noite do domingo, uma semana comum sairia do normal em 21,7% das vezes com todas as noites juntas, e sai em 10,9%. Na semana inteira, 1 h a menos por noite seria percebida em 51,9% das vezes, e é em 70,7%; meia hora, em 14,1% e 22,7%. No mês, meia hora a menos, em 33,5% e 54,3%. Uma semana comum inteira sai do normal em 4,3% das vezes, contra 2,9%.
- **Por que olhar a média, e não uma noite só:** em 10 corredores seguidos por 9 semanas, a média da semana do pulso em repouso e da VFC acompanhou o desempenho, com correlações de 0,62 a 0,76, e o valor de um dia só, de 0,06 a 0,35 ([Plews e colegas, 2013](https://doi.org/10.1123/ijspp.8.6.688), resumo no PubMed). Os 7 dias da VFC no **Histórico** pedem 3 noites, o mesmo mínimo a que os autores chegaram em outro estudo ([2014](https://doi.org/10.1123/ijspp.2013-0455), resumo no PubMed).
- **A hora de dormir antes de uma folga vem das outras noites antes de folga, e a de antes do trabalho também (`SleepTiming.before`).** Medido em 6.000 pessoas inventadas por caso. Para quem dorme 1 h mais tarde antes da folga, a hora que o app dava para essa noite errava em 46 minutos, em média, e agora em 20; a de antes do trabalho, em 16, e agora em 10. Uma noite comum antes da folga era chamada de "mais tarde" em 64,7% das vezes, e agora em 25,4%. Com 2 h de diferença, o erro antes da folga cai de 102 para 25 minutos. Bastam 3 noites do mesmo tipo; antes disso valem todas, e a frase diz de quais ela fala. O preço, para quem dorme à mesma hora todo dia: o erro sobe de 8 para 10 minutos antes do trabalho e de 8 para 14 antes da folga. Dez dias depois de mudar o horário em 1 h, a hora de antes da folga erra em 30 minutos, em vez de 14. Olhar mais dias acerta mais quando a rotina não muda, mas demora mais a acompanhar uma mudança (32 minutos de erro com 14 dias e 48 com 28), e por isso continuam 14.
- **As horas em pé de uma folga vêm das outras folgas (`usualOf` com o `calendar`).** Medido em 20.000 pessoas inventadas por caso. Para quem fica 4 h a menos em pé na folga, o normal dito num sábado errava em 3,3 h, em média, e agora em 0,7 h; num dia de trabalho, em 0,7 h, e agora em 0,4 h. O preço, para quem é igual todo dia: o erro na folga sobe de 0,4 h para 0,6 h. Bastam 7 dias do mesmo tipo; antes disso valem todos.
- **O estresse de um dia é comparado com as mesmas horas dos outros dias (`DayLevel.of`).** A média do dia muda com as horas em que ele foi medido: desce com a noite e sobe com a tarde. Medido em 4.000 pessoas inventadas por caso, com 12 pontos a mais das 8h às 18h nos dias de trabalho e a pulseira fora do pulso por 3 a 10 horas em 30% dos dias. Contra a média dos dias inteiros, ao meio-dia de uma folga comum a tela diria "abaixo do normal" em 35,4% das vezes, e num dia comum de trabalho em 15,3%. Contra as mesmas horas dos dias do mesmo tipo, em 5,2% e 4,2% (o ideal é 5%). Uma folga com 10 pontos a mais desde as 8h seria percebida, no fim do dia, em 13,1% das vezes, e assim é em 40,5%. O preço, para quem é igual todo dia: a mesma folga, percebida em 41,7% das vezes, passa a 37,8%. Ao meio-dia ainda há poucas horas para comparar, e esses 10 pontos só são percebidos em 16% a 18% das vezes.
- **A faixa de cada hora, atrás da linha do dia, vem dos quartos de hora, como a linha (`DayLevel.hours`).** A média de uma hora oscila menos que os quartos dela, e uma faixa feita dessas médias deixava de fora partes de um dia comum. Medido em 24 casos, de 7 a 30 dias conhecidos, com 4.000 pessoas inventadas em cada: entre 73,1% e 92,5% da linha de um dia comum ficava na faixa das médias, e fica entre 85,8% e 92,5% na dos quartos (o ideal é 90%). Com os 42 dias inteiros, 89,5% a 91,8%. A faixa nunca sai da escala da pulseira, de 1 a 100.
- **A faixa de uma hora nunca passa do que já foi lido nela (`DayLevel.hours`).** Na hora em que se acorda, o pulso é baixo nos dias em que ainda se dorme e alto nos outros. O meio dos dois é um valor que nenhum dia tem, e a faixa em volta dele ia longe demais: medido em 400 pessoas inventadas por caso, com 42 dias conhecidos, ela descia abaixo de tudo o que foi lido em 27,1% das horas de um sábado (até 18,6 bpm) e em 7,6% das de uma quarta-feira (até 7,8 bpm). Agora ela termina no máximo 1 bpm ou 1 ponto além do menor e do maior valor lidos naquela hora. Quase nada se perde: a parte da linha de um dia comum que fica na faixa vai de 88,3% para 88,0% no sábado e de 89,0% para 88,9% na quarta-feira. O preço é maior com só 10 dias conhecidos: de 86,6% para 85,7% e de 87,2% para 86,0%.
- **O pulso de um dia é comparado pela média sem andar (`PulseQuarters.still`, `PulseLevels`).** Andar acelera o coração, e a média de todos os minutos muda com o quanto se andou. Esta conta fica com os minutos acordado que têm 12 minutos sem nenhum passo antes deles, a regra com que [Mishra e colegas, 2020](https://doi.org/10.1038/s41551-020-00640-6) (PubMed) definem o pulso em repouso ao longo do dia. Ficam de fora os treinos e a hora seguinte a cada um. O dia é então comparado com as mesmas horas dos outros dias do mesmo tipo, como no estresse. Medido com o código do app em 1.000 pessoas inventadas por caso. Num dia com o triplo da caminhada, a média de todos os minutos seria dita "acima" em 27,2% das vezes, e com um terço dela, "abaixo" em 9,7%; sem andar, são 5,4% e 5,0%, como num dia comum (5,1% e 5,2%). Um pulso 8 bpm mais alto desde as 8h seria percebido em 24,9% dos dias às 14h e em 48,6% no fim do dia; assim, em 53,2% e 75,3%. Com 4 bpm a mais, no fim do dia, em 18,2% e 32,6%. Os 8 bpm continuam percebidos em 72,8% a 75,4% dos dias com a pulseira fora do pulso por 1 a 8 horas em 40% dos dias, com passos contados errado em 5% dos minutos ou com o pulso lido só a cada 5, 10 ou 30 minutos. Em quem o pulso muda muito de um dia para o outro, em 47,9%. O preço: com só 7 dias conhecidos, um dia comum sai do normal em 12,6% das vezes, em vez de 10%, e às 9h quase nunca há comparação.
- **Em dias reais a média sem andar ganha da média comum, mas por menos que nos inventados.** A conta do app rodou em 3.133 dias de 47 pessoas com um Fitbit Sense ([LifeSnaps](https://doi.org/10.5281/zenodo.6832242), CC BY 4.0). Quando os passos dobram, ela sobe 0,06 bpm às 14h e 0,57 no fim do dia, e a média de todos os minutos, 0,72 e 1,32. Um pulso 8 bpm mais alto desde as 8h é percebido em 43,4% dos dias às 14h e em 57,2% no fim do dia, contra 29,3% e 48,3% nos mesmos dias. Num dia com o dobro dos passos ou mais, ela diz "acima" em 10,2% e 18,8% das vezes, contra 15,3% e 23,8%; são só 118 e 160 dias, e a diferença pode ser nenhuma. Com os dias de cada pessoa em ordem sorteada, 11,8% saem do normal no fim do dia (o ideal é 10%), três vezes mais para "acima" que para "abaixo". Na ordem em que foram vividos, 13,8% às 14h e 15,5% no fim do dia. A faixa atrás da linha guarda 85,3% dela. O preço: há resposta em 55,2% dos dias às 14h e em 70,0% no fim do dia, contra 85,5% e 88,1%. Esperar 20 ou 30 minutos sem passos, ou ficar com o quarto ou o décimo mais baixo de cada hora, não foi melhor.
- **Sem a noite, a manhã não conta na média sem andar.** Dormindo, o coração bate mais devagar, e uma noite que a pulseira não registrou pareceria uma manhã de pulso baixo. Nesse dia só vale o que veio depois do meio-dia, e hoje a conta espera a noite terminar e chegar inteira (`nightIsOver`). A pulseira só percebe passos: pedalar ou levantar peso sem um treino registrado conta como parado, e o cartão diz isso.
- **As horas em que quase nunca há leitura ficam de fora da comparação de um dia (`DayLevel.of`).** Os outros dias só servem se foram lidos nas mesmas horas. Uma noite acordado até as 4h, ou uma pulseira usada para dormir há poucos dias, deixava o dia inteiro sem comparação: quase nenhum outro dia tem aquelas horas. Agora sai da conta a hora que menos de 7 dias comparáveis têm, desde que sobrem 3. Medido em 500 pessoas inventadas por caso. Depois de uma noite até as 4h, 77,0% dos dias ficavam sem a média sem andar às 14h, e agora nenhum. Para quem dorme com a pulseira há só 4 noites, uma média que conta também o sono, como a do estresse, ficava sem comparação em todos os dias, a qualquer hora, e agora a tem desde as 11h. Num dia comum o acaso continua o mesmo: "acima" ou "abaixo" em 3,4% a 5,6% das vezes de cada lado, conforme a hora.
- **O valor e a faixa são comparados como estão escritos (`integers`).** A tela mostra números inteiros. A faixa escrita vai do primeiro ao último inteiro dentro da faixa medida, e o valor é arredondado antes de comparar, para 74 nunca ser dito "acima" de uma faixa que termina em 74. O toque na linha do estresse dizia a faixa arredondada para fora ("39 a 43", para dias lidos entre 40 e 42), e agora segue a mesma regra, como o da linha do pulso.
- **O sono profundo, o leve e o REM são comparados com o que é comum numa noite daquele tamanho (`StageRanges.before`).** Uma noite curta tem menos REM e menos sono leve sem que nada esteja errado: com 4 h de sono em vez de 8, nove jovens saudáveis perderam os dois e quase nada do profundo ([Brunner e colegas, 1993](https://doi.org/10.1093/sleep/16.2.100), resumo no PubMed). A faixa de cada estágio segue uma reta contra o tempo dormido. A reta nunca desce, nem sobe mais de um minuto por minuto a mais de sono, e a faixa se alarga longe das noites conhecidas. Medido em 24 casos, com 1.000 pessoas inventadas em cada e 42 noites conhecidas. Numa noite comum 2 h mais curta, o REM seria dito "abaixo" em 35,0% das vezes pelos minutos e em 14,9% pela porcentagem da noite, e assim é em 1,5%. Numa 2 h mais longa, seria dito "acima" em 41,2% e 10,1%, e assim é em 9,9%. Com 35% a menos de REM numa noite comum, os minutos perceberiam em 24,7% das vezes, a porcentagem em 39,2%, e assim é em 46,8%. O preço: a mesma falta numa noite 1 h mais curta seria percebida em 48,0% das vezes pelos minutos e em 48,7% pela porcentagem, e é em 30,5%. E, se metade do que varia num estágio também esticasse a noite, o sono leve seria dito "abaixo" em 11,2% das noites 2 h mais curtas (em 40,1% com sinais dos dois lados, no pior caso), contra 68,6% pelos minutos.
- **O tempo acordado é comparado pela parte da noite que ele costuma ocupar.** Uma reta não serve: quem dorme até acordar sozinho tem as noites mais longas justamente quando ficou mais tempo acordado, e a reta aprenderia que noite longa tem mais disso. Medido em 48 casos, com 1.000 pessoas em cada. Numa noite comum 2 h mais curta, a reta diria "acima" em 17,2% das vezes, e em 98,3% no pior caso; a parte da noite diz em 11,8%, e em 27,6% no pior. Os minutos, sem conta nenhuma, diriam em 4,4%, mas em 20,6% das noites 2 h mais longas, contra 10,3%. O dobro do tempo acordado é percebido em 51,0% das noites.
- **A média de cada estágio, na semana e no mês do Sono, é comparada com o que é comum na média de noites daquela duração (`StageRanges.ofAverage`).** O cartão **Médias por estágio** só dizia os minutos e a parte de cada um. A faixa segue a reta de uma noite só e se estreita com mais noites na média, como a das outras médias. O tempo acordado vai pela média simples da parte da noite que ele ocupa, com as poucas noites ruins dentro, porque elas também entram na média da semana. Sem elas, 17,6% das médias comuns de 13 semanas sairiam do normal; com elas, 7,2%. Medido em 24 casos, com 1.000 pessoas inventadas em cada e 42 noites conhecidas. Numa semana comum, cada estágio sai do normal em 4,6% a 7,8% das vezes, e num mês, em 3,7% a 7,4%. Com 1 h a menos de sono por noite, os minutos diriam o sono leve "abaixo" em 57,8% das semanas e o REM em 30,1%, e a porcentagem da noite diria o profundo "acima" em 23,9%; assim, os três saem do normal em 4,5% a 4,8%, como numa semana comum. Com 15% a menos de REM, a faixa percebe em 30,0% das semanas e 59,1% dos meses, contra 16,8% e 36,4% pelos minutos; com 25% a menos, em 65,2% e 92,7%. Com 20% a menos de sono profundo, em 37,8% e 71,1%; com metade a mais de tempo acordado, em 46,4% e 78,9%. O preço: com 15% a menos de REM e noites 1 h mais curtas, a falta é percebida em 16,3% das semanas, contra 64,8% pelos minutos. E, se cada noite se parecer muito com a anterior (0,6; a conta supõe 0,3), cada estágio sai do normal em 8,9% a 12,7% das semanas comuns.
- **"O que destoou" só cita o número que passa da borda em 15% da largura da faixa ou mais (`PersonalRange.standsOut`).** Cada faixa deixa de fora cerca de uma noite comum em dez, e são oito números: quatro do corpo e quatro estágios. Medido com o código do app em 24 casos, com 1.000 pessoas inventadas em cada e 42 noites conhecidas. Antes, só com o corpo e desde a borda, a frase citava algo em 20,9% das noites comuns. Com os estágios, desde a borda, citaria em 43,5%. Com a margem, em 23,7% (25,0% no pior caso). Com 35% a menos de REM, passou de 21,3% para 46,0%; com 40% a menos de sono profundo, de 21,2% para 44,4%; com o dobro do tempo acordado, de 21,0% para 48,3%. Uma noite de doença forte (7 bpm a mais, VFC 35% menor, 1,5 respiração a mais e 1 ponto a menos de oxigênio) é citada em 97,5% das vezes, contra 98,8%. O preço: uma doença fraca (3 bpm, 15% e 0,6) é citada em 52,8%, contra 60,6%. Com 14 noites conhecidas a frase cita algo em 26,3% das comuns, e com 7, em 30,1%. O corpo vem antes dos estágios, porque a pulseira mede o corpo e só calcula os estágios. O sono leve só é citado sozinho: ele é o que os outros deixam da noite. O número que passa pouco da borda continua dito no cartão dele, e a frase diz que os números ficaram **perto do seu normal**.
- **"Sua rotina", no Histórico, separa pelas mesmas folgas (`MonthlyPatterns.Day.off`).** Separava sábado e domingo dos outros dias, e um feriado ou uma folga na quarta contava como dia de trabalho. Pede 3 dias de cada tipo.
- **"Sua rotina" só fala de uma mudança maior que a variação dos seus próprios dias (`MonthlyPatterns`).** Bastavam 15 minutos, 2 bpm ou um décimo dos passos entre duas médias, e duas médias nunca são iguais. Agora a diferença também precisa ser 1,96 vez a que os dias explicam sozinhos. Cada dia é comparado com os anteriores do mesmo tipo, a conta sabe que uma noite puxa um pouco a seguinte, e o período anterior fica sem os dias marcados. Medido com o código do app em 1.000 pessoas inventadas por caso, com um mês de 30 dias depois de um de 31. Quando nada mudou, o cartão dizia que ao menos uma de cinco coisas tinha mudado em 85,6% dos meses, e diz em 16,8%; em 13 semanas, em 47,0% e 14,3%. Com 14 dias de férias no mês, em 94,0% e 14,3%. Em quem é igual na folga e no trabalho, ele via diferença entre os dois em 95,5% dos meses, e vê em 16,7%. O preço: meia hora de sono a menos por noite era dita em 80,0% dos meses, e é em 32,4%; em 13 semanas, em 92,0% e 76,3%. São 2 bpm a mais em repouso em 69,2% e 46,5% dos meses, e em 78,8% e 78,2% das 13 semanas. Acordar 1 h 15 mais tarde na folga, em 99,4% e 75,2% dos meses. Se uma noite puxar a seguinte com o dobro da força suposta (0,6 em vez de 0,3), algo é dito à toa em 47,9% dos meses.
- **A "Média de 7 dias" da recuperação, no Histórico, é das sete manhãs até a última, também das que são de antes da página.** A semana somava só desde o domingo, e dava um número diferente do mês e do trimestre.
- **E saem da necessidade de sono e do jet lag social (`List<…>.ordinary`).** Medido em 600 pessoas inventadas por caso, com o acontecimento inteiro ou em parte nos últimos 28 dias. O jet lag erra mais de 30 minutos em 4,2% das vezes quando nada aconteceu. Com férias de 10, 14 ou 21 dias na conta, em 10,0%, 19,8% e 36,5%; sem elas, em 8,3%, 7,3% e 8,1%. Com uma troca de turno do mesmo tamanho, em 26,3%, 22,3% e 26,0%; sem ela, no mesmo que sem as férias. A necessidade erra mais de 15 minutos em 8,0% e 27,7% das vezes depois de 14 ou 21 dias doente; sem esses dias, em 0,3%. O preço: com 21 dias seguidos marcados, em 29,8% das vezes sobram noites de menos para o jet lag, e a tela diz quantas há. O sono em atraso conta todos os dias, porque o que faltou nos marcados faltou de verdade.
- **As semanas de treino usam a mesma conta, com até 11 semanas anteriores (`TrainingWeeks.usual`).** Medido em 20.000 pessoas inventadas por caso, com 7, 9 e 11 semanas. Em cinco jeitos de treinar, uma semana comum sai da faixa em 5,8% a 11,6% das vezes (o ideal é 10%). Para quem tem dias marcados, treinar metade do que treinaria naquela semana é avisado como "abaixo" em 66,5% a 72,9% das vezes, e o dobro como "acima" em 88,3% a 89,3%. Para quem treina quando dá, em 2,5% a 3,8% e em 35,7% a 37,8%: em 86,3% a 88,4% dessas pessoas a faixa começa em zero, e a tela diz "de até". Quem aumenta 5% por semana lê "acima" em 19,8% a 30,3% das semanas. Não é erro: a faixa vem de trás e ainda não subiu.
- **O que "Dias lado a lado" diz de um dia (`RibbonField.Column.apart`).** Contar as horas de cor clara não serve: em qualquer dia comum um sexto delas fica de cada lado, e a tela dizia "bem acima" ou "bem abaixo do seu normal" em 99,5% a 100% dos dias comuns inventados. Agora diz isso só do dia cuja cor média sai da faixa dos 42 dias anteriores, nas mesmas horas, ou que teve uma hora ou mais tão longe do normal quanto **Hoje** exige para avisar. Medido em 5 tipos de pessoa inventada, 150 de cada: 9,8% e 11,5% dos dias comuns, ou 40,5% a 50,9% em quem tem mesmo picos de 15 a 40 bpm; 89,3% a 99,3% dos dias com febre; e todos os dias com 1 h 30 a 60 bpm acima. Por causa das "mesmas horas", às 10h de um dia comum o aviso aparece em 8,0% a 20,7% das vezes, e não em 17,3% a 35,3%.
- **A sentinela olha 60 dias, não 42:** um alarme depende das noites mais raras. Em anos inventados, com 42 ela achava 74% a 77% das doenças fortes do teste; com 60, 79% a 81%. O resto da conta está em [O aviso de esforço](#o-aviso-de-esforço-conferido-em-noites-reais).
- **O que os outros dizem que fazem.** Páginas de ajuda lidas em 24/12/2026: a [Oura](https://support.ouraring.com/hc/en-us/articles/360025588793-Resting-Heart-Rate) compara o pulso em repouso com a média de cerca de 2 meses, o [Google](https://support.google.com/fitbit/answer/14236917) faz a faixa com até 30 dias e a [Apple](https://support.apple.com/en-us/120142) pede 7 noites para começar. Nenhuma das três páginas fala em separar folga de dia de trabalho. Sobre os estágios do sono, em páginas lidas em 25/12/2026: o [Google](https://support.google.com/googlehealth/answer/14236712?hl=en) compara cada um com o de pessoas de idade, sexo e tempo de sono parecidos e com a sua média de 30 dias, e a [Oura](https://support.ouraring.com/hc/en-us/articles/360057792293) com recomendações gerais. Nenhuma das duas páginas fala numa faixa sua para noites do mesmo tamanho. Sobre as médias, no [manual do Forerunner 165](https://www8.garmin.com/manuals/webhelp/GUID-607F08F6-33FC-40BF-9727-84E54043D82D/EN-US/GUID-9282196F-D969-404D-B678-F48A13D8D0CB.html), lido em 25/12/2026, a Garmin compara a média de 7 dias da VFC com uma faixa sua, e pede três semanas de sono para começar.

## Noites com e sem, as últimas 4 semanas e um mês contra outro

**Sono > Comparar com outras noites** tem dois cartões que põem um grupo de noites contra outro: **Comparar noites com e sem** (o que [o app sabe do dia](#o-que-o-app-sabe-do-dia-sem-o-diário), mais [o que você diz no diário](#o-que-se-diz-de-uma-manhã), com as suas próprias palavras também) e **Comparação de 4 semanas**. Os dois subtraíam a duração do meio de cada grupo e mostravam o resultado. Duas médias nunca são iguais, então quase sempre havia o que mostrar. Agora os dois usam `Habits`, e o app monta as noites em `NightHabits`.

- **Cada noite com o hábito é comparada só com noites sem ele do mesmo tipo de dia, a até 42 dias dela (`Habits.REACH_DAYS`).** Quem bebe mais antes das folgas dorme mais nessas noites por causa da folga. E o que mudou em meses não pode ir para a conta de um hábito novo.
- **São dez medidas:** tempo de sono, profundo, REM, tempo acordado, hora de dormir, repouso, VFC, oxigênio, a nota da noite e a energia da manhã. O profundo e o REM são comparados com o que é comum numa noite daquele tamanho. As 4 semanas têm mais uma: a quantos minutos da hora habitual cada noite começou.
- **Uma diferença só é dita quando dá para notar (15 minutos de sono, 2 bpm, [um décimo da sua VFC](#quanto-de-vfc-dá-para-notar): `Measure.noticeable`) e quando o acaso raramente a traria.** Um cartão com quatro hábitos faz 40 comparações, e o acaso sozinho aprovaria duas. Por isso elas são julgadas juntas, para que no máximo cerca de uma em cada vinte das que aparecem seja acaso (Benjamini e Hochberg, 1995, J R Stat Soc B 57:289). O resto vai para uma de duas frases: **Sem diferença que dê para notar**, quando a margem inteira é pequena, ou **Ainda não dá para saber**.
- **Um hábito que muda a noite inteira não afrouxa a conta dos outros (`TwoGroups.limits`).** Com todos os números num monte só, cada diferença certa facilitava a próxima: ao lado de um hábito que mudava quatro medidas, 6,5% dos cartões apontavam algo falso em outro. Agora cada hábito é julgado primeiro inteiro (Simes, 1986, Biometrika 73:751) e só depois nos seus números, com tanto mais rigor quanto menos hábitos se destacam ([Benjamini e Bogomolov, 2014](https://doi.org/10.1111/rssb.12028)): são 4,3%. O hábito certo continua sendo dito em 67,9% dos cartões.
- **Cada lado tem a sua própria variação (`Welch`).** As noites com o hábito podem variar mais que as outras. Com uma variação só para os dois lados, a margem deixava o zero de fora em 13% a 15% das vezes em que nada havia, em vez de 5%.
- **Uma noite puxa a seguinte, e a conta sabe quanto (`Measure.carry`).** Noites seguidas que se parecem dizem menos que noites soltas. Medido em 3.081 noites de 46 pessoas do [LifeSnaps](https://doi.org/10.5281/zenodo.6832242) (CC BY 4.0, Fitbit Sense): a noite seguinte fica com 0,48 do que afastou o repouso do normal, 0,42 da VFC, 0,32 da hora de dormir, 0,30 do oxigênio, 0,23 do tempo acordado, 0,11 do tempo de sono e nada do profundo e do REM. A conta usa valores perto desses, ou o da própria pessoa quando ele é maior. Ninguém mediu isso na nota e na energia: elas ficam com 0,3.

Medido com o código do app em 1.000 pessoas inventadas por caso, em que hábito nenhum muda nada. A tabela diz em quantas o cartão aponta uma diferença. A conta antiga foi medida com um hábito por pessoa e no tempo de sono, a única medida da noite que ela julgava. A nova, com quatro hábitos, as dez medidas e noites que se puxam como as reais.

| Comparar noites com e sem, quando nada muda | Antes | Agora |
| --- | --- | --- |
| 28 noites, cerca de uma em cada dez com o hábito | 60,0% | 1,0% |
| 60 noites | 20,8% | 3,5% |
| 120 noites | 5,6% | 4,9% |
| Todos os casos medidos, de 28 a 365 noites, também com um hábito que vem mais antes das folgas | 0,0% a 66,7% | 1,0% a 4,9% |

- **O preço:** com poucas noites ele quase sempre diz que ainda não dá para saber. Uma diferença de 45 minutos de sono ou de 2,5 bpm no repouso é dita em 9,8% e 7,8% das vezes com 28 noites, uma em cada quatro com o hábito; em 51,3% e 44,3% com 60 noites, 35% delas com o hábito; em 94,5% e 80,8% com 120; e em 57,8% e 46,7% com um ano, uma noite em cada vinte com ele. O cartão antigo achava mais com poucas noites, e também errava mais: 30 minutos a menos, com 28 noites, eram ditos como **mais** em 10,7% das vezes.
- **Em noites reais, com hábitos sorteados, ele aponta algo falso em 3,9% a 5,4% dos cartões.** São as mesmas 3.081 noites. Os quatro hábitos foram sorteados em 15% ou 35% delas, então nada do que ele aponta existe. São 1.840 cartões por caso, com sete das dez medidas: esses dados não têm nota nem energia, e a hora de dormir ficou de fora.
- **Num hábito de dia sim, dia não, a conta não fica mais certa do que com noites soltas.** Cada noite com ele fica entre duas sem, e noites vizinhas se parecem, o que tornaria a diferença mais certa. Mas o quanto elas se parecem foi medido em outras pessoas. Contando com isso, o cartão apontava algo falso em 7,7% das vezes, nas mesmas noites reais; agora, em 2,2%. O preço, em quem faz algo quase sempre dia sim, dia não: 2,5 bpm a mais são ditos em 37,3% das vezes, e eram em 55,8%; 5 bpm, em 92,1%, e eram em 95,9%.

| Comparação de 4 semanas | Antes | Agora |
| --- | --- | --- |
| Nada mudou: aponta uma diferença | 99,7% (15 minutos ou mais em 38,4%) | 3,3% |
| Nada mudou, e faltam 3 ou 6 noites em cada 10 | 99,5% e 100% | 2,5% e 1,8% |
| Oito semanas reais de cada pessoa, em ordem sorteada (41 pessoas) | não medido | 2,9% de 1.640 |

- **O preço:** 45 minutos a menos por noite são ditos em 53,9% das vezes, e 30 em 18,1%; 3 bpm a mais, em 27,3%; a VFC um quinto menor, em 31,3%; meio ponto a mais na nota da noite, em 5,4%. Nas outras vezes o cartão diz que **as noites variam demais para saber**. Em quem tem noites que se puxam mais que as reais (0,6 em tudo), ele aponta algo falso em 11,5% das vezes.
- **Nenhum dos dois diz a causa.** Quem bebe também dorme mais tarde. O que anda junto com o hábito aparece embaixo (`Found.others`), e para o que dá para sortear o cartão leva ao **Teste em mim**.
- **O que os outros dizem que fazem,** em páginas lidas em 25/12/2026: a [WHOOP](https://www.whoop.com/us/en/thelocker/a-guide-to-self-experimentation-optimizing-your-habits-for-performance/) mostra o efeito de um hábito depois de 5 respostas "sim" e 5 "não" em 90 dias. A [Garmin](https://support.garmin.com/en-US/?faq=QKPwHY88Ug0tadEACs9Ul9) pede 5 registros e olha três números: estresse e VFC noturna e nota do sono. A [Oura](https://support.ouraring.com/hc/en-us/articles/360038676993-Using-Tags) põe as etiquetas embaixo do gráfico, para a pessoa comparar. Nenhuma das três páginas diz como separa uma diferença do acaso. A WHOOP compara também o que vê sozinha, como as horas de dormir e de acordar e os treinos, segundo o [Gadgets & Wearables](https://gadgetsandwearables.com/2023/09/12/whoop-automated-impacts/), que também não diz como.

### Quanto de VFC dá para notar

Uma pessoa tem 20 ms de VFC, e outra, 100. Até dezembro de 2026 a menor diferença que valia uma frase era de 4 ms para todas: 17% da VFC de quem tem 24, e 6% da de quem tem 67. Agora é um décimo da de cada um (`Noticeable`), e vale em tudo o que compara a VFC: noites com e sem um hábito, 4 semanas e um mês contra outro, **Teste em mim**, o dia em que ela mudou e a aba **Saúde**.

Medido com o código do app em 2.129 noites reais de 31 pessoas do [LifeSnaps](https://doi.org/10.5281/zenodo.6832242) (CC BY 4.0), separadas em três grupos pela VFC de costume: em volta de 24, 37 e 67 ms. Um hábito foi sorteado em 30% das noites, 40 vezes por pessoa, e a VFC dessas noites foi diminuída de propósito. A tabela diz quantas vezes o cartão respondeu **Sem diferença que dê para notar**. Ele só acerta na primeira linha.

| VFC nas noites com o hábito | 24 ms: antes | Agora | 37 ms: antes | Agora | 67 ms: antes | Agora |
| --- | --- | --- | --- | --- | --- | --- |
| Igual | 41,1% | 7,5% | 9,5% | 2,5% | 3,9% | 26,1% |
| 5% menor | 34,3% | 2,5% | 6,6% | 3,2% | 2,5% | 11,1% |
| 10% menor | 14,3% | 0,5% | 1,4% | 0,2% | 0,0% | 0,6% |
| 15% menor | 1,6% | 0,0% | 0,0% | 0,0% | 0,0% | 0,0% |

- **Quem tem pouca VFC agora também ouve mais que ela caiu.** Com 15% a menos, em 45,5% das vezes, e era em 30,9%; com 20%, em 70,7%, e era em 62,5%. Nos outros dois grupos quase nada muda, menos uma queda de 10% em quem tem muita: era dita em 29,4% das vezes, e é em 25,0%. Quando nada mudou, "mais alta" ou "mais baixa" aparece em 0,2% a 0,7% das vezes.
- **Por que um décimo.** Com 8%, quem tem VFC baixa ou média quase nunca poderia ouvir que não há diferença: em 2,0% e 0,2% das vezes em que não há mesmo. Com 12%, uma queda de 10% passaria por nenhuma em até 4,4% das vezes, e com 15%, em até 13,6%. O décimo é uma escolha do app, e não um limite médico.
- **O preço é ouvir mais vezes Ainda não dá para saber.** Quem tem VFC baixa ouve isso em 92,3% das vezes em que nada mudou, e ouvia em 58,6%. As noites de uma pessoa variam tanto (16% a 25% dela, no meio dos três grupos) que a margem fica em 13% a 16% da VFC.
- **No Teste em mim** (8 blocos de 2 + 2 noites, em 1.633 noites reais de 21 pessoas), quem tem VFC baixa e uma queda de 10% nas noites com o fator lia **Sem diferença que importe** em 13,7% dos testes, e lê em 0,4%. A queda é dita em 24,9%, e era em 22,5%. O dia em que a VFC mudou continua achado como antes: 20% a menos, em 14,4% a 28,3% das vezes, conforme o grupo.

### Um mês contra outro

As páginas de uma semana e de um mês do Sono tinham o cartão **Comparar períodos de sono**, que também subtraía a duração do meio de dois períodos. No lugar dele, a página de um mês tem **Comparar com outro mês**, com a mesma conta das 4 semanas (`Habits.between`, `NightHabits.months`).

Medido com o código do app em 600 pessoas inventadas por caso, com noites que se puxam como as reais. O cartão antigo mostrava qualquer diferença entre os dois meios.

| Um período contra outro | Antes, quando nada muda: 15 minutos ou mais | Agora, quando nada muda: aponta algo | 45 minutos a menos por noite são ditos | 4 bpm a mais são ditos | Margem do tempo de sono |
| --- | --- | --- | --- | --- | --- |
| 7 noites contra 7 | 60,2% | 0,3% | 1,0% | 1,2% | 86 minutos |
| 7 contra 28 | 62,0% | 4,2% | 9,0% | 8,3% | 55 minutos |
| 15 contra 30 | 55,0% | 2,8% | 28,7% | 34,3% | 37 minutos |
| 30 contra 30 | 34,8% | 3,5% | 58,0% | 64,8% | 29 minutos |

- **Uma semana não tem esse cartão.** Contra outra semana, 90 minutos a menos por noite só são ditos em 10,5% das vezes: ele quase sempre diria que não sabe. A média da semana já é comparada com o seu normal, em **Médias por estágio**.
- **Um mês em curso é comparado com o outro mês inteiro.** Cortar o outro no mesmo dia jogaria fora noites que ajudam a saber.
- **Os meses que se pode escolher (`monthsBefore`)** são os três anteriores mais próximos com 10 noites ou mais, fora os cochilos e as noites atípicas, e o mesmo mês do ano anterior. Com 60 dias entre os dois meses, a conta aponta algo falso em 4,3% das vezes.
- **"Muito" e "pouco" são contados com os dias dos dois meses juntos.** Pelos dias em volta de cada noite, como em **Comparar noites com e sem**, os passos de um mês mais ativo seriam comuns nele mesmo, e o cartão não diria que eles também mudaram.

A folha **Rotina para dormir**, que abre em **Hoje**, comparava do mesmo jeito a hora de dormir dos últimos 7 dias com a dos 7 anteriores. Agora ela traz o que a **Comparação de 4 semanas** diz da hora de dormir e do quanto essa hora varia.

### As 4 semanas de qualquer número de um dia

A aba **Saúde** compara as últimas 4 semanas com as 4 anteriores em até 52 números do catálogo (`HealthNumbers`), mais os tipos novos que a Conexão Saúde trouxer. Os da noite usam a **Comparação de 4 semanas**, para que a aba e o Sono digam o mesmo. Os outros usam `DayNumbers.lately`, que é a mesma conta (`TwoGroups`): folga só contra folga, cada número só contra os da mesma fonte, cada lado com a sua variação e sem os dias marcados. O que soma o dia inteiro só conta o de hoje depois da meia-noite.

- **Cada número tem a menor diferença que vale uma frase (`NumberKind.noticeable`):** 1.000 passos, 10 minutos ativos, 5 mmHg na pressão máxima, 3 pontos de estresse, um décimo da VFC. São escolhas do app. Num número que ninguém olhou de perto, como um tipo novo, ela é um quarto do quanto os dias dele variam, e no mínimo 1% dele.
- **Um dia puxa o seguinte menos do que uma noite, e a conta sabe quanto (`NumberKind.carry`).** Medido em 4.397 dias de 58 pessoas do [LifeSnaps](https://doi.org/10.5281/zenodo.6832242) (CC BY 4.0, Fitbit Sense), contra os dias do mesmo tipo da própria pessoa a até 42 dias dali, com o fim de semana como folga. O dia seguinte fica com 0,12 do que afastou os passos e a distância do normal, 0,06 dos minutos ativos, 0,34 das calorias, 0,27 do pulso médio do dia, 0,32 do estresse, 0,23 da respiração e 0,22 da temperatura da noite. A conta usa valores perto desses, ou o da própria pessoa quando ele é maior. Onde ninguém mediu, como na água e na glicose, vale 0,3.
- **Os números são julgados primeiro por área do corpo, e só depois um a um.** A página fala área por área, e o Movimento, com muitos números que andam juntos, não pode decidir o que se diz da Respiração. Em oito semanas reais em ordem sorteada, em que nada mudou de verdade, 5,9% das páginas dizem algo falso (5,3% com todos os números num monte só), e 0,7% dos números. São 3.420 páginas com até 16 números cada. Em troca, uma mudança que existe numa área de poucos números aparece mais: 5 pontos de estresse são ditos em 24,4% das vezes, contra 14,5%.
- **Os números entram como são.** Passos e minutos têm dias muito acima dos outros, e a raiz quadrada ou o logaritmo os aproximam. Nenhum dos dois ajudou: 3.000 passos a mais eram ditos em 28,6% das vezes com o número puro, 27,4% com a raiz e 23,4% com o logaritmo.
- **O preço é não ver mudanças que existem.** De 8 semanas reais em ordem sorteada, com uma mudança posta nas 4 últimas: 3.000 passos a mais por dia são ditos em 24,5% das vezes, e 1.500 em 3,9%; 1 respiração a mais por minuto, em 61,6%; 0,5 °C a mais na pele, em 45,9%; 20 minutos ativos a mais, em 8,6%. Em 0,4% das vezes ou menos a frase vai para o lado errado. Nas outras a página diz que os dias variam demais para saber, e não que nada mudou.
- **Nas semanas como elas vieram,** ela diz que algo mudou em 19 de 97 páginas (3,8% de 1.110 números). Quantas dessas mudanças existiram, não dá para saber.
- **O que se mede de vez em quando tem conta própria.** O peso e a gordura vêm da balança (`ScaleTrend`, com o que a água do corpo e o aparelho podem mudar sozinhos), e a pressão de 7 dias, de `HomePressure`. O VO₂ máximo não é comparado: a página só diz onde ele cai para a idade. De avisos e sintomas ela conta os dias.

## O que se diz de uma manhã

Tudo fica num lugar só, o `SleepDiaryStore` (`sleep_diary.json`, vai no backup): como a pessoa acordou, a nota da noite, a energia, os fatores, as etiquetas com as palavras dela e a nota curta. O cartão **Como você se sentiu ao acordar?** do Sono e o **Diário matinal** são duas portas para a mesma coisa. Até dezembro de 2026, a resposta rápida e as palavras próprias ficavam em outro arquivo: não entravam em comparação nenhuma, e continuavam lá quando o diário de um período era apagado.

- **Uma resposta só vale pelo que estava à vista (`Entry.asked`, `Entry.told`).** O diário completo mostra os 11 fatores. O cartão rápido mostra 5, e mais o que a pessoa marcou nas 6 semanas antes e depois daquela manhã (`offered`). O que estava à vista e não foi marcado é um "não". O que não estava, ninguém disse, e a noite fica de fora daquele hábito. Antes, responder ao cartão rápido fazia os outros 6 valerem como "sem".
- **Dizer só como acordou não diz nada dos fatores,** que nessa hora não aparecem.
- **As respostas das versões anteriores não guardaram o que estava à vista.** Uma que tem energia, nota curta ou um fator que o cartão rápido não mostrava veio do diário completo, e vale pelos 11. As outras valem pelos 5.
- **As palavras da pessoa são etiquetas como as outras** (`own:` antes da palavra): entram em **Comparar noites com e sem**, em **Noites parecidas com a última** e no relatório. São até 8 por manhã, de até 32 letras. "Chá" e "chá" são a mesma, e a que o diário já tem com nome, como "viagem", vira aquele fator. Uma palavra desmarcada na única manhã em que estava some da lista, e não vira "sem".
- **Como a pessoa acordou é a energia da manhã (`Waking`):** com cansaço é 2, mais ou menos é 3, com disposição é 4. Do diário completo, 1 conta como cansaço e 5, como disposição.
- **Acordou com disposição** é uma das opções de **Comparar noites com e sem** (`Habits.byOutcome`): põe as noites de que a pessoa acordou com disposição contra as de que acordou com cansaço. "Mais ou menos" fica de fora. A nota da noite e a energia não são comparadas, porque são a própria resposta. Antes, uma frase no fim do cartão do diário subtraía a duração do meio dos dois grupos.
- **Ela é julgada sozinha, fora da lista dos hábitos.** Em quem acorda melhor quando dorme mais, essa diferença é certa, e na lista facilitaria as falsas dos hábitos, como a hora de dormir fazia (6,5% dos cartões, contra 4,3%).
- **Em noites reais, com as respostas sorteadas, ela aponta algo falso em 2,2% a 4,3% dos cartões.** São as mesmas 3.081 noites de 46 pessoas, em 15 casos: de 10% a 60% das manhãs com disposição, de 10% a 60% com cansaço, e a resposta repetida do dia anterior em nenhuma, em 30% ou em 60% delas (493 a 920 cartões por caso). Com 45 minutos a mais de sono nas noites com disposição, ela diz que foram mais longas em 25,8% das vezes (40% das manhãs com disposição e 30% com cansaço) ou em 13,4% (60% e 10%); com 30 minutos, em 9,8% e 6,5%.
- **Com as respostas de verdade, só 9 de 41 pessoas têm noites bastantes dos dois lados.** Em 1.202 manhãs daquelas noites a pessoa disse como se sentia até 6 horas depois de acordar: 436 com disposição e 144 com cansaço. O cartão disse algo a 1 das 9, mas elas apontam para o mesmo lado: a noite antes de acordar com disposição foi a mais longa nas 9 (32 minutos, no meio delas), com repouso mais baixo em 7 de 8 e VFC mais alta em 7 de 8. Com as respostas de cada pessoa embaralhadas entre as manhãs dela, o cartão aponta algo em 3,1% de 1.547 vezes.

## O que o app sabe do dia sem o diário

**Comparar noites com e sem** funciona sem ninguém preencher nada. `DaysBefore` monta o dia que terminou em cada noite, desde que a pessoa foi dormir na noite anterior (ou desde a meia-noite, quando essa noite não é conhecida), e diz o que ele teve. O que ninguém sabe não vira "sem": a noite fica de fora daquele hábito.

| Hábito | Com | Sem | Fica de fora |
| --- | --- | --- | --- |
| Treinou no dia | um treino registrado, também caminhada | nenhum | nada |
| Registrou caminhada no dia | uma caminhada registrada | nenhuma | nada |
| Treino tarde | um treino, sem ser caminhada, que acabou menos de 4 horas antes da hora em que a pessoa costuma dormir, ou o que está no diário | nenhum treino assim | o dia de treino com menos de 5 noites próximas e do mesmo tipo, que são as que dizem essa hora |
| Cochilo | o que a pulseira viu ou o que está no diário | nenhum, com 10 horas ou mais de pulseira fora do sono, ou com o cochilo à vista no diário daquela manhã e não marcado | os outros dias |
| Dia com mais passos | o terço com mais passos | o terço com menos | o terço do meio e os dias com menos de 10 horas de pulseira fora do sono |
| Dia com mais estresse medido | o terço com mais, contra o comum das mesmas horas | o terço com menos | o terço do meio e os dias com menos de 6 horas medidas |
| Foi dormir mais tarde | o terço que começou mais tarde | o terço que começou mais cedo | o terço do meio |
| CPAP por 4 horas ou mais | 4 horas ou mais de uso | menos de 4 horas; sem uso nenhum, só entre duas noites com uso e onde tudo foi lido: a conta inteira do myAir, ou os dias de que a própria máquina falou | as noites antes da primeira com uso, as depois da última e as que a pessoa excluiu |
| Acordou com despertador | um despertador do celular ou da pulseira marcado para entre 30 minutos antes e 10 depois de acordar, ainda marcado na última olhada antes da hora dele | nenhum despertador até lá, ou um que só tocaria depois | as noites sem olhada nas 18 horas antes de acordar, as atrás do horário de outro app, as sem a lista da pulseira e as em que um tocou e o sono seguiu |
| Lembrete de dormir | o lembrete deste app ligado quando a pessoa deitou | desligado | as noites antes da primeira olhada |

- **Passos, estresse e hora de dormir sempre existem, e por isso os dias são divididos em três (`Habits.thirds`).** São os dias do mesmo tipo, a até 42 dias, e pelo menos 9 deles. O terço de cima é comparado com o de baixo. O do meio se parece demais com os outros dois, e deixá-lo de fora diz mais do que cortar os dias ao meio ([Gelman, 2015](https://statmodeling.stat.columbia.edu/2015/11/24/beyond-the-median-split-splitting-a-predictor-into-3-parts/)).
- **Por que 4 horas depois do treino.** Em 4.084.354 noites de 14.689 pessoas, treinos que acabaram 4 horas ou mais antes do sono não vieram com mudança nenhuma nele ([Leota e outros, 2025](https://doi.org/10.1038/s41467-025-58271-x), pelo PubMed). A conta vai até a hora em que a pessoa costuma dormir, e não até a hora em que dormiu naquele dia: um treino que atrasa a noite não pode deixar de ser tarde por causa disso.
- **Despertador e lembrete só valem da versão que os trouxe em diante (`Evenings`, `files/evenings.json`).** Nem o Android nem a pulseira guardam que despertador houve numa noite que passou. O app anota o próximo despertador quando ele muda e de hora em hora enquanto roda.
- **Por que 4 horas de CPAP.** É como os estudos costumam dizer quem usa o aparelho ([Weaver e Grunstein, 2008](https://doi.org/10.1513/pats.200708-119MG), pelo PubMed). Não é o quanto basta: em [outro](https://doi.org/10.1093/sleep/30.6.711), a melhora só deixou de crescer a partir de 4, 6 ou 7,5 horas, conforme o que era medido.
- **O que o app sabe sozinho é julgado à parte do diário (`Habits.Kind.automatic`).** São muitos hábitos, e num monte só eles dificultariam dizer o que alguém se deu ao trabalho de marcar. Nas noites reais, um hábito do diário em 35% delas, com 3 bpm a mais, é dito em 38,8% das vezes, e num monte só seria em 30,0%. O preço é que cada grupo pode errar por si: sem nada de verdade em nenhum dos dois, o cartão aponta algo em 6,9% das vezes.

Medido nas mesmas 3.081 noites reais, com os treinos, os cochilos, os passos e as horas de dormir daqueles relógios:

| Os hábitos que o app sabe sozinho | Aponta algo |
| --- | --- |
| Os dias da própria pessoa | em 63,0% das 46 pessoas, e em 23,9% sem contar a hora de dormir |
| Os dias de outra pessoa, em que nada pode ser verdade | em 3,3% de 2.052 cartões |
| Os dias de outra pessoa, ao lado da hora de dormir da própria | algo falso em 4,4% de 2.042 |

- **O que apareceu nos dias da própria pessoa.** Quem foi dormir mais tarde dormiu menos (25 das 46 pessoas), ficou menos tempo acordado durante a noite (11) e teve a VFC menor (4). Depois de um dia com mais passos, apareceu repouso mais alto em 3 pessoas, VFC menor em 2, sono profundo maior em 2 e hora de dormir mais tarde em 2. Do treino tarde não apareceu nada: só 11 pessoas tinham noites para comparar.
- **O que não foi medido.** O estresse e o CPAP não existem naqueles dados do jeito que a Band 10 e o aparelho da ResMed os dão. A luz ficou de fora do cartão: a pulseira só a mede com **Luz e movimento** ligado em **Controle > O que ela mede**, e até dezembro de 2026 nenhum valor dela tinha chegado.

## O aviso de esforço, conferido em noites reais

**Descobertas > Noites em que o corpo estava sob esforço** e a notificação **Avisar de manhã** usam a mesma conta, `NightSentinel`: repouso e respiração acima do seu normal, VFC e oxigênio abaixo dele, somados. A primeira versão foi escolhida só em noites inventadas. Em dezembro de 2026 as duas rodaram, com o código do app, nas noites reais de 33 pessoas ([LifeSnaps](https://doi.org/10.5281/zenodo.6832242)). Em cada noite que a conta julga começou uma doença inventada de três noites, uma de cada vez: fraca (repouso 3 bpm mais alto, VFC 15% menor e 0,7 respiração a mais por minuto), moderada (6 bpm, 30% e 1,5) ou forte (9 bpm, 45% e 2,2).

| Sinais e conta | Acha das fracas | Das moderadas | Das fortes | Das fortes, já na primeira noite | Avisos por ano |
| --- | --- | --- | --- | --- | --- |
| Repouso e VFC, conta antiga | 9% | 23% | 45% | 34% | 3,4 |
| Repouso e VFC, conta nova | 13% | 33% | 59% | 42% | 6,2 |
| Com a respiração, conta antiga | 8% | 26% | 53% | 41% | 4,6 |
| Com a respiração, conta nova | 18% | 47% | 76% | 56% | 7,6 |
| Com a respiração e o oxigênio, conta antiga | 6% | 17% | 43% | 32% | 3,9 |
| Com a respiração e o oxigênio, conta nova | 16% | 44% | 75% | 53% | 7,5 |

- **Como a conta junta os sinais.** Cada um vira quantos desvios saiu do normal da pessoa, para o lado do esforço. A soma é dividida pelo quanto ela varia numa noite comum, e para isso a conta sabe quais andam juntos: nas noites reais, 0,69 entre repouso e VFC, 0,44 entre repouso e respiração, 0,26 entre VFC e respiração, e perto de zero com o oxigênio. Dois sinais que costumam mudar juntos provam menos que dois que mudam cada um por si.
- **Avisa com 3 desvios, numa noite ou em duas seguidas juntas.** Com o mesmo número de avisos, somar duas noites acha 4 a 8 pontos a mais das doenças fortes. Um aviso dado continua enquanto a noite passar de 2 desvios, e não é dado de novo.
- **Por que 3.** Aqueles relógios medem também a temperatura da pele, que a conta não usa. Nas noites avisadas ela ficou 1,1 a 1,2 desvio acima do normal da pessoa, e mais de 1 desvio acima em 52% delas, contra 16% das outras. As noites que um limite de 2,7 acrescentaria quase não eram mais quentes que as comuns.
- **Por que 14 noites antes.** Com 7 a 13, uma noite passava do limite quase tantas vezes por ser boa demais quanto por ser ruim: 3 de 8, 5 de 7 e 4 de 6, conforme os sinais. Com 14 ou mais, 1 de 10, 1 de 12 e 0 de 12.
- **O que foi dito numa manhã fica dito.** O limite antigo subia com o número de noites, e um aviso sumia da lista meses depois: 12 de 34, 6 de 36 e 3 de 28 sumiram. Com o limite fixo, nenhum.
- **O preço: 6 a 8 avisos por ano, em vez de 3 a 5.** Quantos eram à toa não dá para saber, porque ninguém nesses dados disse quando ficou doente. O que dá para dizer: o lado contrário, o das noites boas demais, passa do mesmo limite 0,4 a 1,1 vez por ano. Com os sinais de cada pessoa em ordens diferentes, para que nunca mudem juntos por um motivo só, são 1,9 a 3,0 avisos por ano. Em noites comuns inventadas, são 0,7 a 1,0: nas reais, cada sinal passa de 3 desvios em 2% a 3% das noites, e nas inventadas, em 0,1%.
- **As noites avisadas também foram as de dormir tarde e pouco.** Nelas a pessoa dormiu 1,2 a 1,4 desvio mais tarde e 0,5 a 0,8 desvio menos, e tinha andado mais no dia. Por isso o aviso lembra o tempo de sono quando ele também saiu do normal, sem contar com ele.
- **A notificação diz o que mudou e quanto.** Antes dizia só quantos sinais tinham mudado, e só podia ser ligada com 60 noites conferidas e com todos os avisos passados respondidos. Agora pode ser ligada a qualquer hora, e não vem quando há doença marcada naquela manhã ou na véspera. Ela tem no máximo quatro linhas de números, porque com a letra no maior tamanho o Android corta o resto sem avisar: quando os quatro sinais e o sono saíram do normal, o sono fica e o sinal que mudou menos sai. A tela mostra todos.
- **Nenhum aviso assim é um teste de doença.** Num estudo com 2.745 pessoas que tiveram COVID-19 ([Natarajan e outros, 2020](https://doi.org/10.1038/s41746-020-00363-7), no PubMed), uma conta treinada com os dados delas achou 43,7% dos dias de doença quando podia errar em 5% dos outros. No estudo do próprio Google, com 470 pessoas ([Esmaeilpour e outros, 2024](https://doi.org/10.2196/53716), no PubMed), 4% a 10% dos avisos eram mesmo de doença.

## A pontuação de recuperação, conferida em manhãs reais

A pontuação (`Readiness.score`) junta até quatro partes: a VFC noturna (peso 40), as horas de sono (25), a frequência em repouso (15) e o treino recente (20). As três primeiras dizem a que distância do seu normal a noite ficou: no meio dele valem 75, e cada desvio tira ou dá 25. Os pesos são escolha do app. Em dezembro de 2026 ela rodou, com o código do app, em 2.047 manhãs de 69 pessoas com um Fitbit Sense ([LifeSnaps](https://doi.org/10.5281/zenodo.6832242), CC BY 4.0), que também diziam como se sentiam. Contam as 21 que, até 6 horas depois de acordar, disseram às vezes cansaço (87 manhãs) e às vezes disposição (234). A pergunta: de duas manhãs da mesma pessoa, uma de cada, em quantos pares a com disposição teve o número melhor. Por acaso, seria em 50%.

| O número da manhã | Acerta | Margem |
| --- | --- | --- |
| A pontuação | 71% | 62% a 79% |
| A pontuação como era antes, com a nota do sono no lugar das horas de sono | 66% | 58% a 74% |
| Só a frequência em repouso (ali, a do sono fora do REM) | 69% | 61% a 76% |
| Só as horas de sono | 67% | 57% a 77% |
| Só a VFC | 62% | 54% a 70% |
| Só o treino recente (17 pessoas) | 62% | 52% a 70% |

- **Os níveis também acompanham.** Houve cansaço em 10% das manhãs de **Boa recuperação** com resposta, em 15% das de **Recuperação moderada** e em 26% das de **Pegue leve**.
- **Ela não acompanha tensão nem ansiedade.** Entre uma manhã tensa e uma com disposição, acerta 54% dos pares (46% a 61%; 23 pessoas), o que pode ser acaso. **Como é calculado** diz as duas coisas.
- **As horas de sono são comparadas com as suas, e não com uma tabela.** A parte do sono era a nota do sono, em que 7 horas valem o mesmo para todo mundo. Em 16.407 manhãs de 49 jogadoras de dois times de futebol ([SoccerMon](https://doi.org/10.1038/s41597-024-03386-x), CC BY 4.0), as horas pela tabela da nota acertaram 52,5% dos pares, e as horas contra o normal da própria jogadora, 55,0%: 2,5 pontos a mais (1,2 a 3,7), e o mesmo ganho em cada time. Em 9.542 noites de 833 pessoas, dormir mais que o próprio costume também veio com uma manhã mais alerta ([Vallat e outros, 2022](https://doi.org/10.1038/s41467-022-34503-2), pelo PubMed). As manhãs do LifeSnaps ajudaram a escolher essa conta; as das jogadoras são a prova de fora.
- **O preço: quem dorme pouco todas as noites não perde pontos por isso.** O normal dessa pessoa é dormir pouco. Quem conta o sono que falta é **Sono em atraso**.
- **Os pesos ficam como estão.** De 969 combinações, a melhor para as outras pessoas, julgada na que ficou de fora, acertou 2,3 pontos a mais (−1,1 a 6,4): pode ser acaso.
- **O treino recente também fica.** Comparar o treino da véspera com o normal da pessoa acertou mais nos dois times (58,3% contra 54,2%, e 55,9% contra 51,4%), mas menos em 17 pessoas comuns (51,2% contra 62,6%).

### A proposta de outros pesos

**Bate com o que você sente?** guarda, de cada manhã, se a pessoa se sentia melhor, igual ou pior do que a pontuação dizia. Com 14, 28, 56 e 112 respostas o app procura (`ReadinessFeedback.look`) a troca de 10 ou 20 pontos de peso entre duas partes que mais aproxima a pontuação dessas respostas. Ele só a propõe se, com as mesmas respostas em outra ordem, no máximo 11 de 999 sorteios chegam a tanto. Depois da 112ª a conta recomeça. A regra anterior não tinha essa prova: a quem respondia por sorteio, ela propunha outros pesos em 48% a 75% das vezes em 60 manhãs.

Medido com o código do app, com as partes de 1.922 manhãs de 31 pessoas do LifeSnaps e respostas inventadas. A última linha usa o que 36 jogadoras do SoccerMon disseram de verdade, sem relação com aquelas noites.

| Quem responde | Até 14 respostas | Até 28 | Até 56 | Até 112 |
| --- | --- | --- | --- | --- |
| Sente outros pesos, com erro de 8 pontos por manhã | 0,3% a 61% | 8% a 99% | 77% a 100% | 98% a 100% |
| Sente outros pesos, com erro de 15 pontos | 1,5% a 28% | 11% a 78% | 41% a 94% | 74% a 100% |
| Responde por sorteio | 0,6% a 1,0% | 1,1% a 1,9% | 2,1% a 2,6% | 2,7% a 3,1% |
| Sente-se melhor na primeira metade e pior na segunda, sem relação com a noite | 0,5% | 1,3% | 7,4% | 9,8% |
| Responde com o que outra pessoa sentiu | 0,0% | 0,6% | 1,6% | 2,7% |

- **Quem sente os pesos do app recebe uma proposta em 1,9% a 2,7% das vezes.** Quando a pessoa sente mesmo outros pesos, os propostos ficam mais perto dos dela em 94,5% a 100% das vezes.
- **O preço é esperar.** Quem dá quase todo o peso ao treino recente só costuma receber a proposta com 56 respostas ou mais, porque essa parte muda devagar e fica em 100 em três de cada quatro manhãs.
- **O que não foi conferido:** a Band 10, e uma pessoa que responda de verdade a essa pergunta.

## O que mexe com o seu coração

`HeartMovers.of` responde se o coração costuma bater mais rápido ou mais devagar durante uma reunião, com uma pessoa, depois das mensagens de alguém, num app, num lugar ou com um artista. Cada momento é comparado com **os mesmos minutos de outros dias**, do mesmo tipo (trabalho ou folga), a no máximo 42 dias dele, sem aquela coisa e sem os dias marcados. Os momentos de um dia contam como um só.

A conta foi escolhida em dezembro de 2026 em 2.960 dias de 47 pessoas com um Fitbit Sense, que lê o pulso a cada minuto ([LifeSnaps](https://doi.org/10.5281/zenodo.6832242), CC BY 4.0). Ali foram sorteadas coisas que não significam nada, com horas e durações parecidas com as de reuniões, lugares, apps, chamadas e mensagens. Comparar com os minutos logo antes, como faz o [Body Lab](https://mibandnotify.com/features/body-lab/) do Notify, põe na conta da reunião o que a hora já faria sozinha. Quantas vezes a margem de 95% deixou o zero de fora, nas mesmas cerca de 800 coisas de cada tipo, quando o certo é até 5%:

| Coisa sorteada | Contra os 15 minutos antes | Contra a mesma hora de outros dias |
| --- | --- | --- |
| Reunião da semana | 9,4% | 4,3% |
| Lugar | 9,0% | 3,1% |
| App na tela | 6,3% | 2,1% |
| Chamada | 4,2% | 3,0% |
| Mensagem | 4,0% | 4,6% |

Os números do primeiro jeito também se espalham de 1,3 a 1,8 vez mais, e por isso achariam menos.

- **Sem o que os passos somam (`PulseWithoutSteps`).** Anda-se até a reunião, e isso não é a reunião. A conta aprende com os minutos da própria pessoa quanto os passos somam na hora e nos minutos seguintes, com duas memórias, de 2 e de 45 minutos. Naqueles dias, 10 passos por minuto somavam 3,0 bpm na hora (2,0 a 3,8, sem os 10% de cada ponta) e, se mantidos, até outros 3,1 (1,1 a 4,6). Com poucos dias, o costume de todos pesa como 3 dias dela: o erro cai de 2,2 para 1,3 bpm com 3 dias, de 1,4 para 1,1 com 7 e de 1,0 para 0,6 com 14. Os minutos em que os passos somam 8 bpm ou mais, o sono, os treinos e a hora depois deles não contam.
- **Por que não contar só os minutos parados.** Só um terço do tempo acordado está a mais de 12 minutos do último passo. Assim, 46% dos trechos de 20 minutos teriam um valor; tirando o que os passos somam, são 92%.
- **A hora anterior entra na conta.** Uma gripe ou uma noite ruim acelera o dia inteiro. O que já estava diferente na hora anterior é descontado: 85% logo depois dela, e cada vez menos, até um terço depois de duas horas e meia. Um momento sorteado de 60 minutos fica a 6,7 bpm (o desvio) da mesma hora dos outros dias, e a 4,9 com o desconto; um de 20 minutos, a 7,9 e 5,4; um de 3 horas, a 5,9 e 5,0. **O preço:** o que já sobe nessa hora por causa do que vem aí sai da conta também.
- **Contra o acaso.** Uma página tem muitas coisas, e algumas pareceriam mexer com o coração por sorte. Vale o mesmo limite dos hábitos e dos números de um dia (`TwoGroups.limits`), primeiro para cada grupo inteiro e depois para cada coisa dele. E só se diz uma diferença a partir de 3 bpm, a que também se usa em estudos do dia a dia para o batimento a mais que vem com emoções ([Verkuil e outros, 2016](https://doi.org/10.1007/s12160-016-9795-7), pelo PubMed). **Quase sem diferença** é quando a margem inteira cabe em 3 bpm. O resto é **Ainda não dá para dizer**.

Medida com o código do app nos dias daquelas 47 pessoas, também com leituras mais raras, tiradas das mesmas: a pulseira pode medir a cada 1, 10 ou 30 minutos. São 1.290 páginas de coisas sorteadas, com 26 coisas cada uma em média, e 5.160 efeitos postos nos batimentos de propósito.

| O pulso é lido a cada | 1 min | 5 min | 10 min | 30 min |
| --- | --- | --- | --- | --- |
| Páginas que disseram algo falso | 3,7% | 3,2% | 4,3% | 4,5% |
| Acha 5 bpm com 10 a 14 dias | 35% | 31% | 27% | 14% |
| Acha 5 bpm com 21 a 30 dias | 73% | 65% | 59% | 35% |
| Acha 10 bpm com 5 ou 6 dias | 24% | 23% | 22% | 15% |
| Acha 10 bpm com 10 a 14 dias | 88% | 85% | 79% | 62% |
| Margem com 10 a 14 dias, para cada lado | 3,4 bpm | 3,6 bpm | 3,9 bpm | 4,8 bpm |

- **O que ela acha tem o tamanho certo.** O efeito achado foi, no meio, de 0,99 a 1,01 do que foi posto, a margem o continha em 94,7% a 96,1% das vezes, e nenhum saiu com o sinal trocado.
- **Cada leitura vale só para o momento em que foi feita.** Com uma leitura a cada 30 minutos, cada uma valia no começo para os minutos em volta, dentro e fora da reunião: o efeito saía com 0,67 do tamanho, e a margem só o continha em 78,8% das vezes. A página avisa quem mede a cada 10 minutos ou mais.
- **Um efeito conhecido, que ninguém pôs ali.** Entre 60 e 120 minutos depois de um treino forte (média de 120 bpm ou mais; 12 pessoas, 168 dias), a conta acha 2,5 bpm a mais (0,1 a 4,8). Entre 120 e 180, 0,4 (−0,5 a 1,3). Na hora de 120 a 60 minutos antes do treino, −0,4 (−1,2 a 0,4).
- **O que as pessoas disseram sentir mexeu pouco.** Em 5.029 respostas de hora em hora, a tensão veio com 0,3 bpm a mais (−0,3 a 0,8; 23 pessoas) e a calma, com 0,3 a menos (−0,8 a 0,2; 27 pessoas). Por isso **Quase sem diferença** e **Ainda não dá para dizer** serão comuns.
- **Costuma vir junto.** Uma reunião traz pessoas, um lugar e um café. A página de uma coisa lista o que está em pelo menos metade dos momentos dela e, nas mesmas horas dos outros dias, em 50 pontos a menos. O escritório, que está lá também nos outros dias, não explica nada. E só entra o que pode ser o motivo: o que mexe para o mesmo lado ou ainda não tem resposta.
- **Conferida por uma segunda conta.** Outro programa, escrito à parte em Python, deu os mesmos dias e a mesma diferença em 600 coisas, a menos de um milionésimo de bpm. A margem, que nele vem da curva de Student do SciPy e no app da aproximação de Wallace, ficou a até 0,1 bpm com 5 e 6 dias e a 0,001 a partir de 15.

### O que conta como um momento

| Tipo | De onde vem | Desde quando | O que conta |
| --- | --- | --- | --- |
| Reunião, e cada pessoa convidada | Agenda do Android | Um ano para trás | O que tem hora e dura até 8 horas. Com mais de 10 convidados, só a reunião. Um número ou uma data no fim do título não separa duas (“Aula 3” e “Aula 4”) |
| Chamada | Registro de chamadas do Android; as de apps, pelo aviso da chamada em curso | Um ano para trás; as de apps, desde a instalação | As atendidas, até 5 minutos depois |
| Mensagem de uma pessoa ou de um grupo | Notificações de conversas | Desde a instalação | 20 minutos a partir dela |
| Artista | O que toca no celular | Desde a instalação | A partir de 3 minutos; uma pausa de até 5 não separa. Vídeos e podcasts contam |
| App na tela | Acesso ao uso, do Android | Os poucos dias que o Android guarda, e daí em diante | A partir de 5 minutos seguidos; olhar outra coisa por até 1 minuto não separa. Um app que não está mais no celular sai da lista |
| Lugar | Localização do celular, a cada 10 minutos, pelas redes | Desde que é ligado | Paradas de 20 minutos ou mais. Casa é onde o celular dorme em pelo menos 3 noites, e não é um lugar da lista: é com o que se compara |

- **O nome é o que junta.** Maiúsculas, sinais invisíveis e o tipo do traço não separam duas pessoas; um número de telefone é o mesmo com qualquer traço. Quem aparece com um nome na agenda e com outro no WhatsApp são duas coisas.
- **O que é deixado de fora sai inteiro.** Uma reunião deixada de fora conta como se não estivesse na agenda, também para as pessoas dela.
- **O que é guardado, e onde.** A agenda e o registro de chamadas são lidos, e não copiados. O resto fica em `moments.db`: quem escreveu e quando, o artista e a hora, o app e o tempo, os lugares. Nunca o texto, a música nem o caminho entre dois lugares. O que a pessoa decide fica à parte, em `moment_choices.json`: os nomes dos lugares, o que deixou de fora e quando apagou tudo. Num celular sem espaço uma anotação se perde, e uma decisão espera até caber. Esses arquivos não vão para o backup do app nem do Android, para exportações, para registros de diagnóstico nem para a IA. Se o primeiro se estragar, o Android começa outro vazio, e as decisões continuam. Tudo se apaga na própria página, e só um período, em **Gerenciar e apagar dados**.
- **Cada fonte pode ser desligada, e tudo pode ser apagado, na própria página.** Lugares começam desligados e pedem a localização exata o tempo todo, porque a aproximada só diz a região, de [cerca de 3 km²](https://developer.android.com/develop/sensors-and-location/location/permissions). As outras cinco começam ligadas e só leem depois que o Android permite cada uma. Antes de distribuir o app, todas devem começar desligadas.

## O que anda junto, entre as partes da saúde

A mesma conta dos hábitos (`TwoGroups`), com os dias de muito (terço mais alto) contra os de pouco (terço mais baixo) do primeiro número, do mesmo tipo de dia, a até 42 dias, em 365 dias; os pares de uma mesma causa são julgados como um grupo. Medida em 29 de dezembro de 2026 com os dias de 58 pessoas do LifeSnaps (Yfantidou e outros, 2022, [doi 10.5281/zenodo.6832242](https://doi.org/10.5281/zenodo.6832242), CC BY 4.0), em 7 pares de atividade e sono com passos, sono, batimento em repouso, VFC e estresse (o LifeSnaps não tem luz nem humor nessa forma):

| Os efeitos de cada pessoa | Comparações | Ditas |
|---|---|---|
| De outra pessoa, nas mesmas datas (nada é verdade) | 5.329 | 0,5% |
| Da própria pessoa, movidos semanas inteiras | 3.771 | 1,1% |
| Como são | 276 | 4,0% |

Pôr de propósito algo nas noites depois de dias ativos: 2 bpm a mais no batimento em repouso foi dito em 15 de 52 pessoas; 4 ms a menos na VFC, em 3 de 30; 25 minutos a menos de sono, em nenhuma de 45. Nunca ao contrário. Com cerca de quatro meses por pessoa a conta é cautelosa e perde coisa: o sono varia de uma noite para outra muito mais do que 25 minutos.

## O que foi medido em simulação

Noites inventadas, sem nada para achar. A meta era ficar em silêncio em pelo menos 95% das vezes; os testes repetem essa conta.

- Dia da mudança, três sinais: 0,3% a 2,3%, de 60 a 365 noites.

O silêncio tem preço, e a tela deve dizer isso:

- Mudança de repouso em 120 noites: acha 98% das de 4 bpm, 85% das de 3 e 42% das de 2.
- Teste em mim com o sono variando 45 min por noite, 8 blocos de 2 + 2 noites (32 noites): acha 93% dos efeitos de 70 min e 32% dos de 30. Por isso "não sei" será comum. O mesmo com a VFC, medido em noites reais, está em [Quanto de VFC dá para notar](#quanto-de-vfc-dá-para-notar).

## O que não dizer

- A constância vem de um [estudo com grupos](https://doi.org/10.1093/sleep/zsad253). Não prometa anos de vida.
- A sentinela não diz a causa: doença, álcool, calor e treino pesado se parecem.
- A assinatura mostra o que anda junto, não o que causou. Só o teste em mim, por ter sorteio, chega perto disso.
- O que mexe com o coração também só mostra o que anda junto. A reunião vem com as pessoas, a sala e o café dela, e a página não diz qual deles foi.

## Ainda não verificado

- Nenhuma dessas contas foi conferida em noites reais da Band 10. As dos hábitos, das 4 semanas (das noites e dos números de um dia), do pulso de um dia, da sentinela e da pontuação de recuperação rodaram em noites e dias reais de pessoas com outro aparelho (LifeSnaps), menos o estresse e o CPAP do cartão dos hábitos, e a pressão, a glicose e o que se come e bebe da aba Saúde; as outras, só em pessoas inventadas. **Comparar com outro mês** usa a conta das 4 semanas, que nas noites reais foi medida com 28 noites contra 28; com meses, só em pessoas inventadas. **Acordou com disposição** e a pontuação de recuperação rodaram também com o que aquelas pessoas disseram ao acordar, mas poucas disseram o bastante: 9 e 21. Quantas noites têm VFC e respiração aparece em `NightSentinel.Result.coverage`.
- `HeartMovers` rodou no pulso de outro aparelho, com as leituras mais raras tiradas das de cada minuto. Falta a Band 10, com a agenda e as conversas de verdade, e o que só um celular da Samsung mostra: a lista está nas pendências do [guia de retomada](handoff-codex.md).
- A respiração vem dos batimentos (pacotes de sono `0x01`, os mesmos da VFC; tabela `breathing`), também nas noites antigas cujo arquivo ainda está guardado. Eles vieram nas duas noites conferidas. Falta ver em quantas o número aparece.
- A VFC já sai sem o erro da própria pulseira ([spec-hrv-vo2-load.md](protocol/spec-hrv-vo2-load.md) §8.3). Isso foi conferido em noites públicas, com o erro somado por cima, em pessoas acordadas com um relógio no pulso e uma cinta no peito, e em 13 pessoas dormindo com um sensor no pulso e um eletrocardiograma ao mesmo tempo. Nunca numa Band 10 ao lado de um eletrocardiograma. Os resultados desta página em pessoas reais não mudaram: a VFC delas é a que o Fitbit deu.

## Semanas lado a lado

Cada uma das 12 semanas (sete dias terminando hoje) é comparada com os 42 dias antes do primeiro dia dela, sem os atípicos, pela mesma conta das médias (`PersonalRange.rangeOfAverage`). Uma semana precisa de 4 dias; fora do normal é estar fora da faixa e a pelo menos o que vale notar do meio dela (`protocol/.../overview/Weeks.kt`).

Medido em 30/12/2026 nos dias reais do LifeSnaps (Fitbit; [Yfantidou et al. 2022](https://doi.org/10.1038/s41597-022-01764-x)), com cada pessoa uma vez e as últimas 12 semanas dela. Semanas ditas fora do normal, como foram vividas e com os mesmos dias em ordem sorteada, em que nada mudou de verdade:

| Número | Pessoas | Semanas com faixa | Fora | Fora em ordem sorteada |
|---|---|---|---|---|
| Sono | 47 | 363 | 7,4% | 7,4% |
| Passos | 57 | 472 | 12,1% | 4,9% |
| Estresse | 18 | 140 | 13,6% | 2,1% |
| VFC | 32 | 252 | 17,9% | 3,2% |
| Coração no sono não REM | 32 | 247 | 19,4% | 6,9% |

A faixa foi desenhada para deixar cerca de 1 em cada 10 de fora quando nada muda, e em ordem sorteada deixa menos. O que passa disso nos dias vividos vem do que dura no tempo: uma semana puxada para um lado, que é o que a tela quer mostrar. Alargar a faixa esconderia essas semanas.

A frequência em repouso que o Fitbit entrega não serve para medir isto: saía em 38,6% das semanas (2,0% em ordem sorteada), porque cada dia dela se parece muito com o anterior (correlação de 0,88, contra 0,33 do coração medido em cada noite). É um número alisado entre dias. Se a pulseira alisa o dela do mesmo jeito não foi verificado; se alisar, a frequência em repouso vai sair do normal mais vezes do que as outras.

A tela não escolhe "a semana mais diferente": mostra cada semana e diz o quanto é comum sair. A conta é a mesma das médias do Histórico.
