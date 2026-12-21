# Estudo do app original e da ROM da Xiaomi Smart Band 10

Estudo **somente de leitura**, feito em 21/12/2026. Não gravou nada em nenhuma
pulseira e não traz binários nem código da Xiaomi/Bestechnic (repositório
público). Cada afirmação vem etiquetada: **[verifiquei]** = rodei uma ferramenta,
**[li em]** = fonte pública com link, **[não verifiquei]** = inferência ou pendência.

O objetivo, definido pelo projeto: (1) o que o software original permite e o app
ainda não aproveita, e (2) o que uma custom ROM exigiria. A ROM fica para depois;
isto só levanta o terreno. É um **esboço**: o passo seguinte do REA (abrir os
*bytes* do Mi Fitness) depende do Dell — ver §6.

**[verifiquei com o Paulo]** Firmware da pulseira dele: **3.2.7** (bate com os
testes públicos 3.2.x do atc1441).

---

## 1. O REA neste ambiente

**[verifiquei]** Baixei e li o pacote `rea-agents@7.2.0` (o que o item 2 do Paulo
aponta: <https://github.com/morluto/rea>). O REA é um servidor MCP que **dirige
desmontadores locais** (Ghidra, IDA, Hopper, jadx, radare2, Frida) e devolve
evidências com endereço/offset. O comando `npx rea-agents setup --client
claude_desktop` configura o **Claude Desktop do Dell**, não este contêiner.

**[verifiquei]** Este contêiner da nuvem **não tem** as ferramentas que o REA
dirige: faltam `jadx`, `apktool`, `ghidra`, `binwalk`, `radare2`, `frida` (o
levantamento de ferramentas achou 13 de 66, nenhuma de Android nem de firmware).
Tenho `objdump`, `readelf`, `gdb`, `javap`, Node 22 e JDK 21, e nada mais.

**Consequência:** a análise profunda dos *bytes* reais — abrir a APK do Mi Fitness
no jadx, carregar `vela_ap.bin` no Ghidra — tem que rodar no **Dell** (que, pela
memória do projeto, já tem jadx/apktool/radare2/GhidraMCP). Este estudo foi feito
pelo lado aberto: protocolo, repositório do Health-Traxk e a engenharia reversa já
pública do atc1441.

---

## 2. A Band 10 por dentro

**[li em]** atc1441, *MiBand10-BES2700iMP-BEST1503-Hacking*
(<https://github.com/atc1441/MiBand10-BES2700iMP-BEST1503-Hacking>) e Hackaday
(<https://hackaday.com/2026/06/21/hacking-the-mi-band-10-smart-band-and-its-bestechnic-soc/>):

- **SoC:** BES2700iMP, nome interno Bestechnic **BEST1503**. ARM Cortex-M33,
  **1,4 MB** de SRAM, **4 MB** de flash. A Band 9 usa o mesmo SoC.
- **Firmware de fábrica:** imagem **Vela/NuttX** da Xiaomi. O pacote OTA é um ZIP
  assinado (JAR) com `vela_bl2.bin` (bootloader), `vela_ap.bin` (processador de
  aplicação), `vela_resource.bin` (recursos/i18n), `vela_ota.bin` e `ota.sh`.
- **Tela:** AMOLED Raydium RM690B0/C0 (~212×520), via Quad-SPI por hardware.
- **Toque:** Hynitron CST92xx em I²C.
- Não existe SDK público do BEST1503; o atc1441 montou um a partir do SDK vazado
  do BEST1306 (fones TWS) + engenharia reversa do firmware de fábrica, e portou
  DOOM só para provar que roda. Tudo testado na Band 10 padrão (esperado valer
  para a 9).

---

## 3. O que o software original permite × o que o Health-Traxk já usa

O protocolo da Band 10 é o **Xiaomi protobuf** (mesmo que o Gadgetbridge
implementa). **[li em]** lista de recursos do protocolo:
<https://gadgetbridge.org/basics/topics/xiaomi-protobuf/> e a ficha da Band 10
(“mostly supported”): <https://gadgetbridge.org/gadgets/wearables/xiaomi/>.

**[verifiquei]** O módulo `:protocol` do Health-Traxk já cobre autenticação
(HKDF + AES-CCM), sincronização de atividade, treinos, sono com estágios, clima,
música, alarmes, tarefas, relógios mundiais, calendário/contatos, câmera remota,
SOS, mostradores/apps, ícones, ciclo menstrual e os command types 1, 2, 4, 10,
12, 17, 18, 20, 21, 22. É bastante — o grosso do uso diário.

### O que o protocolo permite e o app aparentemente **ainda não** expõe

**[não verifiquei]** por leitura total do código — cruzei a lista do Gadgetbridge
com os nomes dos módulos do repo. Confira no código antes de implementar:

| Área | O protocolo permite (Gadgetbridge) | Situação provável no app |
| --- | --- | --- |
| Ajustes do sensor | Modo de uso (pulso/pêndulo/colar); metas (passos, calorias, tempo em pé/ativo) e aviso de meta; configurações de FC (detecção de sono, qualidade/ritmo respiratório, intervalo, alertas alto/baixo, ritmo irregular); modo de SpO₂ (dia todo × sono) e alerta; estresse + lembrete de relaxar; lembrete de ficar em pé com período DND; agenda de "modo sono"; levantar-para-acordar; tela ligada em notificação; itens do mostrador; senha da pulseira | O app **lê/deriva** esses dados, mas **escrever** essas configurações de volta na pulseira parece não estar implementado. Maior lacuna de paridade com o Mi Fitness. |
| Pontuação de vitalidade (PAI) e ajustes dela | Sim | Checar se é sincronizado/escrito |
| Carga de treino, VO₂máx, energia corporal | Sim (sync) | O app tem `FitnessFatigue`/`Readiness` **derivados**; o valor **reportado pela pulseira** pode não ser lido |
| DND sync, enviar alarmes do telefone para a pulseira | Sim | Provavelmente não |
| Widgets (layout de widgets na tela) | Sim | Está no roadmap (080), ainda não entregue |

### Limites do próprio software original (não são culpa do app)

- **[li em]** FC em tempo real para apps de terceiros **não é suportada nem pelo
  app oficial** (Gadgetbridge: *"3rd party realtime heart rate access is not
  supported, even with the vendor app"*). Ou seja, integrar a Band como sensor ao
  vivo no OpenTracks/Strava não dá pela via oficial.
- **[li em]** Pressão arterial e frequência respiratória no sono: o próprio
  Gadgetbridge lista como *missing* — o dado ou não é exposto, ou o layout ainda
  não foi decifrado.
- **[li em]** Pareamento exige o **token Xiaomi** obtido uma vez pelo Mi Fitness
  (o app já faz isso).

---

## 4. ACHADO CRÍTICO para o roadmap: os miniapps `.rpk`

**[verifiquei]** No repo (`bandapp/README.md`), os miniapps Navigate e QR falam
com o app por `@system.interconnect`, que **na rede é o tipo 20** — o serviço
`THIRDPARTY_APP` do protocolo Xiaomi. A instalação deles depende desse serviço
responder na pulseira.

**[li em]** atc1441, issue #3
(<https://github.com/atc1441/MiBand10-BES2700iMP-BEST1503-Hacking/issues/3>),
análise detalhada na **Band 10 Pro, firmware global 3.201.016**: o runtime de
quick-app (QuickJS, `install_quickapp`) **existe** na imagem, mas **o serviço
`THIRDPARTY_APP` (tipo 20) nunca responde** no firmware global — quatro clientes,
inclusive o próprio Mi Fitness, recebem timeout (erro -6). No firmware **chinês**
(CN) o serviço existe (266 strings `quickapp` contra 4 no global). E o CN **não
pode** ser gravado por cima do global (falha determinística aos 54%).

**Implicação direta:** se a Band 10 **padrão global** se comportar como a Pro
global — o que é plausível, mesmo SoC e mesma linha de firmware —, os miniapps
`omb-nav.rpk` e `omb-qr.rpk` **podem simplesmente não instalar** pela via
Bluetooth, por decisão do firmware, não por bug do app.

**[verifiquei — passada REA no Dell, §7]** Num log do Mi Fitness da própria
pulseira do Paulo (modelo `miwear.watch.o66gl`, firmware **3.2.7**), o app oficial
pediu a lista de apps (tipo **20/0**) e a pulseira **respondeu 9 de 9 vezes**.
Ou seja, a Band 10 **padrão** no 3.2.7 **tem o serviço de apps** — diferente do
global da Pro (issue #3), que fica mudo. Isso é a favor dos nossos miniapps.

**[verifiquei em hardware — 21/12]** Melhor que isso: na tela "Mostradores e apps"
do Health-Traxk, com a pulseira do Paulo conectada, a seção "Apps da pulseira" já
lista o **Navigate** e o **QR codes** (os nossos miniapps). No código, essa seção
só mostra apps que estão **na pulseira** (via `OurAppRow`). Logo, os miniapps
`.rpk` **instalam e persistem** na Band 10 padrão no 3.2.7 — a pendência
"Instalação dos miniapps" está **confirmada na pulseira real**, não só pela
resposta 20/0.

---

## 5. Custom ROM **sem abrir a pulseira**: existe caminho?

Restrição do Paulo: **não abrir a caixa** (perde a resistência à água). Isso
elimina UART/test pads — que é justamente como o atc1441 gravou. Então a pergunta
real é: **dá para trocar o firmware só por Bluetooth / pelo fluxo de atualização
oficial?**

**Resposta honesta: hoje não há caminho sem-abrir comprovado, e o risco é
brickar de vez.** O que se sabe (**[li em]** atc1441 README + issue #3):

- **A única brecha teórica é a atualização oficial (OTA por Bluetooth).** O pacote
  OTA é um ZIP assinado com a **chave de teste do AOSP** (metade privada é
  pública) e o **AVB cobre só `vela_ota.bin`** — `vela_ap.bin`, `vela_resource.bin`
  e `vela_bl2.bin` **não** são cobertos. Logo, em tese, uma `vela_ap.bin`
  modificada, reempacotada no formato OTA oficial e enviada pelo transporte de
  atualização, **passaria na verificação** sem abrir nada.
- **Mas ninguém demonstrou isso.** O atc1441 gravou por UART; a passada por
  OTA/Bluetooth de uma imagem modificada é questão em aberto. E a barreira não é
  assinar: é **escrever o firmware** (reconstruir/alterar o `vela_ap.bin`, ex.: o
  dispatcher `THIRDPARTY_APP` — RE pesado de ARM).
- **Recuperação é o nó.** Sem UART, uma gravação interrompida ou uma imagem ruim
  = **brick permanente**, sem rota de volta. Com UART o atc1441 sempre recuperou;
  sem abrir, não há segunda chance.
- **Cross-flash do firmware CN não resolve** e falha determinística aos 54%.

**Conclusão para o projeto:** sem abrir a pulseira, **não recomendo** nenhuma
tentativa de custom ROM hoje — a única via (OTA modificado) é não comprovada e, se
der errado, mata a pulseira sem recuperação. É um tema de pesquisa (reempacotar um
`vela_ota.bin` e provar que o transporte OTA aceita, numa pulseira descartável),
não de produto. Bate com o `docs/compatibilidade.md`: o app **não** grava firmware.
O ganho real de curto prazo está todo no §3 (espremer o que a pulseira já aceita
por Bluetooth) e no §4 (os miniapps).

---

## 6. Próximos passos

Dependem do **Dell** (REA + ferramentas) ou da **pulseira**:

- **[precisa do Dell]** Rodar o REA de verdade: jadx na APK do Mi Fitness para
  confirmar quais command types/campos o app oficial usa na Band 10 do Paulo, e
  Ghidra em `vela_ap.bin` da unidade dele para checar se o serviço tipo 20
  responde (contagem de strings `quickapp`/`thirdparty`, como o atc1441 fez).
- **[precisa da pulseira]** Testar a instalação de um `.rpk` e registrar firmware,
  variante e se o tipo 20 responde (§4).
- **[só código]** Avaliar escrever de volta os ajustes do sensor (§3) — a maior
  lacuna de paridade com o Mi Fitness.
- **[registrar]** Firmware da unidade do Paulo: **3.2.7** (registrado).

### Runbook do REA no Dell (alvo principal: Mi Fitness)

Como este contêiner não roda o REA (§1), a passada profunda é no Dell, pelo Claude
Desktop com REA já configurado. Alvo e perguntas, em ordem de valor:

> O Paulo apagou o Mi Fitness do celular dele (os dois juntos derrubavam a
> conexão). Não precisamos da conta nem do app instalado nele: o alvo do REA é o
> **arquivo APK** daquela versão e a **imagem de firmware 3.2.7**, analisados à
> parte.

1. **APK do Mi Fitness** (uma cópia da versão/região certa). No REA/jadx, extrair:
   - os arquivos **`.proto`** do protocolo Xiaomi (ou as classes protobuf geradas)
     — é o dicionário de tudo que a pulseira aceita;
   - a **tabela de dispatch dos command types** (quais tipos o app envia/recebe) e
     os **subtipos** de cada serviço — para completar a §3 campo a campo;
   - o significado dos bits do **capability word** (a §3 do nosso
     `BandCapabilities.kt` só nomeia 3 bits; o Mi Fitness tem o mapa completo);
   - como o app faz **autenticação/derivação de chave** (conferir contra o nosso
     HKDF+AES-CCM) e como escreve os **ajustes do sensor** (§3 — maior lacuna).
2. **Firmware 3.2.7 da unidade** (se der para capturar o OTA pelos logs, como o
   atc1441 fez): no Ghidra, contar strings `quickapp`/`rpk`/`thirdparty` em
   `vela_ap.bin` para confirmar se o **tipo 20 responde** nesta versão (§4).
3. **Gadgetbridge** (de onde o `:protocol` deriva a referência aberta): fonte em
   <https://codeberg.org/Freeyourgadget/Gadgetbridge> — cruzar a implementação
   Xiaomi dela com a nossa para achar campos que já estão decifrados e o app não usa.

O produto final é um **mapa "a pulseira aceita X / o app já faz Y / falta Z"**,
que vira a lista de pendências do roadmap.

---

## 7. Resultados da passada do REA no Dell (21/12)

> Atualização: a APK **foi obtida depois** (o Paulo instalou o Mi Fitness no
> ambiente Android do Dell) e **analisada a fundo** — ver **§8**. Esta §7 ficou
> sendo o que o log já tinha dado antes disso.

A leitura profunda planejada (jadx/Ghidra sobre a APK e a imagem) não aconteceu
nesta primeira passada: **a APK do Mi Fitness e a imagem do firmware 3.2.7 não
estavam no Dell** naquele momento. No lugar,
a sessão leu um **log exportado do Mi Fitness** da própria pulseira do Paulo (do
espelho do S25+) — leitura só, sem copiar chave nem dados de saúde para as notas.
Logo, ficaram **sem fazer**: contagem de strings do `vela_ap.bin`, os `.proto`, o
mapa completo dos bits de capacidade e a derivação de chave do app oficial.

O que o log mostrou (**[verifiquei]** = visto no log; **[Gadgetbridge]** = consta
no código deles, sem prova na pulseira do Paulo):

- **[verifiquei]** A pulseira (3.2.7) respondeu ao pedido de lista de apps (20/0);
  tem o serviço de apps (§4).
- **[verifiquei em hardware]** Os nossos miniapps **Navigate e QR codes já estão
  instalados** na Band 10 do Paulo (aparecem em "Apps da pulseira", que só lista o
  que está na pulseira). Instalação de `.rpk` confirmada no 3.2.7. O teste de
  instalação deixou de ser pendência.
- **[verifiquei em hardware — ponta a ponta]** O Paulo enviou um código pelo
  "QR codes" do app e ele **abriu na tela da pulseira**. O miniapp não só instala,
  **funciona** no 3.2.7.
- **[verifiquei]** No login, o app oficial declara capacidades `0x58056e2`; o nosso
  declara `0xe0`. A pulseira pode liberar funções conforme esse valor **(hipótese;
  não mexer sem saber o que cada bit faz)**. Capability V2 = `0x80`, que não lemos.
- **Lacunas confirmadas** (a pulseira aceita, o app ainda não usa):
  - 8/43 escrever quais metas exibir (hoje só mandamos valores em 8/0); ler em 8/42 [Gadgetbridge].
  - 8/8 enviar o sono calculado para a tela da pulseira.
  - 2/79 estado do aparelho (carregando/no pulso/dormindo) [Gadgetbridge].
  - 2/14 ajustes diversos (não perturbe, modo de uso) — só ouvimos 2/42.
  - Responder notificações além de SMS; mapear o formato.
  - Campos [Gadgetbridge] ausentes no nosso: 7/7 acender tela em notificação, 2/23 não
    perturbe, 2/51–53 widgets, 2/58/2/61 criar/remover vibração, 8/35–36 vitalidade,
    8/49 treino do celular, 8/53 aceler./giro, 10/9 unidade do clima, 21/5 contatos.
- **Correção à §3:** escrever ajustes do sensor **não** era a maior lacuna — o código
  **já grava** metas, FC, SpO₂, estresse, lembrete de ficar em pé e modo sono
  **[verifiquei no nosso código]**. Faltam campos pontuais (FC 10 ritmo irregular;
  SpO₂ 1 dia-todo e 3 intervalo; em-pé 4/6/7 não perturbe). O log não mostrou o app
  oficial gravando esses ajustes, então o **formato** não foi conferido contra ele.

Notas detalhadas (tamanhos, campos, tipos de comando vistos) ficaram em
`C:\Users\rockx\re-scratch\rea-findings.md` no Dell — fora do repositório.

## 8. Análise do APK do Mi Fitness 3.60.0i (Dell, 21/12)

APK instalado pelo Paulo no ambiente Android do Dell e puxado por adb; análise
estática com jadx/REA, **só leitura do código** (não tocou a pulseira, não mexeu
no repositório). Os nomes originais dos campos foram apagados na ofuscação, então
tudo recebe nome neutro por posição (ex.: `health.38`). O app atende muitos
modelos — um comando existir nele **não prova** que a Band 10 aceite.

**[verifiquei]** Reconstruídas **691 mensagens / 2.444 campos** (número, tipo,
enums; 80 campos com tipo desconhecido). No pacote raiz, o campo da carga é sempre
`tipo + 2` (tipo 8 → campo 10; 20 → 22; 23 → 25).

**Autenticação — igual à nossa [verifiquei].** HKDF-SHA256 com "miwear-auth",
mesma divisão de chaves e HMACs, AES-CCM (tag de 4 bytes) e AES-CTR nos comandos.
Única diferença: o `1/26` aceita um texto opcional que entra no HMAC da pulseira
quando presente. (Nosso HKDF+AES-CCM está certo.)

**Capability word [verifiquei, nomes do próprio código].** O app reenvia a palavra
sem refazer login via `1/31` (`account.37 {1: capacidades}`).
- Já declaramos: `0x20` licença WeChat, `0x40` casa inteligente, `0x80` grade de aulas.
- O oficial declara e nós não: `0x2` notificação de chamada, `0x200` NFC, `0x400`
  proxy de rede, `0x1000` plano de treino, `0x4000` AFlash, `0x800000` tela
  secundária do treino, `0x1000000` captura de tela, `0x4000000` carteira Google.
- A pulseira também declara bits com nome; no LOG da Band 10 faltam SOS, grade de
  aulas e navegação por trilha.

**Comandos (~360 pares tipo/subtipo).** Alguns antes sem sentido, agora
identificados [verifiquei]: `2/80` pedir log/arquivos; `2/92` rede do celular
(0 sem rede, 1 outra, 2 Wi-Fi); `2/108` pedir captura de tela; `5/10` ler NFC;
`8/51` atividade do dia; `8/52` lista de esportes; `8/97`/`8/98` carga de treino e
perfil; tipo `23` ligação com o celular (tela, modo jogo, apps de terceiros,
resumo diário — subtipos **inferidos** pelo nome da classe).

**Escrita de ajustes (formato) [verifiquei, salvo onde digo inferi]:**
- **Metas exibidas:** `8/42` lê, `8/43` grava `health.38 {1: atuais, 2: suportadas}`,
  cada item `{1: enum}`. Enum: 1 passos, 2 calorias, 3 intensidade, 4 ficar em pé
  (o sentido do 4 foi **inferido**). O oficial sempre grava 3 na terceira posição.
- **Ajustes gerais:** `2/14` lê (`system.34 {1: valor}`: 1 notificação, 2 Não
  Perturbe, 4 modo de uso; ser máscara foi **inferido**); `2/15` grava `system.35`:
  campo 1 notificação (acender tela / só com tela bloqueada / só usando a pulseira /
  gesto do pulso; 1 liga, 2 desliga), campo 2 Não Perturbe `{1: sincronizar com o
  celular}`, campo 3 modo de uso (enum 0–3; sentido de cada valor não extraído).
- **Sono:** `8/41` envia à pulseira fuso, duração, deitar/acordar, nota, eficiência,
  respiração e o "animal do sono".

**Limites:** subtipos calculados em runtime ou que só chegam como resposta podem
faltar; o descompilador parou em 14 de 17.584 classes (4 de 12 arquivos não
descompilados, nenhum citando o pacote do protocolo). Notas completas no Dell:
`C:\Users\rockx\re-scratch\mifitness\notas\` (`esquema-protocolo.txt`, `comandos.tsv`).

## 9. Lista priorizada do que falta no app

Da maior relação valor/risco para a menor. A implementação vai para outra tarefa.

1. **Sondar (só leitura, risco zero) na Band 10 real:** `8/42` (metas exibidas) e
   `2/14` (ajustes gerais). Confirma o formato contra o hardware do Paulo.
2. **Se responderem, gravar:** `8/43` (quais metas a pulseira mostra) e `2/15`
   (acender tela em notificação, sincronizar Não Perturbe, modo de uso). É a maior
   lacuna de paridade com o Mi Fitness que já temos o formato.
3. **Estado e sono:** `2/79` estado do aparelho (carregando/no pulso/dormindo) e
   `8/41` enviar o sono calculado para a tela.
4. **Respostas de notificação** além de SMS (mapear o formato).
5. **Bits de capacidade:** ligar um bit novo **só junto com a função** que ele
   libera. Começar por `0x1000000` + `2/108` (captura de tela da pulseira).
6. **Lacunas já conhecidas (Gadgetbridge):** widgets (`2/51–53`), vitalidade
   (`8/35–36`), criar/remover vibração (`2/58`/`2/61`), unidade do clima (`10/9`),
   adicionar contatos (`21/5`), `7/7` acender tela em notificação.

Nada disso mexe em firmware: é tudo dentro do que a pulseira já aceita por Bluetooth.

### Fontes

- atc1441, MiBand10 SDK + issue #3 — <https://github.com/atc1441/MiBand10-BES2700iMP-BEST1503-Hacking>
- Hackaday — <https://hackaday.com/2026/06/21/hacking-the-mi-band-10-smart-band-and-its-bestechnic-soc/>
- Gadgetbridge, Xiaomi protobuf — <https://gadgetbridge.org/basics/topics/xiaomi-protobuf/>
- Gadgetbridge, Xiaomi (Band 10) — <https://gadgetbridge.org/gadgets/wearables/xiaomi/>
- REA — <https://github.com/morluto/rea>
