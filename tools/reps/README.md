# O contador de repetições do pulso

No Traxk da pulseira, o acelerômetro conta as repetições de cada série. Estes programas medem o quanto a conta acerta, em gravações públicas de gente treinando, com o mesmo código que vai para o pulso: `bandapp/traxk/src/common/reps.js`, que conta, e `logic.js`, que decide que número propor. Como eles funcionam e por que cada número é aquele está em [contagem-de-repeticoes.md](../../docs/contagem-de-repeticoes.md).

## Os dados

| Gravações | Onde fica o sensor | Quem | Séries | Licença |
|---|---|---|---|---|
| [RecoFit](https://github.com/microsoft/Exercise-Recognition-from-Wearable-Sensors), da Microsoft Research | uma faixa em cada antebraço | 94 pessoas | 993, em 1.810 gravações de um braço, e 5.950 trechos sem nada para contar | [CDLA-Permissive-2.0](https://cdla.dev/permissive-2-0/) |
| [MM-Fit](https://mmfit.github.io/) | um relógio em cada pulso | 21 treinos | 497, em 994 gravações de um braço | nenhuma declarada |
| [Gym Workout IMU](https://www.kaggle.com/datasets/shakthisairam123/gym-workout-imu-dataset) | um Apple Watch no pulso esquerdo | não diz | 161 | MIT |

Nenhuma gravação inteira entra no projeto. Doze trechos do RecoFit, oito séries e quatro sem nada para contar, são os testes de `people.test.mjs`. O crédito está no [NOTICE](../../NOTICE), e a licença, em [recofit-CDLA-Permissive-2.0.txt](../../docs/licenses/recofit-CDLA-Permissive-2.0.txt). Do MM-Fit não entra nem um trecho, porque ele não diz o que permite.

As 47 pessoas de `kept-apart.txt`, metade das 94, foram sorteadas antes da primeira tentativa de contar. Tudo foi escolhido nas outras 47, no pulso esquerdo do MM-Fit e nas séries do Gym Workout IMU.

## Fazer de novo

Precisa de Python com numpy e scipy e do Node 22. Do RecoFit, basta o arquivo `exercise_data.50.0000_multionly.mat` (1,6 GB, sha256 `d14a8fa3a6ddb6740ff09f7aa4a3039d3ee5524513a8d4b65ac66e00d14ab509`).

```bash
cd tools/reps
python recordings.py recofit exercise_data.50.0000_multionly.mat /tmp/recofit   # 14 segundos e 2 GB de memória
python recordings.py mmfit mm-fit /tmp/mmfit                                    # a pasta do zip, aberta
python recordings.py gym archive.zip /tmp/gym                                   # o zip do Kaggle, fechado
node --no-warnings measure.mjs /tmp/recofit                                     # 5 segundos em 4 núcleos
node --no-warnings measure.mjs /tmp/recofit --each                              # também exercício por exercício
```

`recordings.py` corta cada série com até um minuto do que veio antes e 12 segundos do que veio depois. `measure.mjs` conta como no pulso: ninguém diz que exercício é nem quando ele começa.

## O que deve sair

Refeito com estes programas em 29/12/2026, em porcentagem das gravações. Entre parênteses, até onde o número iria, 95 vezes em 100, com outras pessoas sorteadas entre as mesmas.

| Séries | Gravações | Contou algo | Número exato | No máximo 1 de diferença | No máximo 2 |
|---|---|---|---|---|---|
| **RecoFit, as 47 pessoas que ficaram de fora** | 804 | 94,3 (92,0 a 96,2) | **63,6** (58,5 a 68,2) | **81,6** (76,6 a 85,9) | 86,4 (82,5 a 89,9) |
| RecoFit, as outras 47 | 1.006 | 95,5 (93,7 a 97,3) | 64,2 (59,0 a 69,1) | 84,7 (80,3 a 88,6) | 89,5 (86,2 a 92,6) |
| **MM-Fit, pulso direito** | 497 | 97,4 (95,2 a 99,2) | **76,5** (70,2 a 81,7) | **94,0** (91,3 a 96,6) | 96,2 (93,8 a 98,2) |
| MM-Fit, pulso esquerdo | 497 | 96,8 (94,3 a 98,8) | 82,7 (77,6 a 87,0) | 95,0 (91,8 a 97,4) | 96,6 (94,0 a 98,6) |
| Gym Workout IMU | 161 | 95,0 | 61,5 | 78,9 | 86,3 |

Só as duas linhas em negrito são de gravações que não serviram para escolher nada. A primeira é a prova de verdade. A do pulso direito é menos: são os mesmos treinos do esquerdo, no outro braço.

Quando o contador se diz certo do número, ele acerta mais:

| | Certo: quantas, número exato, no máximo 1 | Sem certeza: quantas, número exato, no máximo 1 |
|---|---|---|
| RecoFit, as 47 que ficaram de fora | 474 · 79,1 · 90,5 | 284 · 47,9 · 79,9 |
| RecoFit, as outras 47 | 608 · 77,5 · 90,3 | 353 · 49,6 · 85,8 |
| MM-Fit, os dois pulsos | 615 · 89,8 · 98,4 | 350 · 68,3 · 95,4 |
| Gym Workout IMU | 67 · 68,7 · 85,1 | 86 · 61,6 · 81,4 |

O que não é série, em trechos de até um minuto do RecoFit, e em quantos de cada 100 saiu uma conta:

| | As 47 que ficaram de fora | As outras 47 |
|---|---|---|
| Entre um exercício e outro: conversar, andar pela sala, ajustar o peso | 0,5 de 1.637 | 0,7 de 1.913 |
| Descansar, prancha, prancha de lado, barco | 0 de 146 | 0 de 192 |
| Alongar parado | 1,3 de 232 | 1,1 de 277 |
| Agachar parado, com as costas na parede | 6,1 de 66 | 4,8 de 42 |
| Caminhar | 7,3 de 178 | 11,2 de 214 |
| Alongar repetindo o movimento | 0 de 48 | 17,6 de 34 |
| Pular corda | 31,9 de 69 | 18,0 de 50 |
| Correr na esteira | 43,3 de 120 | 41,7 de 120 |
| Alongar em movimento | 64,4 de 104 | 58,5 de 94 |
| Elíptico | 89,4 de 94 | 96,6 de 118 |
| Remo | 100 de 94 | 100 de 108 |

O número que a página propõe ao fim da série, comparado com o de repetir sempre o da última vez:

| Séries com uma antes, do mesmo exercício | Exato | No máximo 1 | Toques para corrigir | Repetindo o da última vez |
|---|---|---|---|---|
| RecoFit, as 47 que ficaram de fora: 56 | 57,1 | 69,6 | 2,48 | 35,7 · 58,9 · 3,34 |
| RecoFit, as outras 47: 102 | 63,7 | 80,4 | 1,95 | 45,1 · 52,9 · 3,37 |
| MM-Fit: 664 | 88,9 | 97,1 | 0,17 | 88,0 · 96,4 · 0,20 |
| Gym Workout IMU: 140 | 61,4 | 77,1 | 1,34 | 36,4 · 45,7 · 2,64 |

No MM-Fit quase toda série tem dez repetições, e por isso repetir o número anterior já dá certo.

## Antes de mudar um número do contador

1. Escolha sem olhar as 47 pessoas de `kept-apart.txt`. Elas já foram vistas uma vez, em 29/12/2026: servem para conferir que nada mudou, e não para escolher.
2. Uma mudança que só simplifica o código tem que dar a mesma saída, letra por letra, nas três pastas, com `--each`.
3. Uma que muda a conta precisa de gente que ninguém olhou ainda, medida uma vez só. Os números dela vão para esta página, para [contagem-de-repeticoes.md](../../docs/contagem-de-repeticoes.md) e para os textos `traxk_count_how_right` e `traxk_count_how_wrong` do app.
