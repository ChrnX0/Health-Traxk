# Motor de descobertas

Contas puras em `protocol/discovery`, sem tela e sem leitura do banco. A tela é **Histórico > Descobertas**. Cada função devolve o número, a margem (cerca de 95%) e quantas noites usou. Com pouca noite ela devolve nulo ou "não sei", em vez de um número fraco.

| O que responde | Função | Mínimo |
| --- | --- | --- |
| Constância: chance de estar no mesmo estado, dormindo ou acordado, 24 h depois | `SleepConstancy.of` | 7 pares de dias seguidos |
| Faixa pessoal de repouso, VFC, SpO₂, respiração ou sono | `PersonalRange.of` e `before` | 14 noites da mesma fonte |
| Sentinela: noites passadas em que teria avisado | `NightSentinel.replay` | 2 sinais, cada um com faixa pessoal |
| O dia em que o número mudou de patamar | `ChangeDay.find` | 42 noites |
| Noites parecidas e as etiquetas que elas têm | `NightSignature.of` | 20 noites com 3 sinais; 5 noites na etiqueta |
| Teste em mim: plano sorteado e resultado | `SelfTrial.plan` e `evaluate` | 6 blocos |

## Como alimentar

- Uma leitura por dia de acordar (`Reading.day` = dias desde 1970). Para sonecas e noites partidas, use `SleepDays` antes.
- Preencha `source` (pulseira ou importação). A faixa pessoal nunca mistura fontes e `ChangeDay` aponta a troca de fonte como suspeita. Atualizações de firmware entram por `markers`.
- Diário vazio é `tags = null` (desconhecido), não conjunto vazio (sem etiqueta).
- Guarde o plano sorteado inteiro, não só a semente.

## Como o app liga

- `DiscoveryHistory` (`:app`) lê o banco, o diário e o registro de firmware e monta o `NightHistory`; `DiscoveryReport.of` roda as contas do último ano. `ChangeDay` roda depois, porque é a mais demorada.
- VFC e respiração só existem de arquivos da pulseira. A respiração que versões antigas do app mediram e que não deu para medir de novo conta como outra fonte (`DiscoveryHistory.BAND_BEFORE`): nas duas noites conferidas, a conta antiga dava cerca de 1 por minuto a mais. Sono e SpO₂ levam a origem da noite; o repouso conta como importado quando nenhum arquivo da pulseira preencheu aquele dia.
- Uma versão de firmware vira suspeita no último dia em que respondeu, menos a mais nova. A atualização pode ter sido alguns dias depois.
- `DiscoveryStore` (`discoveries.json`, vai no backup) guarda só as respostas sobre os avisos e os testes. Apagar o diário de um período apaga também as respostas desse período.
- O resultado do teste só aparece no fim (`SelfTrial.isOver`): olhar antes faz sorte parecer efeito.

## O que foi medido em simulação

Noites inventadas, sem nada para achar. A meta era ficar em silêncio em pelo menos 95% das vezes; os testes repetem essa conta.

- Sentinela, histórico inteiro, dois sinais com correlação de 0,7: avisa à toa em 2,8% a 5,1% dos históricos de 40 a 365 noites (1.500 simulações cada). Com correlação de 0,8 sobe para até 7,2%.
- Dia da mudança, três sinais: 0,3% a 2,3%, de 60 a 365 noites.

O silêncio tem preço, e a tela deve dizer isso:

- Sentinela com só repouso e VFC, três noites ruins: acha 83% quando o repouso sobe 9 bpm e a VFC cai 45%, mas só 11% com +6 bpm e −30%. Com respiração junto, melhora. `replay` aceita um `limit` menor para quem preferir mais avisos e mais alarme falso.
- Mudança de repouso em 120 noites: acha 98% das de 4 bpm, 85% das de 3 e 42% das de 2.
- Teste em mim com o sono variando 45 min por noite, 8 blocos de 2 + 2 noites (32 noites): acha 93% dos efeitos de 70 min e 32% dos de 30. Por isso "não sei" será comum.

## O que não dizer

- A constância vem de um [estudo com grupos](https://doi.org/10.1093/sleep/zsad253). Não prometa anos de vida.
- A sentinela não diz a causa: doença, álcool, calor e treino pesado se parecem.
- A assinatura mostra o que anda junto, não o que causou. Só o teste em mim, por ter sorteio, chega perto disso.

## Ainda não verificado

- Nenhuma dessas contas rodou nas noites reais. Quantas têm VFC e respiração aparece em `NightSentinel.Result.coverage`.
- A respiração vem dos pacotes de sono `0x0A` e `0x00` (tabela `sleep_motion`), também das noites antigas cujo arquivo ainda está guardado. A Band 10 com firmware 3.2.7 envia os dois, e eles vieram nas duas noites conferidas. Falta ver se vêm em todas.
