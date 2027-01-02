# Caça a erros — rodada 1 (`antigravity/caca-1`)

- **Ramo:** `antigravity/caca-1` (a partir de `origin/main` no commit `277684dc`)
- **Referência:** família de erros corrigida no PR #374 (registros sobrepostos de sono de outros apps no Health Connect somados sem deduplicação, gerando uma noite de 24h37)
- **Escopo pesquisado:** passos, distância, calorias, treinos, frequência cardíaca, oxigênio (SpO₂), peso e pressão
- **Resultado:** **5 erros provados** com testes que falham em `:protocol` e **10 suspeitas** separadas (sem teste falhando executado)
- **Alterações no app:** nenhuma — apenas os 5 arquivos de teste em `protocol/src/test/` e este relatório

> **Nota de ambiente:** neste ambiente Linux, `:protocol:test --offline` compila e executa normalmente. Já `:app:testDebugUnitTest` ficou bloqueado por limite de taxa (`HTTP 429 Too Many Requests`) na Maven Central para dependências não cacheadas nesta VM (`com.google.guava:guava:32.0.1-android`, `org.robolectric:robolectric:4.18.1`, `org.junit.vintage:junit-vintage-engine:6.1.3`, `junit:junit:4.13.2`, `kotlinx-coroutines-test:1.9.0`, `androidx.health.connect:connect-testing:1.0.0-alpha04`). Por isso, nenhum achado exclusivo da camada `:app` foi marcado como provado: todos ficaram estritamente na seção **Suspeitas**. Os 3 testes de `:app` criados inicialmente antes do bloqueio foram removidos para não enviar testes sem execução comprovada.

---

## Provados (5 erros)

Todos os testes abaixo foram executados individualmente com `./gradlew --offline :protocol:test --tests "<classe>.<método>"`, e cada um terminou com `tests="1" skipped="0" failures="1" errors="0"` e `EXIT=1` no `AssertionFailedError` esperado. Apenas dados sintéticos foram usados.

### Erro 1 — `SourceComparison.counted` soma registros sobrepostos/repetidos da mesma fonte

- **Domínio / padrão:** passos, distância e sono — registros sobrepostos ou repetidos contados duas vezes
- **O que o usuário veria:** na comparação entre a pulseira e outro app do Health Connect, se o outro app tiver gravado duas cópias (ou intervalos sobrepostos) no mesmo horário, o app mostra o dobro de passos/distância (por exemplo, `6000` em vez de `3000`, com diferença de `+100.0%`) e, no caso de sono (`Measure.SLEEP`), até mais de 60 minutos dentro de uma única hora.
- **Arquivo e linha:**
  - `protocol/src/main/kotlin/club/touchtech/openmemeband/protocol/data/SourceComparison.kt:38-62` (`byHour()`, especialmente linha `57`)
  - Chamador em `:app`: `app/src/main/kotlin/club/touchtech/openmemeband/health/HealthConnectSources.kt:56, 72-80` (`Measure.STEPS` nas linhas `72-74` e `Measure.SLEEP` nas linhas `78-80`)
- **Causa:** `byHour()` percorre todos os itens `Counted` recebidos e acumula diretamente `hours[hour] = (hours[hour] ?: 0.0) + r.value * (next - at) / r.span.seconds`, sem deduplicar nem tratar sobreposição entre registros da mesma fonte.
- **Nome do teste:** `club.touchtech.openmemeband.protocol.data.CacaBugsSourceComparisonTest.erro1_sourceComparisonSomaRegistrosSobrepostosDaMesmaFonte`
- **Comando rodado:**
  ```bash
  ./gradlew --offline :protocol:test --rerun-tasks --tests "club.touchtech.openmemeband.protocol.data.CacaBugsSourceComparisonTest.erro1_sourceComparisonSomaRegistrosSobrepostosDaMesmaFonte"
  ```
- **Saída do teste (`TEST-club.touchtech.openmemeband.protocol.data.CacaBugsSourceComparisonTest.xml`, `tests="1" skipped="0" failures="1" errors="0"`):**
  ```text
  org.opentest4j.AssertionFailedError: SourceComparison.counted deveria deduplicar registros sobrepostos da mesma fonte, mas somou secondShared=6000.0 (differencePercent=100.0%) para duas copias de 3000 passos no mesmo intervalo 0..3600
  	at org.junit.jupiter.api.Assertions.fail(Assertions.java:142)
  	at kotlin.test.junit5.JUnit5Asserter.fail(JUnitSupport.kt:56)
  	at kotlin.test.AssertionsKt__AssertionsKt.fail(Assertions.kt:1343)
  	at kotlin.test.AssertionsKt.fail(Unknown Source)
  	at club.touchtech.openmemeband.protocol.data.CacaBugsSourceComparisonTest.erro1_sourceComparisonSomaRegistrosSobrepostosDaMesmaFonte(CacaBugsSourceComparisonTest.kt:17)
  ```

