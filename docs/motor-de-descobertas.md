# Motor de descobertas

Contas puras em `protocol/discovery`, sem tela e sem leitura do banco. A tela é **Histórico > Descobertas**. Cada função devolve o número, a margem (cerca de 95%) e quantas noites usou. Com pouca noite ela devolve nulo ou "não sei", em vez de um número fraco.

| O que responde | Função | Mínimo |
| --- | --- | --- |
| Constância: chance de estar no mesmo estado, dormindo ou acordado, 24 h depois | `SleepConstancy.of` | 7 pares de dias seguidos |
| Faixa pessoal de repouso, VFC, SpO₂, respiração ou sono | `PersonalRange.before` | 7 noites da mesma fonte, nos 42 dias anteriores |
| Sentinela: noites passadas em que teria avisado | `NightSentinel.replay` | 2 sinais, cada um com faixa pessoal |
| O dia em que o número mudou de patamar | `ChangeDay.find` | 42 noites |
| Noites parecidas e as etiquetas que elas têm | `NightSignature.of` | 20 noites com 3 sinais; 5 noites na etiqueta |
| Teste em mim: plano sorteado e resultado | `SelfTrial.plan` e `evaluate` | 6 blocos |

## Como alimentar

- Uma leitura por dia de acordar (`Reading.day` = dias desde 1970). Para sonecas e noites partidas, use `SleepDays` antes.
- Preencha `source` (pulseira ou importação). A faixa pessoal nunca mistura fontes, menos no tempo de sono, que a pulseira calcula e a importação só repassa. `ChangeDay` aponta a troca de fonte como suspeita. Atualizações de firmware entram por `markers`.
- Preencha `NightHistory.unusual` com os dias que a pessoa marcou (`unusualDays`: doença, viagem, mudança de turno ou noite atípica no diário, e os dias de um modo de vida). Eles ficam fora do que é normal e continuam comparados com ele. Os dias que já passaram são marcados de uma vez em **Modos de vida** (`LifeModeSwitch.mark`), que se abre já com os dias de um aviso ou de uma noite do diário (`Route.MarkDays`). Isso muda só as contas do app: nada vai à pulseira.
- Diário vazio é `tags = null` (desconhecido), não conjunto vazio (sem etiqueta).
- Guarde o plano sorteado inteiro, não só a semente.

## Como o app liga

