# Medir a velocidade com anos de dados

Para quando uma mudança precisa deixar o app mais rápido, ou não pode mexer em nenhum número.

## Os dados

São inventados, e terminam no dia em que foram feitos: faça de novo em outro dia.

```bash
tools/tour/tour.sh tools/tour/screens.txt /tmp/anos                            # grava um banco vazio em /tmp/anos/health.db
python3 tools/tour/seed.py /tmp/anos/health.db 365 1                           # 1 ano, com o batimento de cada minuto e a rota de cada segundo (1095 e 1825 para 3 e 5 anos)
python3 tools/tour/seed_extra.py /tmp/anos/health.db 365                       # movimento e respiração de todas as noites
python3 tools/speed/raw_days.py /tmp/anos/health.db                            # os arquivos da pulseira, tantos e tão grandes quanto os de verdade
python3 tools/speed/mess.py /tmp/anos/health.db /tmp/anos/desigual.db 1        # os mesmos dias com buracos, viagens, duas pulseiras e dados importados
```

O que não está no banco, `FullYears` completa na cópia que o medidor usa: as séries de todos os treinos, o diário de cada manhã, um humor por dia e um sintoma por semana, as noites do CPAP, peso e pressão, o uso da pulseira e 60 noites gravadas.

## No computador

`SpeedMeter` abre o app de verdade no Robolectric, com uma cópia do banco:

```bash
tools/speed/speed.sh figures /tmp/anos/desigual.db /tmp/antes.txt              # tudo o que as telas mostram, uma linha cada
tools/speed/speed.sh pages /tmp/anos/health.db /tmp/paginas.txt 'TODAY|Sleep'  # o que cada página custa; sem o último argumento, todas
tools/speed/speed.sh sync /tmp/anos/health.db /tmp/sincronizar.txt             # o que custa a sincronização de cada hora
```

- **`figures`** prova que uma mudança não mexeu em nenhum número: rode na `main` e no seu ramo e compare com `diff`. Use também o banco desigual, porque é nele que os erros aparecem, e outra vez com `SPEED_ZONE=America/New_York`. `SPEED_SHOW='^night 2026-12-01'` escreve por extenso as linhas que diferem.
- **`pages`** diz de cada página quanto ela pede ao banco (`ops`: duas por consulta), o processador e a memória de quem lê, e o tempo da linha principal: ao abrir (`opens`), em um minuto sem nada de novo (`rests`, que deve dar perto de zero) e quando chega um dado novo (`changes`). `scrolls` é o pior quadro ao rolar até o fim, na primeira passada e na terceira. São todas as páginas do app. Uma `Route` nova que não pede nada ele abre sozinho; uma que pede, como o dia ou o treino, o faz parar até ele saber com o quê abrir. Levam uns 3 minutos e meio com 5 anos.
- **`sync`** faz quatro sincronizações com o app fechado. `writes` é quantas vezes o celular espera o disco.

As consultas são exatas e servem de meta para um teste (`LongPeriodsTest`, `LongListsTest`). Os tempos são os do computador: valem para comparar duas versões, medidas com a máquina parada, e não dizem quanto leva no celular.

## No emulador

`emulator.py` instala cada versão várias vezes, uma de cada vez e em ordem alternada, e mede a instalação, a primeira abertura, as seguintes, a rolagem de quatro abas, para baixo e para cima, e a memória. De cada abertura ele diz quando veio o primeiro quadro, quando o dia estava na página (o `Fully drawn` do Android, que só as versões a partir de 28/12/2026 anotam), quando o app sossegou e quanto processador usou até ali. O primeiro APK deve ser o mais antigo: os dois partem dos dados que ele deixa depois de terminar o que faz uma vez só com dados novos, o que leva uns minutos. Compare APKs `published`: o Android nunca compila um app depurável.

```bash
python3 tools/speed/emulator.py emulator-5554 /tmp/anos/health.db antes.apk depois.apk
```

Ele apaga os dados do app a cada volta, e por isso só aceita um emulador. A imagem precisa permitir `adb root` (sem Google Play). Se o `adb` não estiver no caminho, diga onde ele está em `ADB`. Meio segundo num quadro ao trocar de aba é da placa de vídeo do emulador, não do app, e a tela dele tem 60 Hz.