### Erro 2 — `HomePressure.alarming` dispara alerta de pressão muito alta para leituras impossíveis

- **Domínio / padrão:** pressão arterial — valor impossível aceito
- **O que o usuário veria:** uma leitura corrompida ou fisicamente impossível (como `300/10 mmHg` ou `190/200 mmHg`, com a diastólica acima da sistólica), que o próprio `HomePressure.leftOut()` descarta como `LeftOut.UNLIKELY`, ainda aciona `alarming = true`, podendo exibir alerta urgente de pressão muito alta ao usuário.
- **Arquivo e linha:**
  - `protocol/src/main/kotlin/club/touchtech/openmemeband/protocol/activity/HomePressure.kt:164` (`alarming`), em contraste com `leftOut()` (`98-108`) e `likely()` (`124`: `r.systolic in 70.0..250.0 && r.diastolic in 40.0..140.0 && r.systolic - r.diastolic in 20.0..100.0`)
  - Chamadores em `:app`/`:protocol`: `app/src/main/kotlin/club/touchtech/openmemeband/ui/pressure/PressureReadings.kt:63` e `protocol/src/main/kotlin/club/touchtech/openmemeband/protocol/overview/Overview.kt:109-110`
- **Causa:** `HomePressure.alarming(systolic, diastolic)` verifica apenas `systolic >= 180 || diastolic >= 110`, sem validar se a leitura é plausível pelos mesmos limites usados em `likely()` (linha `124`).
- **Nome do teste:** `club.touchtech.openmemeband.protocol.activity.CacaBugsHomePressureTest.erro2_homePressureAlarmingDisparaParaLeituraImpossivel`
- **Comando rodado:**
  ```bash
  ./gradlew --offline :protocol:test --tests "club.touchtech.openmemeband.protocol.activity.CacaBugsHomePressureTest.erro2_homePressureAlarmingDisparaParaLeituraImpossivel"
  ```
- **Saída do teste (`TEST-club.touchtech.openmemeband.protocol.activity.CacaBugsHomePressureTest.xml`, `tests="1" skipped="0" failures="1" errors="0"`):**
  ```text
  org.opentest4j.AssertionFailedError: HomePressure.alarming deveria rejeitar leituras impossiveis marcadas como UNLIKELY por leftOut(), mas retornou alarming(300/10)=true e alarming(190/200)=true
  	at org.junit.jupiter.api.Assertions.fail(Assertions.java:142)
  	at kotlin.test.junit5.JUnit5Asserter.fail(JUnitSupport.kt:56)
  	at kotlin.test.AssertionsKt__AssertionsKt.fail(Assertions.kt:1343)
  	at kotlin.test.AssertionsKt.fail(Unknown Source)
  	at club.touchtech.openmemeband.protocol.activity.CacaBugsHomePressureTest.erro2_homePressureAlarmingDisparaParaLeituraImpossivel(CacaBugsHomePressureTest.kt:22)
  ```

### Erro 3 — `ScaleTrend.odd` / `ScaleTrend.days` aceitam peso `0.0 kg`, descartam a pesagem real e geram tendência `0.0 kg`

- **Domínio / padrão:** peso — média/tendência que aceita valor impossível
- **O que o usuário veria:** se um app escrever duas pesagens corrompidas de `0.0 kg` no intervalo de 14 dias em volta de uma pesagem real de `80.0 kg`, a pesagem real é marcada como "de outra pessoa" (`odd = [1]`) e descartada, e a tendência exibida ao usuário vira `0.0 kg`.
- **Arquivo e linha:**
  - `protocol/src/main/kotlin/club/touchtech/openmemeband/protocol/activity/ScaleTrend.kt:100-126` (`odd()`, especialmente linhas `113-114`) e `134-147` (`days()`)
  - Referência de faixa válida no mesmo módulo: `protocol/src/main/kotlin/club/touchtech/openmemeband/protocol/activity/Weights.kt:35` (`Weights.RANGE = 20f..300f`)
  - Chamador em `:app`: `app/src/main/kotlin/club/touchtech/openmemeband/ui/weight/ScaleReadings.kt:60, 66`
