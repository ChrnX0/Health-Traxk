# A rede que procura sinais de pausas na respiração

O cartão **Sinais de pausas na respiração** (**Sono → Leituras da noite**) usa uma rede neural pequena para achar, nos batimentos da noite, o vaivém que uma pausa na respiração deixa. Estes programas fazem os pesos dela, o arquivo `pauses.bin` do `:protocol`, e medem o quanto ela acerta. Cada passo da conta, os dois testes e o que a tela pode dizer estão em [spec-hrv-vo2-load.md](../../docs/protocol/spec-hrv-vo2-load.md) §8.4.

## Os dados

São as 994 noites de treino do [PhysioNet/CinC Challenge 2018](https://physionet.org/content/challenge-2018/1.0.0/), gravadas num laboratório do sono, em que técnicos anotaram cada pausa. A licença é a [ODC-By 1.0](https://opendatacommons.org/licenses/by/1-0/), que pede só o crédito: ele está no [NOTICE](../../NOTICE), vai dentro do APK e aparece em **Como é calculado**, no cartão. Nenhuma gravação entra no projeto.

As 140 noites de `kept-apart.txt` foram sorteadas antes de tudo e nunca entram no treino.

## Fazer de novo

Precisa de Python com numpy, scipy, requests e torch (o torch, só para treinar).

```bash
cd tools/pauses
python recordings.py /tmp/noites                                      # lê uns 140 GB (uma hora a 40 MB por segundo) e guarda 190 MB: a hora de cada batimento, as fases do sono e as pausas
python train.py /tmp/noites /tmp/pauses.bin                           # 6 minutos em 4 núcleos
python judge.py /tmp/pauses.bin /tmp/noites --apart                   # as 140 noites que ficaram de fora
python judge.py /tmp/pauses.bin /tmp/gente --healthy /tmp/saudaveis   # gente nova; em --healthy, pessoas saudáveis, em quem ninguém anotou pausas
```

`judge.py` trata cada noite como o app: do adormecer ao último despertar, com os batimentos exatos, depois com 10 ms de erro e 2% deles perdidos, e por fim com 20 ms e 5%. Para gente nova, faça uma pasta como a de `recordings.py`: um `nights.json`, com as fases e as pausas de cada noite, em segundos, e um `beats/<nome>.npy` por noite, com a hora de cada batimento.

## O que deve sair

Refeito com estes programas em 28/12/2026: quatro noites baixadas de novo saíram iguais às primeiras, o treino deu os mesmos pesos, byte a byte (sha256 `d44a5f12c90b5123325d8ed42f4ec9fdd84a0890de8b1a77032e231d5d91c57b`), e `judge.py` repetiu os dois testes. Em cada casa: batimentos exatos, erro de 10 ms e erro de 20 ms. Valem os dois últimos, que são os de um sensor de pulso. Em negrito, o que falhou.

| | Limite | Primeiro teste: 140 pessoas, sinal desde 20 pausas por hora | As mesmas noites, sinal desde 30 | Segundo teste: 134 pessoas novas, sinal desde 30 |
|---|---|---|---|---|
| **A1** noites em que os dez minutos com 3 pausas ou mais saem mais altos que os sem nenhuma | 0,90 ou mais | 0,978 · 0,989 · 1,000 | 0,978 · 0,989 · 1,000 | 0,938 · 0,926 · 0,914 |
| **A2** o quanto um se distingue do outro, na noite do meio (AUC) | 0,85 ou mais | 0,920 · 0,920 · 0,918 | 0,920 · 0,920 · 0,918 | 0,864 · 0,871 · 0,871 |
| **B** o quanto a parte do sono com sinais separa quem tem 30 pausas por hora ou mais de quem tem menos de 5 (AUC) | 0,85 ou mais | 0,948 · 0,941 · 0,935 | 0,944 · 0,945 · 0,943 | 0,857 · 0,873 · 0,859 |
| **C** entre as metades de uma noite, com 20 pausas por hora ou mais de diferença, a certa tem mais sinais | 0,80 ou mais | 0,900 · 0,922 · 0,944 | 0,956 · 0,933 · 0,933 | **0,775 · 0,750 · 0,775** |
| **D1** pessoas com menos de 5 pausas por hora e sinais em mais de um quarto do sono | 0,10 ou menos | 0,067 · **0,111** · 0,089 | 0,022 · 0,022 · 0,022 | 0 · 0 · 0 |
| **D2** trechos sem pausa que têm o sinal | 0,12 ou menos | 0,114 · 0,117 · 0,107 | 0,059 · 0,058 · 0,048 | 0,032 · 0,031 · 0,031 |
| **E** trechos com o sinal que têm pausa, em quem tem 15 por hora ou mais | 0,75 ou mais | 0,891 · 0,890 · 0,895 | 0,929 · 0,930 · 0,935 | 0,908 · 0,924 · 0,904 |

Cada medida decide uma coisa. A1, A2, D1, D2 e E dizem se a faixa vai para a tela. C diz se dá para comparar uma noite com outra, e falhou: por isso o app não compara. B só é contada, porque o app nunca compara pessoas.

Os mesmos bytes só saem com a mesma versão do torch, 4 fios e o mesmo tipo de processador: aqui, Python 3.14.11, torch 2.15.0 e numpy 2.5.5 para treinar, e Python 3.13.18, numpy 2.5.3 e scipy 1.18.1 para o resto, em x86-64. Em outra máquina os pesos saem parecidos, mas são outros, e precisam de um teste próprio.

## Antes de trocar os pesos ou mudar um passo da conta

1. Escreva antes de olhar os limites (`LIMITS`, em `judge.py`) e o que acontece se cada um falhar.
2. Escolha só com as noites do treino. As 140 de `kept-apart.txt` e as 134 pessoas do segundo teste já foram vistas: servem para conferir que nada mudou, não para escolher.
3. Teste uma vez só, em gente que ninguém olhou ainda.
4. Mude nos dois lugares: os passos estão em `pauses.py` e no app (`NightPauses.kt` e `PauseNetwork.kt`). `NightPausesTest.kt` guarda o que a conta em Python deu em noites inventadas, e pesos novos pedem números novos ali.

## As pessoas do segundo teste

Os programas que leram estes dois conjuntos não estão aqui, porque cada um tem um formato só dele. Foi assim:

- **[ISRUC-Sleep](https://sleeptight.isr.uc.pt/?page_id=48)**, da Universidade de Coimbra: 109 pessoas, uma gravação de cada. O ECG é o canal `X2` ou `25`, a 200 Hz. As fases e as pausas (OA, CA, MA, OH, CH e MH) são as da tabela do primeiro especialista (`_1.xlsx`), que só diz em que meio minuto cada pausa está: ela foi posta no meio dele. Entraram os grupos I e III, menos I_48, em que a tabela e as fases não combinam, e a gravação II_5_2 no lugar de I_55, que é a mesma. O resto do grupo II são outras noites de pessoas do grupo I.
- **[DOD-H](https://doi.org/10.5281/zenodo.15900394)**: 25 adultos saudáveis, sob a licença MIT. O ECG é `signals/emg/ECG`, levado a 200 Hz, e as fases, `hypnogram`, de meio em meio minuto.
