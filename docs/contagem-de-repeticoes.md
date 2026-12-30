# A contagem de repetições no pulso

Na página de uma série, o Traxk da pulseira conta as repetições pelo movimento do braço. A conta é uma proposta: nada é anotado sem o toque em **Fechar série**, e com pouca certeza vale o número da última vez.

Ninguém viu isto numa Band 10 ainda. Os números desta página vêm de gravações públicas de gente treinando, contadas com o mesmo código que vai para o pulso. [tools/reps](../tools/reps/README.md) diz quais são e refaz a medida.

## O que foi pesado

| Caminho | Por que sim ou não |
| --- | --- |
| O movimento bruto dos esportes 810 e 812 (8/53) | **Não.** Só existe dentro de um treino fantasma, que soma calorias que ninguém gastou ([spec-wrist-remote-motion.md](protocol/spec-wrist-remote-motion.md)). Um miniapp lê o mesmo sensor sem treino nenhum |
| Mandar o movimento ao celular e contar lá | **Não.** São 50 leituras por segundo pelo Bluetooth, o celular costuma ficar no armário, e o movimento do braço sairia da pulseira |
| Uma rede treinada para reconhecer cada exercício | **Não.** O app já sabe qual é o exercício, porque a pessoa o escolheu, e a lista dela tem exercícios que gravação nenhuma tem |
| Contar os picos da força | **Não.** Mesmo sabendo onde cada série começa e acaba, o melhor de 120 ajustes dá o número exato em 42 de cada 100 séries no antebraço e em 48 no relógio. O que foi escolhido descobre o começo e o fim sozinho e dá em 64 e 83. Sem saber onde a série começa, contar picos acerta 8 de cada 100 na academia, contra 61 |
| Seguir o movimento que se repete, seja ele qual for | **Sim** |

## Como funciona

1. **Abrir o exercício.** A pulseira passa a ouvir o acelerômetro, com a tela acesa.
2. **Fazer a série.** Depois de três ou quatro repetições aparece um número grande, que conta sozinho e fica verde ao chegar às da última vez.
3. **Parar.** A pulseira vibra uma vez e volta aos botões, com a conta no lugar das repetições.
4. **Conferir e fechar.** Os botões corrigem o número. Só **Fechar série** anota.

A chave **Contar repetições no pulso** fica na página do Traxk do celular e na busca de Controle.

## Como ele conta

O código é `bandapp/traxk/src/common/reps.js`. Ninguém diz a ele que exercício é, nem quando a série começa.

1. As leituras viram dez por segundo, cada uma a média de um décimo de segundo.
2. A cada décimo ele pergunta: o braço está fazendo o que fez há uma volta? Pergunta isso para toda duração de volta, de 0,7 a 6,4 segundos, e aceita que ela encurte ou alongue no caminho.
3. Quando uma resposta se mantém boa, o movimento vira um anel: os lugares por onde o pulso passa numa volta. Daí em diante cada leitura anda pelo anel, fica no mesmo lugar ou pula um. Uma volta é uma repetição.
4. O anel é reaprendido a cada quatro voltas, e a série é percorrida de novo desde o começo com o que se aprendeu.
5. Só vira conta se o movimento se destacar bem do que muda entre uma volta e outra. O que se parece com uma caminhada precisa se destacar mais.
6. A série acaba quando o pulso para de dar voltas: 2,5 segundos, ou 1,2 volta nos movimentos lentos. Uma pausa curta, ou de até 30 segundos na mesma posição, não separa uma série em duas.

## Quanto acerta

As 47 pessoas da primeira linha foram sorteadas antes da primeira tentativa de contar, e a medida nelas foi feita uma vez só. Em porcentagem; entre parênteses, até onde o número iria com outras pessoas, 95 vezes em 100.

| Séries que não serviram para ajustar nada | Contou algo | Exato | No máximo 1 de diferença |
| --- | --- | --- | --- |
| 439 séries de 47 pessoas (804 gravações, um braço de cada vez), sensor no antebraço | 94,3 | **63,6** (58,5 a 68,2) | **81,6** (76,6 a 85,9) |
| 497 séries de 21 treinos, relógio no pulso direito | 97,4 | **76,5** (70,2 a 81,7) | **94,0** (91,3 a 96,6) |

- **A segunda linha prova menos que a primeira.** O pulso esquerdo dos mesmos treinos serviu para ajustar, e lá quase toda série tem dez repetições.
- **Quando erra por mais, conta a menos.** Das 102 gravações da primeira linha com diferença de 2 ou mais, 88% ficaram abaixo.
- **Precisa de umas quatro repetições.** Em todas as gravações, das 16 com uma a três repetições só 3 deram conta. Das 124 com quatro ou cinco, todas deram, e 114 com o número exato.
- **O começo e o fim da série** saem perto do que anotou quem assistia: no valor do meio, 0,3 e 0,5 segundo antes, nas séries com no máximo 1 de diferença.