- **Causa:** `ScaleTrend` não filtra valores impossíveis/fora de `Weights.RANGE` (nem valores `<= 0` ou não finitos). Em `away()` (linhas `113-114`), `middle` fica `0.0` para os dois registros zerados vizinhos à pesagem de `80.0 kg`, e `abs(80.0 - 0.0) / 0.0` resulta em `Double.POSITIVE_INFINITY > 0.05`, expulsando o registro real e mantendo os registros de `0.0 kg`.
- **Nome do teste:** `club.touchtech.openmemeband.protocol.activity.CacaBugsScaleTrendTest.erro3_scaleTrendDescartaPesagemRealEMantemPesoZeroImpossivel`
- **Comando rodado:**
  ```bash
  ./gradlew --offline :protocol:test --tests "club.touchtech.openmemeband.protocol.activity.CacaBugsScaleTrendTest.erro3_scaleTrendDescartaPesagemRealEMantemPesoZeroImpossivel"
  ```
- **Saída do teste (`TEST-club.touchtech.openmemeband.protocol.activity.CacaBugsScaleTrendTest.xml`, `tests="1" skipped="0" failures="1" errors="0"`):**
  ```text
  org.opentest4j.AssertionFailedError: ScaleTrend.odd/days deveria rejeitar pesagens impossiveis (0.0 kg, fora de Weights.RANGE=20.0..300.0), mas odd=[1] descartou a pesagem real de 80.0 kg e gerou tendencia=[(2026-12-14, 0.0), (2026-12-16, 0.0)]
  	at org.junit.jupiter.api.Assertions.fail(Assertions.java:142)
  	at kotlin.test.junit5.JUnit5Asserter.fail(JUnitSupport.kt:56)
  	at kotlin.test.AssertionsKt__AssertionsKt.fail(Assertions.kt:1343)
  	at kotlin.test.AssertionsKt.fail(Unknown Source)
  	at club.touchtech.openmemeband.protocol.activity.CacaBugsScaleTrendTest.erro3_scaleTrendDescartaPesagemRealEMantemPesoZeroImpossivel(CacaBugsScaleTrendTest.kt:21)
  ```

### Erro 4 — `PersonalRange.of(NightMetric.SPO2, ...)` aceita SpO₂ impossível (`>100%`) e produz faixa invertida (`low > high`)

- **Domínio / padrão:** oxigênio (SpO₂) — "normal" que aceita valor impossível
- **O que o usuário veria:** com 7 noites de SpO₂ inválido (por exemplo, `120.0%`), o cálculo do "normal pessoal" retorna `typical = 120.0`, `low = 117.91633333333333` e `high = 100.0` — uma faixa invertida (`low > high`) em que até mesmo `100.0%` é classificado como `BELOW` (abaixo do normal).
- **Arquivo e linha:**
  - `protocol/src/main/kotlin/club/touchtech/openmemeband/protocol/discovery/Discovery.kt:58` (`usable()`)
  - `protocol/src/main/kotlin/club/touchtech/openmemeband/protocol/discovery/PersonalRange.kt:91-107` (`of()` e `around()`, especialmente linhas `101` e `103`)
- **Causa:** `List<Reading>.usable()` verifica apenas `it.value.isFinite() && it.value > 0`, sem impor limite máximo fisiológico/percentual (como `<= 100.0` para `SPO2`). Na linha `103`, apenas `high` é limitado a `100.0`, enquanto `typical` (linha `100`) e `low` (linha `101`) continuam acima de `100.0`, invertendo a faixa.
- **Nome do teste:** `club.touchtech.openmemeband.protocol.discovery.CacaBugsPersonalRangeTest.erro4_personalRangeSpo2AceitaValorImpossivelEGeraFaixaInvertida`
- **Comando rodado:**
  ```bash
  ./gradlew --offline :protocol:test --tests "club.touchtech.openmemeband.protocol.discovery.CacaBugsPersonalRangeTest.erro4_personalRangeSpo2AceitaValorImpossivelEGeraFaixaInvertida"
  ```
