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

Ficam de fora a hora habitual de dormir (`SleepTiming`, o meio de 14 dias), porque a conta da faixa não serve para horas do relógio. O que se conta por dia tem conta própria, com os mesmos 42 dias e sem os mesmos dias marcados (`PersonalRange.ordinaryDays`): os passos até cada hora (`DayPace`, a metade do meio dos dias), o pulso de cada hora na fita (`DayRibbon.normal`) e as horas em pé (`StandingCalc.usual`, o valor do meio).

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
- **E saem da necessidade de sono e do jet lag social (`List<…>.ordinary`).** Medido em 600 pessoas inventadas por caso, com o acontecimento inteiro ou em parte nos últimos 28 dias. O jet lag erra mais de 30 minutos em 4,2% das vezes quando nada aconteceu. Com férias de 10, 14 ou 21 dias na conta, em 10,0%, 19,8% e 36,5%; sem elas, em 8,3%, 7,3% e 8,1%. Com uma troca de turno do mesmo tamanho, em 26,3%, 22,3% e 26,0%; sem ela, no mesmo que sem as férias. A necessidade erra mais de 15 minutos em 8,0% e 27,7% das vezes depois de 14 ou 21 dias doente; sem esses dias, em 0,3%. O preço: com 21 dias seguidos marcados, em 29,8% das vezes sobram noites de menos para o jet lag, e a tela diz quantas há. O sono em atraso conta todos os dias, porque o que faltou nos marcados faltou de verdade.
- **O que "Dias lado a lado" diz de um dia (`RibbonField.Column.apart`).** Contar as horas de cor clara não serve: em qualquer dia comum um sexto delas fica de cada lado, e a tela dizia "bem acima" ou "bem abaixo do seu normal" em 99,5% a 100% dos dias comuns inventados. Agora diz isso só do dia cuja cor média sai da faixa dos 42 dias anteriores, nas mesmas horas, ou que teve uma hora ou mais tão longe do normal quanto **Hoje** exige para avisar. Medido em 5 tipos de pessoa inventada, 150 de cada: 9,8% e 11,5% dos dias comuns, ou 40,5% a 50,9% em quem tem mesmo picos de 15 a 40 bpm; 89,3% a 99,3% dos dias com febre; e todos os dias com 1 h 30 a 60 bpm acima. Por causa das "mesmas horas", às 10h de um dia comum o aviso aparece em 8,0% a 20,7% das vezes, e não em 17,3% a 35,3%.
- **A sentinela olha 60 dias, não 42:** um alarme depende das noites mais raras. Com 42 ela achava 74% a 77% das doenças fortes do teste; com 60, 79% a 81%.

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