`memory.py`, com os mesmos argumentos, diz para onde vai a memória de cada versão: a conta do próprio Android (código, objetos, memória nativa, tela) e de qual classe são os objetos que a última tem a mais que a primeira. Leva uns 15 minutos com dois APKs.

## O que já foi medido e ficou como está (25/12/2026)

Com 1, 3 e 5 anos de dados. Só vale a pena voltar a isto se mudar o que está escrito aqui:

- **Sincronização de cada hora:** de 40 a 110 ms de processador, com 1 ano ou com 5. **Serviço conectado e parado:** 25 ms por minuto.
- **Conexão Saúde:** 35 a 48 ms depois de uma sincronização; o histórico de 3 anos, 9,5 s, uma vez. O de 5 anos com um ponto de rota por segundo são 238 MB em 650 pedidos, o maior de 1,2 MB, e o limitador do Android 17 aceita tudo com o app aberto: o teto de 35 MB a cada 15 minutos só vale em segundo plano.
- **Diário, humor e outros arquivos JSON:** até 4 ms e 3 MB por leitura, com 5 anos. O que é pedido em muitos lugares é lido uma vez só, e de novo quando muda (`JsonFile.kept`): antes, abrir uma métrica lia o diário 12 vezes, e rolar a tela Hoje lia o humor na linha principal.
- **Registro de força:** 12 ms por leitura e 22 ms por gravação, com 5 anos de quatro treinos por semana. Por isso a leitura fica fora da linha principal (`rememberStrengthLog`), e a anotação só vai para o arquivo quando a digitação para.
- **Aba Treinos:** lê a rota de cada treino uma vez, na primeira abertura, para achar os melhores trechos: 2,4 s com 5 anos, dizendo na tela quantos faltam.
- **Cópia de segurança:** 39 MB em 3 s com 1 ano, 200 MB em 14 s com 5.
- **Apagar todas as noites de 5 anos:** 3,5 s.
- **Acertos de uma vez só**, depois de atualizar de uma versão antiga: não foram acelerados.
- **Deixados de lado:** WAL, juntar as gravações da sincronização numa só, índices por `end_ts` e totais do dia guardados: complicam o banco e o ganho não aparece.

## Abrir já com o dia (28/12/2026)

O mesmo APK, com e sem ler o dia antes da primeira tela, no Android 17 do GitHub: medianas de 15 aberturas de cada jeito, uma de cada vez e alternadas, com 1 ano de dados.

| | antes | agora |
|---|---|---|
| Primeira tela | 1,09 s | 1,59 s |
| O dia na página | 1,93 s | 1,59 s |
| O app sossegado | 2,14 s | 1,71 s |
| Processador até ali | 1,77 s | 1,53 s |

O primeiro quadro espera o dia por até 0,3 s, e enquanto isso o Android segue mostrando o desenho de abertura dele. Antes, o app aparecia com "Lendo seu dia…" e montava a página duas vezes: vem daí o processador a menos. Também foi medido ler antes sem segurar o quadro, e o dia vinha só 4% mais cedo. A placa de vídeo do emulador é imitada pelo processador, e no celular os tempos são outros.

## O que o R8 mudou (25/12/2026)

A versão 100235 inteira e a mesma só com o código que alguém usa, no Android 17 do GitHub, medianas de três voltas com 1 ano de dados:

| | inteira | enxuta |
|---|---|---|
| APK | 54,7 MB | 13,8 MB |
| Instalar | 6,3 s | 3,1 s |
| Primeira abertura, até a tela parar de mudar | 6,0 s | 3,3 s |
| Aberturas seguintes, até o primeiro quadro | 1,70 s | 1,68 s |
| Memória logo depois de abrir | 117 MB | 69 MB |
| Memória depois de usar | 125 MB | 76 MB |
| Memória um minuto depois de sair | 121 MB | 71 MB |

A rolagem não mudou: um em cada cinco quadros de Hoje e do Histórico, e um em cada dois de Treinos, passa de 8,3 ms nas duas.