- **Saída do teste (`TEST-club.touchtech.openmemeband.protocol.discovery.CacaBugsPersonalRangeTest.xml`, `tests="1" skipped="0" failures="1" errors="0"`):**
  ```text
  org.opentest4j.AssertionFailedError: PersonalRange.of(SPO2) deveria rejeitar leituras impossiveis (>100%), mas retornou typical=120.0, low=117.91633333333333, high=100.0 (faixa invertida: low > high = true, position(100.0)=BELOW)
  	at org.junit.jupiter.api.Assertions.fail(Assertions.java:142)
  	at kotlin.test.junit5.JUnit5Asserter.fail(JUnitSupport.kt:56)
  	at kotlin.test.AssertionsKt__AssertionsKt.fail(Assertions.kt:1343)
  	at kotlin.test.AssertionsKt.fail(Unknown Source)
  	at club.touchtech.openmemeband.protocol.discovery.CacaBugsPersonalRangeTest.erro4_personalRangeSpo2AceitaValorImpossivelEGeraFaixaInvertida(CacaBugsPersonalRangeTest.kt:13)
  ```

### Erro 5 — `MiFitnessExport` aceita SpO₂ e frequência cardíaca impossíveis em resumos diários e treinos

- **Domínio / padrão:** frequência cardíaca, oxigênio (SpO₂) e treinos — média/valor impossível aceito na importação
- **O que o usuário veria:** embora o importador do Mi Fitness descarte corretamente `bpm = 400` e `spo2 = 255` (sentinela `0xFF`) quando chegam na tabela `FITNESS_DATA`, os mesmos tipos de valores impossíveis vindos nas tabelas `DAILY` (resumos diários, incluindo `avg_spo2 = 255`, `max_spo2 = 150`, `avg_rhr = 300`, `max_hr = 400`) e `WORKOUTS` (`avg_hrm = 350`, `max_hrm = 500`, `min_hrm = 5`) são aceitos e gravados no histórico, contaminando médias, gráficos e faixas pessoais.
- **Arquivo e linha:**
  - `protocol/src/main/kotlin/club/touchtech/openmemeband/protocol/mifitness/MiFitnessExport.kt:310-311` (`sleep`: `avg_hr`, `avg_spo2`), `333-334` (`daily`: `heart_rate`, `spo2`) e `365-367` (`workout`: `avg_hrm`, `max_hrm`, `min_hrm`)
  - Em contraste com as linhas `223-225` (`bpm in 20..250`) e `235-236` (`spo2 in 50..100`) no mesmo arquivo
  - Gravação sem validação adicional de faixa em `app/src/main/kotlin/club/touchtech/openmemeband/health/HealthStoreImport.kt:38-41` (tabela `summaries`)
- **Causa:** os caminhos `sleep()`, `daily()` e `workout()` usam apenas `v.pos(...)` (linha `206`, que só exige `> 0`), deixando passar qualquer inteiro positivo como valor válido de FC ou SpO₂.
- **Nome do teste:** `club.touchtech.openmemeband.protocol.mifitness.CacaBugsMiFitnessExportTest.erro5_miFitnessExportAceitaSpo2EFrequenciaCardiacaImpossiveisEmResumoETreino`
- **Comando rodado:**
  ```bash
  ./gradlew --offline :protocol:test --tests "club.touchtech.openmemeband.protocol.mifitness.CacaBugsMiFitnessExportTest.erro5_miFitnessExportAceitaSpo2EFrequenciaCardiacaImpossiveisEmResumoETreino"
  ```
- **Saída do teste (`TEST-club.touchtech.openmemeband.protocol.mifitness.CacaBugsMiFitnessExportTest.xml`, `tests="1" skipped="0" failures="1" errors="0"`):**
  ```text
  org.opentest4j.AssertionFailedError: MiFitnessExport rejeita bpm=400 e spo2=255 em FITNESS_DATA, mas aceitou valores impossiveis em DAILY (restingHr=300, maxHr=400, avgSpo2=255, maxSpo2=150) e WORKOUTS (avgHr=350, maxHr=500, minHr=5)
  	at org.junit.jupiter.api.Assertions.fail(Assertions.java:142)
  	at kotlin.test.junit5.JUnit5Asserter.fail(JUnitSupport.kt:56)
  	at kotlin.test.AssertionsKt__AssertionsKt.fail(Assertions.kt:1343)
  	at kotlin.test.AssertionsKt.fail(Unknown Source)
  	at club.touchtech.openmemeband.protocol.mifitness.CacaBugsMiFitnessExportTest.erro5_miFitnessExportAceitaSpo2EFrequenciaCardiacaImpossiveisEmResumoETreino(CacaBugsMiFitnessExportTest.kt:46)
  ```

---

## Suspeitas (não provadas com teste falhando)