Por exercício, na primeira linha. São poucas gravações de cada um: servem para saber onde desconfiar, e não como medida.

| | Gravações | Contou algo | Exato | No máximo 1 |
| --- | --- | --- | --- | --- |
| Puxada com elástico | 22 | 59 | 5 | 41 |
| Paralela (mergulho) | 34 | 76 | 35 | 53 |
| Supino no rack | 24 | 100 | 29 | 54 |
| Desenvolvimento no rack | 36 | 92 | 53 | 64 |
| Flexão | 21 | 90 | 71 | 71 |
| Remada com halteres depois do levantamento terra | 21 | 100 | 81 | 95 |
| Elevação lateral | 37 | 100 | 97 | 97 |
| Tríceps acima da cabeça | 32 | 100 | 81 | 100 |

O que não é série também pode virar conta: 0,5 de cada 100 trechos entre um exercício e outro, 7 caminhadas, 43 corridas na esteira, 64 alongamentos em movimento e todo remo. Por isso a pulseira só ouve com a página de uma série aberta, e do fim do descanso, 20 segundos antes, em diante.

## Quando a conta vira a proposta

A regra está em `logic.js` (`proposal`). O número da última vez também é um bom palpite, e só perde quando a conta sabe mais:

- **Uma repetição a mais ou a menos que a última vez** só vale se o contador fechou a última volta certinho. Sem isso, o erro costuma ser dele. A página mostra o número da última vez e escreve embaixo “o pulso contou 9”.
- **Longe demais**, com menos de 0,4 ou mais de 2,5 vezes o número esperado, foi outro movimento que se repetiu, e nada é dito.
- **Um exercício que o pulso errou duas vezes seguidas** deixa de receber proposta até ele acertar de novo. Contar a metade ou o dobro vale por dois erros: é um braço de cada vez, ou dois movimentos por repetição, e vai se repetir.

Nas 56 séries da prova que tinham uma antes do mesmo exercício, a proposta saiu exata em 57 de cada 100, contra 36 de repetir o número anterior. Nas 140 da academia, que serviram para ajustar a regra, os toques para corrigir caíram de 2,6 para 1,3 por série.

A conta não aprende com a série anterior. Procurar na nova o movimento já visto piorou o resultado.

## Por que cada número

Medido nas gravações que serviram para ajustar. Cada célula traz o exato de cada 100 no antebraço, no relógio e na academia e, depois do ponto e vírgula, quantas caminhadas em 100 viraram série. Como está: **64,2 · 82,7 · 61,5; 11,2**.

| Em `reps.js` | Vale | Com menos | Com mais |
| --- | --- | --- | --- |
| `PRICE`: quanto duas voltas têm de se parecer | 0,55 | 0,45: 65,1 · 83,3 · 61,5; 13,6, e o dobro de contas à toa entre os exercícios | 0,65: 59,2 · 78,9 · 49,7; 6,1 |
| `PRICE`: o quanto isso sobe nas voltas longas | 0,02 | 0: 64,1 · 83,1 · 61,5; 14,0 | 0,04: 62,7 · 81,9 · 54,7; 8,4 |
| `CHANGE`: o preço de uma volta mudar de duração | 0,04 | 0,02: 64,3 · 82,5 · 61,5; 11,2 | 0,08: 64,1 · 82,5 · 61,5; 10,7 |
| `BEGIN`: para começar a seguir | 8 | 6: 64,1 · 82,7 · 60,9; 10,7 | 10: 63,8 · 81,9 · 60,2; 9,8 |
| `ENOUGH`: para ser uma série | 10 | 8: 64,5 · 82,7 · 62,1; 13,1 | 14: 63,6 · 82,7 · 60,2; 8,9 |
| `STAY`: o preço de ficar no lugar | 0,15 | 0: 63,4 · 82,5 · 60,9; 11,2 | 0,3: 64,1 · 82,5 · 57,8; 10,3 |
| `SKIP`: o de pular um lugar | 0,5 | 0,25: 63,6 · 82,9 · 58,4; 11,7 | 1: 63,0 · 81,9 · 59,6; 9,3 |
| `WORTH`: o que vale uma leitura perto do anel | 3 | 2: 55,9 · 77,1 · 56,5; 18,2 | 4: 65,6 · 82,1 · 56,5; 9,3 |
| `WORST`: o máximo que uma longe dele custa | 12 | 8: 64,0 · 82,1 · 60,2; 11,2 | 18: 64,1 · 82,9 · 60,2; 10,7 |
| `SOFT`: a folga em volta do anel | 0,12 | 0,06: 58,0 · 78,7 · 60,2; 19,2 | 0,2: 65,4 · 80,9 · 50,9; 7,5 |
| `RELEARN`: voltas até reaprender | 4 | 3: 63,7 · 83,1 · 60,2; 13,1 | 6: 62,2 · 81,1 · 61,5; 11,2 |
| `PART`: a parte da volta que mostra que ele não parou | 0,35 | 0,2: 64,0 · 82,5 · 60,2; 10,7 | 0,5: 62,9 · 82,7 · 62,1; 10,7 |
| `ALMOST`: o que falta à última volta para ela contar | 0,33 | 0,2: 61,0 · 77,7 · 63,4; 11,2 | 0,45: 66,2 · 80,9 · 52,8; 11,2 |