- `DiscoveryHistory` (`:app`) lê o banco, o diário e o registro de firmware e monta o `NightHistory`; `DiscoveryReport.of` roda as contas do último ano. `ChangeDay` roda depois, porque é a mais demorada.
- VFC e respiração só existem de arquivos da pulseira. A respiração que versões antigas do app mediram e que não deu para medir de novo conta como outra fonte (`DiscoveryHistory.BAND_BEFORE`): nas duas noites conferidas, a conta antiga dava cerca de 1 por minuto a mais. Sono e SpO₂ levam a origem da noite; o repouso conta como importado quando nenhum arquivo da pulseira preencheu aquele dia.
- Uma versão de firmware vira suspeita no último dia em que respondeu, menos a mais nova. A atualização pode ter sido alguns dias depois.
- `DiscoveryStore` (`discoveries.json`, vai no backup) guarda só as respostas sobre os avisos e os testes. Apagar o diário de um período apaga também as respostas desse período.
- Marcar um dia de um aviso responde por ele, porque diz que houve motivo (`NightSentinel.reasons`): vale no cartão, na porcentagem dos avisos com motivo e no que falta para ligar o aviso da manhã.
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
- **Os dias marcados também saem dos passos e da fita.** Medido em 150 pessoas inventadas, com uma doença de 5, 10 ou 14 dias entre os 42 anteriores. Com esses dias na conta, andar metade do normal era avisado como "menos" em 78,1%, 48,8% e 14,2% das vezes; sem eles, em 88,2%, 88,5% e 87,7%. E um dia comum era avisado como "mais" em 29,0%, 32,6% e 39,0%; sem eles, em 26,0%, 25,8% e 26,6% (o ideal é 25%). Na fita, as meias horas comuns pintadas bem abaixo do normal caem de 14,7%, 16,7% e 18,7% para 13,2%, 13,2% e 13,4%. O preço: com menos de 10 dias comuns no período, os passos ficam sem comparação.
- **Os passos de uma folga são comparados com os das outras folgas, e os de um dia de trabalho com os dos outros (`WorkCalendar.kind`).** São folgas os dias livres da semana, os feriados e as datas marcadas em **Feriados e folgas**. Medido em 1.500 pessoas inventadas por caso. Para quem anda 9.000 passos no trabalho e 5.000 na folga, um sábado comum era avisado como "menos" em 66% das vezes, e agora em 29% (o ideal é 25%); um sábado com uma vez e meia os passos de costume, como "mais", em 20%, e agora em 69%; uma quarta com metade dos passos, como "menos", em 75%, e agora em 90%. Quem anda o mesmo todo dia e só acorda mais tarde na folga ouvia "menos" às 10h de 87% dos sábados comuns, e agora em 29%. O preço, para quem é igual todo dia: metade dos passos num sábado, avisada em 92% das vezes, passa a 91%. Bastam 7 dias do mesmo tipo, umas quatro semanas de folgas; antes disso valem todos os dias, e a frase diz de quais ela fala. O pulso de cada hora na fita continua com todos os dias: com até 10 bpm de diferença entre folga e trabalho, separar quase não muda as meias horas comuns pintadas bem abaixo ou bem acima (de 14,9% e 19,9% para 15,4% e 18,8%).
- **O tempo de sono antes de uma folga também é comparado só com o de antes das outras (`PersonalRange.before` com o `calendar`).** A noite é do dia em que se acorda: a de sexta para sábado é de folga. Medido em 20.000 pessoas inventadas por caso. Quem dorme 1 h a mais na folga lia "acima do normal" em 26,0% das folgas comuns, e agora em 5,6% (o ideal é 5%). Uma noite 1 h mais curta era avisada em 9,8% das vezes antes de uma folga e em 41,9% antes do trabalho, e agora em 28,8% e 49,1%. O preço, para quem dorme igual todo dia: antes de uma folga, essa noite curta era avisada em 41,8% das vezes, e agora em 38,2%. Bastam 7 noites do mesmo tipo; antes disso valem todas. Repouso, VFC, oxigênio e respiração continuam com todas as noites: o despertador decide quanto se dorme, não o que o corpo faz dormindo.
- **A hora de dormir antes de uma folga vem das outras noites antes de folga, e a de antes do trabalho também (`SleepTiming.before`).** Medido em 6.000 pessoas inventadas por caso. Para quem dorme 1 h mais tarde antes da folga, a hora que o app dava para essa noite errava em 46 minutos, em média, e agora em 20; a de antes do trabalho, em 16, e agora em 10. Uma noite comum antes da folga era chamada de "mais tarde" em 64,7% das vezes, e agora em 25,4%. Com 2 h de diferença, o erro antes da folga cai de 102 para 25 minutos. Bastam 3 noites do mesmo tipo; antes disso valem todas, e a frase diz de quais ela fala. O preço, para quem dorme à mesma hora todo dia: o erro sobe de 8 para 10 minutos antes do trabalho e de 8 para 14 antes da folga. Dez dias depois de mudar o horário em 1 h, a hora de antes da folga erra em 30 minutos, em vez de 14. Olhar mais dias acerta mais quando a rotina não muda, mas demora mais a acompanhar uma mudança (32 minutos de erro com 14 dias e 48 com 28), e por isso continuam 14.
- **As horas em pé de uma folga vêm das outras folgas (`usualOf` com o `calendar`).** Medido em 20.000 pessoas inventadas por caso. Para quem fica 4 h a menos em pé na folga, o normal dito num sábado errava em 3,3 h, em média, e agora em 0,7 h; num dia de trabalho, em 0,7 h, e agora em 0,4 h. O preço, para quem é igual todo dia: o erro na folga sobe de 0,4 h para 0,6 h. Bastam 7 dias do mesmo tipo; antes disso valem todos.
- **O estresse de um dia é comparado com as mesmas horas dos outros dias (`DayLevel.of`).** A média do dia muda com as horas em que ele foi medido: desce com a noite e sobe com a tarde. Medido em 4.000 pessoas inventadas por caso, com 12 pontos a mais das 8h às 18h nos dias de trabalho e a pulseira fora do pulso por 3 a 10 horas em 30% dos dias. Contra a média dos dias inteiros, ao meio-dia de uma folga comum a tela diria "abaixo do normal" em 35,4% das vezes, e num dia comum de trabalho em 15,3%. Contra as mesmas horas dos dias do mesmo tipo, em 5,2% e 4,2% (o ideal é 5%). Uma folga com 10 pontos a mais desde as 8h seria percebida, no fim do dia, em 13,1% das vezes, e assim é em 40,5%. O preço, para quem é igual todo dia: a mesma folga, percebida em 41,7% das vezes, passa a 37,8%. Ao meio-dia ainda há poucas horas para comparar, e esses 10 pontos só são percebidos em 16% a 18% das vezes.
- **A faixa de cada hora, atrás da linha do dia, vem dos quartos de hora, como a linha (`DayLevel.hours`).** A média de uma hora oscila menos que os quartos dela, e uma faixa feita dessas médias deixava de fora partes de um dia comum. Medido em 24 casos, de 7 a 30 dias conhecidos, com 4.000 pessoas inventadas em cada: entre 73,1% e 92,5% da linha de um dia comum ficava na faixa das médias, e fica entre 85,8% e 92,5% na dos quartos (o ideal é 90%). Com os 42 dias inteiros, 89,5% a 91,8%. A faixa nunca sai da escala da pulseira, de 1 a 100.
- **"Sua rotina", no Histórico, e "Comparar noites por fator", no Sono, separam pelas mesmas folgas.** Separavam sábado e domingo dos outros dias, e um feriado ou uma folga na quarta contava como dia de trabalho. As contas são as de antes: 3 dias de cada tipo para a rotina, e 3 noites com e 3 sem o fator (`MonthlyPatterns.Day.off`, `RoutineExperiment.NightRow.off`).
- **E saem da necessidade de sono e do jet lag social (`List<…>.ordinary`).** Medido em 600 pessoas inventadas por caso, com o acontecimento inteiro ou em parte nos últimos 28 dias. O jet lag erra mais de 30 minutos em 4,2% das vezes quando nada aconteceu. Com férias de 10, 14 ou 21 dias na conta, em 10,0%, 19,8% e 36,5%; sem elas, em 8,3%, 7,3% e 8,1%. Com uma troca de turno do mesmo tamanho, em 26,3%, 22,3% e 26,0%; sem ela, no mesmo que sem as férias. A necessidade erra mais de 15 minutos em 8,0% e 27,7% das vezes depois de 14 ou 21 dias doente; sem esses dias, em 0,3%. O preço: com 21 dias seguidos marcados, em 29,8% das vezes sobram noites de menos para o jet lag, e a tela diz quantas há. O sono em atraso conta todos os dias, porque o que faltou nos marcados faltou de verdade.
- **As semanas de treino usam a mesma conta, com até 11 semanas anteriores (`TrainingWeeks.usual`).** Medido em 20.000 pessoas inventadas por caso, com 7, 9 e 11 semanas. Em cinco jeitos de treinar, uma semana comum sai da faixa em 5,8% a 11,6% das vezes (o ideal é 10%). Para quem tem dias marcados, treinar metade do que treinaria naquela semana é avisado como "abaixo" em 66,5% a 72,9% das vezes, e o dobro como "acima" em 88,3% a 89,3%. Para quem treina quando dá, em 2,5% a 3,8% e em 35,7% a 37,8%: em 86,3% a 88,4% dessas pessoas a faixa começa em zero, e a tela diz "de até". Quem aumenta 5% por semana lê "acima" em 19,8% a 30,3% das semanas. Não é erro: a faixa vem de trás e ainda não subiu.
- **O que "Dias lado a lado" diz de um dia (`RibbonField.Column.apart`).** Contar as horas de cor clara não serve: em qualquer dia comum um sexto delas fica de cada lado, e a tela dizia "bem acima" ou "bem abaixo do seu normal" em 99,5% a 100% dos dias comuns inventados. Agora diz isso só do dia cuja cor média sai da faixa dos 42 dias anteriores, nas mesmas horas, ou que teve uma hora ou mais tão longe do normal quanto **Hoje** exige para avisar. Medido em 5 tipos de pessoa inventada, 150 de cada: 9,8% e 11,5% dos dias comuns, ou 40,5% a 50,9% em quem tem mesmo picos de 15 a 40 bpm; 89,3% a 99,3% dos dias com febre; e todos os dias com 1 h 30 a 60 bpm acima. Por causa das "mesmas horas", às 10h de um dia comum o aviso aparece em 8,0% a 20,7% das vezes, e não em 17,3% a 35,3%.
- **A sentinela olha 60 dias, não 42:** um alarme depende das noites mais raras. Com 42 ela achava 74% a 77% das doenças fortes do teste; com 60, 79% a 81%.
- **O que os outros dizem que fazem.** Páginas de ajuda lidas em 24/12/2026: a [Oura](https://support.ouraring.com/hc/en-us/articles/360025588793-Resting-Heart-Rate) compara o pulso em repouso com a média de cerca de 2 meses, o [Google](https://support.google.com/fitbit/answer/14236917) faz a faixa com até 30 dias e a [Apple](https://support.apple.com/en-us/120142) pede 7 noites para começar. Nenhuma das três páginas fala em separar folga de dia de trabalho.

## O que foi medido em simulação

Noites inventadas, sem nada para achar. A meta era ficar em silêncio em pelo menos 95% das vezes; os testes repetem essa conta.

- Sentinela, histórico inteiro, dois sinais com correlação de 0,7: avisa à toa em 3,4% a 4,8% dos históricos de 14 a 365 noites (4.000 simulações cada). Com correlação de 0,8 sobe para até 6,1%.
- Dia da mudança, três sinais: 0,3% a 2,3%, de 60 a 365 noites.

O silêncio tem preço, e a tela deve dizer isso:

- Sentinela com só repouso e VFC, três noites ruins: acha 80% quando o repouso sobe 9 bpm e a VFC cai 45%, mas só 11% com +6 bpm e −30%. Com respiração junto, melhora. `replay` aceita um `limit` menor para quem preferir mais avisos e mais alarme falso.
- Mudança de repouso em 120 noites: acha 98% das de 4 bpm, 85% das de 3 e 42% das de 2.
- Teste em mim com o sono variando 45 min por noite, 8 blocos de 2 + 2 noites (32 noites): acha 93% dos efeitos de 70 min e 32% dos de 30. Por isso "não sei" será comum.

## O que não dizer

- A constância vem de um [estudo com grupos](https://doi.org/10.1093/sleep/zsad253). Não prometa anos de vida.
- A sentinela não diz a causa: doença, álcool, calor e treino pesado se parecem.
- A assinatura mostra o que anda junto, não o que causou. Só o teste em mim, por ter sorteio, chega perto disso.

## Ainda não verificado

- Nenhuma dessas contas rodou nas noites reais. Quantas têm VFC e respiração aparece em `NightSentinel.Result.coverage`.
- A respiração vem dos pacotes de sono `0x0A` e `0x00` (tabela `sleep_motion`), também das noites antigas cujo arquivo ainda está guardado. A Band 10 com firmware 3.2.7 envia os dois, e eles vieram nas duas noites conferidas. Falta ver se vêm em todas.
