# Abrir o app num Android de verdade

Os testes abrem o app inteiro dentro do Java, com um Android de imitação. Aqui é o APK que todos instalam, num emulador do Android 17: ele entra por cima da versão anterior, com dias inventados, e tudo o que se pode apertar em cada página é apertado uma vez. Depois uma página do histórico guardado é estragada de propósito, e o app tem de voltar sozinho, avisar em Hoje e ter de novo todos os minutos. No fim o relógio anda 26 horas, e o app faz o que tinha deixado para o dia seguinte. Se ele fecha sozinho, para de responder, não abre, perde noites ou minutos ou tem um trabalho em segundo plano que quebra, a conferência falha.

O GitHub faz isso em dois momentos (`.github/workflows/phone.yml`):

- **Em cada pull request**, por 150 segundos, com o APK daquela conferência por cima da versão publicada. O tempo é dividido entre as cinco abas. O emulador é preparado enquanto o APK é compilado, para a conferência não ficar mais longa.
- **Uma vez por dia, às 01:43**, por 25 minutos, com a versão mais nova por cima de uma de três dias antes. Quem a instala é o próprio app, pelo botão **Atualizar** dele: pergunta ao GitHub, baixa e entrega ao Android, que fecha a versão antiga e abre a nova. Em cada página o Android também fecha o app, como faz quando falta memória, e o app tem de voltar para ela no mesmo dia, na mesma altura e com o que estava aberto e escrito. Cada dia o celular está de um jeito (`LOOKS` no `walk.py`): como vem; com a letra e o tamanho da tela no máximo e em negrito; deitado e escuro, do começo ao fim; ou um tablet. `workflow_dispatch` escolhe um deles. Ao mesmo tempo, outra máquina faz isso com uma pulseira de mentira conectada, a partir da versão do dia anterior: se uma delas não souber mais se atualizar, isso aparece no dia seguinte.

O que ele viu fica 14 dias no artefato `phone`: `001.webp` em diante são as fotos das páginas, `changed-01-before.webp` e `changed-01-after.webp` mostram uma que não voltou como estava, `trees.txt` os textos e botões de cada uma, `pressed.txt` tudo o que foi apertado, `works.txt` como terminou cada trabalho em segundo plano e `log.txt` o registro do Android.

## No seu emulador

A imagem precisa permitir `adb root` (sem Google Play), e o programa só aceita um emulador, porque apaga os dados do app. Precisa de `ANDROID_HOME`; se o `adb` não estiver no caminho, diga onde ele está em `ADB`.

```bash
python3 tools/phone/walk.py emulator-5554 days antes.apk --days 120                       # instala a versão de antes e inventa os dias
python3 tools/phone/walk.py emulator-5554 walk depois.apk --seconds 1500 --kills --look largest --out /tmp/passeio
python3 tools/phone/walk.py emulator-5554 walk depois.apk --see 'Histórico > Sono · média por noite > Dia'   # só fotografa esta página
```

`git rev-list --first-parent -n 50 origin/main | tools/phone/published.sh antes.apk` baixa a versão publicada mais nova e, em `antes.tools`, as ferramentas daquele commit: os dias são inventados por elas, porque as de hoje podem preencher uma coluna que aquela versão ainda não tinha. No artefato `health-traxk-debug` de qualquer conferência, o APK certo é `published/app-published.apk`: o de `debug` não é o que as pessoas instalam.

## Com uma pulseira de mentira

`band.sh` põe a pulseira simulada dos testes (`SimulatedBand`) no Bluetooth que os emuladores daquele computador dividem. O celular a encontra pelo nome, "Xiaomi Smart Band 10 BB01", pareia e abre a conexão como faria com a de verdade. O app entra com a chave, lê, escreve e recebe arquivos por ali.

```bash
tools/phone/band.sh /tmp/pulseira                       # no Linux, com o emulador ligado; leva uns 5 minutos na primeira vez
python3 tools/phone/walk.py emulator-5554 band          # depois dos dias inventados: pareia e passa pela configuração do app
python3 tools/phone/walk.py emulator-5554 walk depois.apk --seconds 1500 --kills --band --out /tmp/passeio
```

Com `--band`, a pulseira grava dez horas de uso e uma noite enquanto o app está fechado, logo antes da atualização. No fim do passeio o app tem de estar conectado a ela e ter tudo isso guardado, os miniapps que ele mandou instalar têm de estar nela, e ela não pode ter recebido nada que não entenda nem que uma Band 10 não aceite (`BandSays`). O que faltar vem em `THE BAND: …`.

São três partes:

- `BandOutside.kt`, entre os testes do app, é a pulseira num programa à parte. Na porta 9545 ela recebe ordens, uma por linha: `state` diz se está conectada e o que ouviu; `counts 6543 234 71 9` muda os passos, as calorias, os batimentos e as horas em pé de agora; `minutes` e `night` gravam minutos e uma noite para o app buscar; `workout 1` e `finish` começam e terminam um treino no pulso.
- `radio.py` é o rádio dela, feito com o [Bumble](https://github.com/google/bumble). Na porta 9546 ele recebe `away`, que a leva para fora do alcance, e `back`.
- `Begin.java` é quem começa: pareia o celular, escolhe a pulseira na página do app e digita a chave.

Ela responde o que já se sabe da pulseira de verdade. O que ainda não se sabe continua só na lista de provas no pulso.

## Como ler o que ele diz

- `the app updated itself from 100283 to 100291. The newest one is 100291`: o app se atualizou pelo botão dele, e a versão nova abriu sozinha. As fotos são `offered.webp` e `updated.webp`. Isso só acontece quando as duas versões foram publicadas e a de antes tem esse botão: na conferência de um pull request, quem instala é o `adb`. `THE APP DID NOT UPDATE ITSELF` faz a passagem falhar no fim, e `stopped.webp` mostra onde parou; o passeio segue com a versão nova posta pelo `adb`.
- `PAGE 12 Saúde <- Hoje > Saúde`: a página 12, e o caminho até ela.
- `CLOSED …`: o app fechou depois do último toque do caminho. O motivo vem no fim, depois de `THE APP CLOSED`, com os arquivos e linhas do código se ele receber o mapa daquele APK (`--mapping mapping.txt`): fica no artefato `mapping` da conferência, e em `mapping.txt.gz` na release do commit.
- `KEPT … | 24 of 26 texts | not: …`: o Android fechou o app naquela página e ele voltou nela, com 24 dos 26 textos que estavam à vista. `CHANGED` diz que voltou com menos da metade: em outro dia ou sem o que estava aberto. O que veio no lugar está depois de `but:`. `MOVED … | by -817` diz que voltou com os textos, mas em outra altura: 817 pontos mais para cima. Menos de um vigésimo da tela não conta. Antes de dizer uma coisa ou outra, o passeio espera até 20 s: o que a página lê da pulseira só vem depois que o app se conecta de novo, e `after 9.4 s` é quanto levou. Também espera isso antes de fechar o app, se a página diz que está no meio de algo, como "Instalando…". Os dois fazem a passagem diária falhar, e as fotos de antes e de depois mostram o que houve.
- `NOT KEPT … | is …`: o app voltou em outra página, ou sem o que foi escrito num campo. Também faz a passagem diária falhar, menos no que é de propósito. Isso está no `walk.py`: em `FORGETS`, o botão que abre a janela que não volta; em `SECRETS`, a página cujo campo guarda um segredo. Com um menu aberto o Android não fecha o app: o menu some sempre, e só a página de baixo volta.
- `OUTSIDE …`: o toque abriu outro app. Ele volta sozinho.
- `NOT found again`: o botão que levava a uma página mudou de nome ou sumiu depois de outros toques.
- `a damaged page: 79771 minutes before, 79771 after, 6 s`: os minutos guardados antes e depois de uma página deles ser estragada, e quanto o app levou para avisar em Hoje que trouxe o histórico de volta. As linhas de baixo são do registro do app, e `damaged.png` é a foto do aviso.
- `a full phone: 6 files written within 3 s of having room again: …`: depois do passeio, o celular é lotado até o último byte que um app pode usar, o app é aberto de novo, três escolhas são mudadas e o passeio segue, mais curto. As três (`CHOICES`) são guardadas cada uma de um jeito: um treino planejado, °F e a economia de bateria. O app não pode fechar, precisa dizer em Hoje que falta espaço (a foto é `full.png`) e, com espaço de novo, escrever o que mudou enquanto isso: são esses os arquivos. Os das três escolhas têm de ter mudado, nessa hora ou antes: quando o app ou o Android joga algo fora, um arquivo pequeno pode caber ali antes que o lugar seja tomado. A linha `found room all the same` diz quais couberam. Esse passeio não aperta "Desfazer" nem mexe de novo numa delas: voltaria ao que já está no disco, e não haveria o que escrever. `NOT PRESSED` quer dizer que um dos nomes no caminho até uma delas mudou no app: mude também em `CHOICES`. As páginas desse segundo passeio não têm foto, porque não há onde guardá-las.
- `works on a full phone: 4 asked for, 0 begun, 31 lines of the log say that there was no room; 5 s later 4 of 4 are planned: …`: antes desse passeio, com o app aberto, o celular é lotado e o Android chama tudo o que o app tinha deixado para depois. O WorkManager não consegue anotar nada nessa hora. O app não pode fechar e, com espaço de novo, precisa ter tudo agendado sem ser aberto do zero: os nomes são os dos trabalhos. Se nenhuma linha do registro diz que faltou espaço, esse passo não provou nada.
- `the next day, …: 3 works asked for, 2 begun`: já no dia seguinte, quantos trabalhos o app tinha deixado para depois e quantos rodaram. As linhas de baixo dizem como cada um terminou.

O nome de uma página é o que o leitor de tela diz quando ela abre. O de uma janela é o título dela, ou as primeiras palavras, vistos quando ela abriu: ao rolar, o título sai da tela. Se uma mensagem está por cima, o passeio espera ela sair. Um número, uma data ou um valor não a tornam outra: `kind()` em `Walk.java` tira isso do nome.

## O que ele não vê

- Nada do que precisa da balança ou do medidor de pressão. Sem a pulseira de mentira, quase todos os ajustes da aba Controle ficam desligados.
- Botões que apagam, esquecem, restauram ou desemparelham são pulados, porque deixariam as páginas seguintes sem o que mostrar. Os campos de texto ficam vazios, menos o primeiro de cada página antes de o Android fechar o app.
- Se o que aparece está certo ou bonito: para isso existem os testes e `tools/tour`.
- Um celular da Samsung.

## Quando só o APK publicado erra

Ele leva só o código que o R8 vê alguém usar. Uma classe chamada pelo nome fica de fora, e o app fecha com `ClassNotFoundException`, `NoSuchMethodException` ou `InstantiationException` ao chegar nela. Para ter certeza, passe de novo com o `debug/app-debug.apk` do mesmo artefato, que leva tudo: se ele não fecha, falta uma regra em `app/src/published/keepRules/`.