Os itens abaixo foram identificados na leitura do código, mas **não** têm teste falhando executado (principalmente porque `:app:testDebugUnitTest` está bloqueado por `HTTP 429` na Maven Central neste ambiente, ou porque dependem de confirmar se o comportamento é intencional).

- **Suspeita A — Irmão exato do PR #374 para passos, distância, calorias e tempo de exercício (`:app`):**
  - **Arquivo e linha:** `app/src/main/kotlin/club/touchtech/openmemeband/health/HealthStoreExternal.kt:170-186` (`externalDays`) e `app/src/main/kotlin/club/touchtech/openmemeband/ui/settings/OtherAppsScreens.kt:251`.
  - **O que o usuário veria:** registros sobrepostos ou duplicados do mesmo app no Health Connect para `steps`, `distance`, `active_kcal`, `total_kcal` e `exercise` seriam somados integralmente (ex.: o dobro de passos ou calorias).
  - **Causa:** `sleptOnce()` / `RecordedOnce` só é aplicado quando `kind.key == "sleep"`. Para os demais tipos `ExternalDays.Rule.TOTAL`, `externalDays()` executa `SUM(value)` direto no SQLite e `OtherAppsScreens.kt:251` passa os registros crus para `ExternalDays.points`. Não provado aqui por bloqueio `HTTP 429` em `:app:testDebugUnitTest`.

- **Suspeita B — Atividade contada em dois dias seguidos após viagem / mudança de fuso (`:app`):**
  - **Arquivo e linha:** `app/src/main/kotlin/club/touchtech/openmemeband/health/HealthStoreDaily.kt:599-617` (`dayCounts` / `dailySteps`).
  - **O que o usuário veria:** ao voltar de viagem com grande diferença de fuso (ex.: `+09:00` → `-03:00`), passos e calorias ativos de um dia poderiam aparecer no dia anterior (pelos `minutes` no fuso atual) e também no dia original (pelo `summary` no fuso gravado na pulseira).
  - **Causa:** `summariesByDay()` agrupa resumos pelo fuso de origem (`dayOf(row.time, row.tz)`), enquanto a soma de `minutes` usa `LocalDayWindow.bounds(day, zone)` no fuso atual do telefone. Não provado por bloqueio `HTTP 429` em `:app:testDebugUnitTest`.

- **Suspeita C — Registros `Rule.TOTAL` de outros apps que cruzam a meia-noite (`:app`):**
  - **Arquivo e linha:** `app/src/main/kotlin/club/touchtech/openmemeband/health/HealthStoreExternal.kt:183`.
  - **O que o usuário veria:** um registro de `steps`, `distance`, `active_kcal`, `total_kcal` ou `exercise` que começa antes da meia-noite e termina depois dela tem 100% do valor atribuído apenas ao dia de `start`.
  - **Causa:** o `GROUP BY` usa `(start + COALESCE(tz, $offset)) / 86400 AS day` sem dividir proporcionalmente registros que atravessam a virada do dia.

- **Suspeita D — `PressureReadings.alarming` ignora `leftOut` (`:app`):**
  - **Arquivo e linha:** `app/src/main/kotlin/club/touchtech/openmemeband/ui/pressure/PressureReadings.kt:57, 63`.
  - **O que o usuário veria:** o alerta de pressão muito alta pode aparecer mesmo quando a leitura mais recente foi marcada como `BADLY_TAKEN` (movimento/braçadeira) ou `UNLIKELY`.
  - **Causa:** `alarming` chama `HomePressure.alarming(it.systolic, it.diastolic)` diretamente em `readings.first()` sem checar `leftOut[0] == null`.

- **Suspeita E — `ScaleReadings` não filtra `Weights.RANGE` e `weighings()` aplica `limit` antes do filtro (`:app`):**
  - **Arquivo e linha:** `app/src/main/kotlin/club/touchtech/openmemeband/ui/weight/ScaleReadings.kt:35, 60-66` e `app/src/main/kotlin/club/touchtech/openmemeband/health/HealthStoreExternal.kt:126-127`.
  - **O que o usuário veria:** valores fora de `Weights.RANGE` (como `0.0 kg`) entram em `ScaleReadings` (que dispara o Erro 3), e em `weighings()` registros inválidos consomem vagas do `limit` antes de serem descartados por `.filter { it.kg in Weights.RANGE }`.
  - **Causa:** `ScaleReadings` lê `recorded(WEIGHT, ...)` sem filtrar `Weights.RANGE`, e `HealthStoreExternal.kt:127` filtra depois de `measured("weight", ..., limit, ...)`.