Nenhum valor ganha dos outros nos três lugares e na caminhada ao mesmo tempo. Numa caminhada, a primeira metade da volta se parece com a segunda: há um passo em cada uma. Um movimento assim precisa se destacar 50% mais. Isso baixa de 22 para 11 as caminhadas em 100 que viram série, e custa menos de 1 série em 100. Subir a exigência de todos os movimentos em um terço levaria a 7 caminhadas, mas deixaria de contar 2 ou 3 séries em 100.

O ritmo das leituras também pesa. Jogando fora parte delas nas mesmas gravações, o número sai exato, no antebraço e no relógio, em 64 e 83 de cada 100 com 50 leituras por segundo, em 62 e 81 com 25, e em 59 e 71 com 17. Por isso o miniapp pede o ritmo `game`, de umas 50, e só aceita `ui`, de umas 17, se a pulseira negar o primeiro.

## Regras

- **Nada é anotado sozinho.** Nem a conta certa, nem a série que ficou aberta.
- **O descanso conta da última repetição**, na pulseira e no celular, quando a conta parece ser da série. Sem ela, conta do toque que fecha a série.
- **O número posto à mão fica.** O que o pulso continuar contando aparece embaixo.
- **O que já foi mostrado não volta atrás** enquanto a série anda.
- **Um toque não cai no botão que acabou de aparecer.** Um toque até 0,4 segundo depois de a página mudar sozinha é ignorado, e os botões ficam 3,5 segundos depois de cada toque, mesmo com a série andando.
- **Sem leituras no meio da série, a conta dela é abandonada.** Ninguém sabe o que o braço fez enquanto isso. Vale o número da última vez.
- **A pulseira manda no próprio tempo.** O contador trabalha no máximo metade do tempo e 30 ms seguidos. Se ficar 15 segundos atrasado, desiste até o app ser aberto de novo.
- **Uma falha deixa rastro no registro do celular.** Para cada série que o pulso ouviu, a nota leva quantas leituras por segundo chegaram (`hz`) e, se parou de contar, por quê (`no`): faltaram leituras (`gap`), a pulseira ficou lenta (`slow`), parou de mandar (`mute`) ou ninguém mexeu por 2 minutos (`alone`). O registro diz só isso e a diferença entre a conta e o que foi confirmado, nunca o exercício, a carga ou as repetições.
- **O movimento do braço não sai da pulseira.** A nota da série leva a conta (`c`) e os segundos em que ela começou e acabou (`from`, `to`), e só quando ela parece ser mesmo da série ([as mensagens](../bandapp/README.md#traxks-messages)).

## O que pesa na pulseira

O motor JavaScript da pulseira é o QuickJS. Nele, num computador, o contador leva de 0,4 a 0,9 ms para cada segundo de movimento, e o pedaço mais longo, 0,6 ms. Se a pulseira for 40 vezes mais lenta, são de 2% a 4% do tempo dela, e 26 ms no pior pedaço. O gasto que se sente deve ser o da tela, acesa enquanto conta. Dois minutos depois da última repetição ou do último toque, a tela e o sensor descansam.

## O que só uma Band 10 de verdade prova

- O ritmo real das leituras (o registro do celular diz, série a série), e se elas continuam com a tela apagada ou com o pulso abaixado.
- Se quem pede o sensor logo depois de largá-lo é mesmo ignorado, como no emulador da Band 10. O miniapp pede de novo quando nada chega em 2 segundos.
- Se o número grande, de 76 px, aparece inteiro, e se a página toda aceita o toque.
- Quanta bateria gasta um treino inteiro.
- Quanto a conta acerta no pulso de quem usa.

O roteiro está em [handoff-codex.md](handoff-codex.md).

## O que fica para depois

- **“Quantas mais você faria?”** durante o descanso, para saber quanto faltou para a falha.
- **O ritmo de cada repetição.** O contador já sabe quanto dura cada volta, e a série que vai ficando lenta diz quanto cansou. Falta uma gravação com essa resposta para medir.