- **Suspeita F — Janela fixa de 24h em dias de 23h (início de horário de verão) em `DayLine.of` (`:protocol`):**
  - **Arquivo e linha:** `protocol/src/main/kotlin/club/touchtech/openmemeband/protocol/activity/DayLine.kt:10, 27-41`.
  - **O que o usuário veria:** em um dia de 23h, leituras de frequência cardíaca da primeira hora do dia seguinte (`00:00–00:59`) aparecem nos últimos slots do dia anterior e também nos primeiros slots do dia seguinte.
  - **Causa:** `DayLine.of` descarta `LocalDayWindow.bounds(date, zone).second` e usa `start + STEPS * STEP` (86.400s fixos). Ficou como suspeita porque o próprio comentário na linha `10` documenta *"Days of 23 or 25 hours are read as their first 24"*.

- **Suspeita G — Janela fixa de `86_400` segundos em `HealthConnectHours` em dias de horário de verão (`:app`):**
  - **Arquivo e linha:** `app/src/main/kotlin/club/touchtech/openmemeband/health/HealthConnectHours.kt:53-59, 98-103`.
  - **O que o usuário veria:** em dias de 23h ou 25h (transição de horário de verão), o fator `kcalShare` enviado para o Health Connect pode somar uma hora do dia seguinte ou perder uma hora do próprio dia.
  - **Causa:** usa `midnight until midnight + DAY` com `DAY` fixo em vez dos limites reais do dia no fuso.

- **Suspeita H — `PersonalRange.around` não limita `typical.high` a `100.0` para SpO₂ (`:protocol`):**
  - **Arquivo e linha:** `protocol/src/main/kotlin/club/touchtech/openmemeband/protocol/discovery/PersonalRange.kt:100`.
  - **O que o usuário veria:** mesmo com noites válidas próximas de `97–100%`, o limite superior da margem de confiança da média (`typical.high`) pode passar de `100.0%`.
  - **Causa:** o `coerceAtMost(100.0)` está apenas em `high` (linha `103`), não em `Estimate.high` (linha `100`).

- **Suspeita I — Duplicatas do mesmo app externo no mesmo segundo em `HealthStoreOmron` (`:app`):**
  - **Arquivo e linha:** `app/src/main/kotlin/club/touchtech/openmemeband/health/HealthStoreOmron.kt:158-159, 171-172`.
  - **O que o usuário veria:** se o mesmo app externo gravar duas cópias idênticas no mesmo segundo com IDs diferentes no Health Connect, ambas permanecem.
  - **Causa:** `Measurements.same()` exige `one.app != other.app`. Ficou como suspeita porque o comentário nas linhas `158-159` diz intencionalmente *"What the same one tells twice was measured twice"*.

- **Suspeita J — Deduplicação de VO₂ max entre treino e registro avulso usa `ZoneId.systemDefault()` (`:app`):**
  - **Arquivo e linha:** `app/src/main/kotlin/club/touchtech/openmemeband/health/HealthStoreWorkouts.kt:85-93` (`vo2s`).
  - **O que o usuário veria:** após mudança de fuso horário, um mesmo VO₂ max importado no treino e como registro avulso pode aparecer duas vezes se os horários caírem em datas diferentes no fuso atual do telefone.
  - **Causa:** `dayOf(vo2)` usa `ZoneId.systemDefault()` em vez do fuso de origem do treino/leitura.

---

## O que não olhei

- Aba Saúde (`protocol/overview/**`, `app/.../ui/overview/**`), exceto a leitura pontual de `Overview.kt:109-110` para rastrear o chamador de `HomePressure.alarming`.
- Interface visual / Jetpack Compose e layout das telas (fora dos limites do pedido).
- Comunicação Bluetooth/BLE com a pulseira (`band/**`, `protocol/transport/**`, `protocol/features/**`, `bandapp/**`).
- Domínios fora da lista solicitada: CPAP, sons noturnos (`protocol/sound/**`), luz e movimento, estresse/energia corporal, ciclo menstrual, alimentação/água/glicose/temperatura, testes físicos em casa (`protocol/hometest/**`), automações/regras (`protocol/rules/**`), backup no Drive, assistente de IA (`protocol/ask/**`, `SleepAssistant`) e detalhes de geometria/mapas GPS de arquivos GPX/TCX/FIT.
- Execução em pulseira real, celular físico, emulador Android ou integração em tempo de execução com o SDK real do Health Connect.
- Execução de `:app:testDebugUnitTest` (bloqueada nesta VM por `HTTP 429` na Maven Central).
