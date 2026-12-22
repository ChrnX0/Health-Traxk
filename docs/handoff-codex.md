# Passagem para o Claude Code — Health-Traxk

Última atualização: 22/12/2026. Comece pela `main` atualizada e leia [AGENTS.md](../AGENTS.md) antes de alterar código. Use os IDs do [roadmap](brainstorm.md) nos commits e PRs.

## 1. Estado atual e como retomar

- A base de código da integração é `dc29ac8` na `main`, pelo [PR #15](https://github.com/ChrnX0/Health-Traxk/pull/15). A branch local `work` já faz parte desse histórico. Não repita a mesclagem nem reaplique os commits em bloco.
- Os PRs #10 e #11 já foram mesclados. A fase 8 trouxe sincronização adaptada à bateria, qualidade das leituras, fusos e prévia do Mi Fitness. A fase 9 reuniu lembrete, repouso guiado e PDF com prévia em **Hoje → Ferramentas de saúde**.
- O #15 integrou a personalização de cartões na tela Hoje, o agendamento de coleta, a retomada de transferências, a origem e a cobertura das leituras de sono, a exportação por categoria na Conexão Saúde e a evolução do backup. Os conflitos preservaram a prévia editável da IA, a matriz da Conexão Saúde e as zonas de privacidade de rotas já publicadas. O [acompanhamento histórico da work](execucao-brainstorm.md) deve ser comparado com esta nota e o código antes de alterar o estado de uma ideia.
- O [CI Android do #15](https://github.com/ChrnX0/Health-Traxk/actions/runs/50685987904) passou em testes, build e lint. A revisão local encontrou 2.473 recursos em cada idioma sem duplicatas. Em builds anteriores, o emulador Android 15 confirmou a atualização por cima com a chave fixa, o formulário do lembrete, o bloqueio da medição sem pulseira e um PDF sintético de uma página. O merge de integração ainda precisa de conferência em hardware.
- A publicação do Actions cria uma pré-release `debug-<sha completo>` com APK, miniapps de navegação e QR e checksums. O [APK mais recente](https://github.com/ChrnX0/Health-Traxk/releases/download/latest-debug/Health-Traxk-debug.apk) é o distribuído pelo workflow [Publish APK](../.github/workflows/publish-apk.yml). Confirme o commit nas notas da release e no nome da versão Android. Nenhuma chave de assinatura deve entrar em Git, no handoff ou em artefatos.
- Abra uma branch para cada mudança, valide pelo PR, mescle na `main` com o CI verde e verifique o APK publicado. Se o terminal do Dell encerrar o Gradle por falta de memória, use o runner do Actions e confirme a conclusão do job.

## 2. Histórico das fases

IDs referem-se a [`docs/brainstorm.md`](brainstorm.md).

| Fase | PR(s) | IDs | Resumo e arquivos principais |
| --- | --- | --- | --- |
| 1 | #2 | 009, 064 | `AGENTS.md`, testes unitários iniciais em `:app`, endurecimento do Drive backup (`WRONG_PASSWORD` vs arquivo corrompido + `enqueueNow()` em `HealthHub.kt`), matriz por tipo do Health Connect (`HealthConnectExport`, `DataPages.kt`). |
| 2 | #2 | 020, 022, 023 | Cobertura/confiança da noite (`SleepConfidence`), diário matinal de 10 s (`SleepDiaryStore`), ajuste manual reversível de início/fim preservando registro bruto (`SleepAdjustmentsStore`), UI em `SleepEnhancements.kt` e `SleepScreen.kt`. |
| 3 | #2 | 037, 045, 046, 054 | Cofre opcional com Android Keystore para chaves de IA (`AssistantVault`, fora do backup), log local apenas de metadados (`AssistantHistoryStore`, fora do backup), resumo matinal local determinístico com evidências expansíveis (`MorningSummary`). |
| 4 | #3 | 024, 031, 061 | FC mediana por estágio do sono (`SleepStageHeartRate`), regularidade semanal dias úteis × fim de semana (`SleepRegularity`), utilitário puro de mascaramento de endpoints de rota (`RoutePrivacy`). |
| 5 | #4 | 008, 021, 027, 032, 048, 061, 081 | Toggle inicial de privacidade de rota (250 m), recuperação de FC em 1 e 2 min pós-pico (`HeartRateRecovery`), total de sono 24 h (principal + cochilos), base de comparação de 4 semanas (`SleepPeriodComparison`), estimativa de custo de IA (`AssistantCostEstimate`), stores/helpers `ConnectionHistoryStore` e `MorningNotification`. |
| 6 | #5, #6 | 008, 027, 049, 061, 081 | Histórico de conexão em `ConnectionPage.kt`; notificação matinal opcional (`MorningNotification.maybeNotifyLatestNight`, `HealthHub.kt`, toggle + `POST_NOTIFICATIONS` no Android 13+ em `SettingsScreen.kt`); cartão `SleepPeriodComparisonCard` (`SleepDiaryStore.all()`); raio configurável (`Desligado / 250 m / 500 m / 1 km`) e zonas customizadas (`RoutePrivacyStore`, fora do backup) em `WorkoutDetailScreen.kt` e `RouteExport.applyPrivacy`; migração de `DriveBackupPage.kt` e `SleepAssistantSheet.kt` para `OutlinedSecureTextField`; prévia editável + remoção de metadados (`SleepReportExport.stripMetadata`). |
| 7 | #7 | 001, 004, 026, 030, 038–041, 058, 077, 088 | Analíticos puros + testes em `:protocol`: `SleepInterruptions`, `Spo2Histogram`, `RoutineExperiment`, `WorkoutComparison`. Em `:app`: fila visível de sincronização e diagnóstico passo a passo (`HealthStore`, `HealthViewModel`, `TodayScreen.kt`); cartões de interrupções, histograma de SpO₂, comparação por fatores com força de evidência, tags atípicas (`illness`, `shift_work`, `atypical` + `isAtypicalContext()`), filtro na comparação de 4 semanas e `contentDescription` TalkBack (`SleepEnhancements.kt`, `SleepScreen.kt`); `ComparisonCard` em `WorkoutDetailScreen.kt`; exclusão granular transacional (`deleteSleepRange`, `deleteWorkoutsRange`, `SleepDiaryStore.deleteRange`) em `DataPages.kt` com aviso sobre cópias no Health Connect e Google Drive. |
| 8 | #10 | 006, 013, 015, 018 | Política e analíticos puros + testes em `:protocol`: `SyncBatteryPolicy`, `SampleQuality`, `TimelineZone`, `MiFitnessImportAudit`. Em `:app`: sincronização adaptada à bateria com toggle em `ConnectionPage.kt` e aviso de adiados em `TodayScreen.kt` (`ActivitySyncer.kt`, `HealthViewModel.kt`); indicadores não destrutivos de leituras isoladas/horas esparsas e maior lacuna em `ReadingCoverageCard` (`MetricDetailScreen.kt`); alternância entre fuso de origem (padrão em viagens) e horário local atual via `TimelineZoneToggleCard` em `SleepScreen.kt`, `SleepAdjustSheet` e `WorkoutDetailScreen.kt`; auditoria/prévia sem escrita (`HealthStore.readImportAuditSnapshot`, `minuteFieldMasks`, `MiFitnessImport.audit`/`confirmImport`/`cancelAudit`) e cartão `ImportAuditCard` em `DataPages.kt`. |
| 9 | #11 | 025, 033, 036, 107 | Lembrete opcional, observação guiada e relatório PDF revisável. |
| Integração | #12–#15 | 002, 005, 010–016, 064–065, 073 e outros | Assinatura fixa, versões crescentes, janela do dia local e integração da work. |
| 10 | #17 | 053, 085 | Comparação opcional entre dois provedores de IA com a mesma pergunta e a mesma prévia revisada, autorização por provedor e comparação local (`AssistantAnswerComparison`, `SleepAssistantSheet.kt`). Bloqueio opcional por biometria ou credencial ao abrir e antes de exportar (`SensitiveLock`, `SensitiveLockPolicy`, `SensitiveLockUi.kt`, linha em Configurações → Saúde). |
| Correção de dados | #20 | 088 | "Ler arquivos novamente" preserva o histórico importado (`HealthStore.rebuild`, `HealthRebuild`), exclusão de sono e treinos inclui os arquivos brutos e não volta (`deleted_records`, schema 7), notas das releases por commit com versão e SHA, testes do banco com Robolectric (`HealthStoreTest`). |
| Recursos da pulseira, bloco 1 | #21 | — | Ajustes que a pulseira aceita e o app não oferecia: acender a tela nos avisos (7/6, 7/7), meta exibida (8/42, 8/43), avisos de vitalidade (8/35, 8/36) e estado no corpo/dormindo (2/78, 2/79). `DeviceSettings.kt`, `DeviceState.kt`, `BandStateFeed.kt`, `AlertsScreen.kt`, `ProfilePage.kt`, `BandScreen.kt`. Cada item só aparece depois que a pulseira responde à leitura. |
| Recursos da pulseira, bloco 2 | #22 | — | Ajustes gerais (2/14 lê, 2/15 grava, 2/42 mudança na pulseira): avisos só com o celular bloqueado, só com a pulseira no corpo e modo de uso. `MiscSettings.kt`, `MiscSettingsFeed.kt`, `AlertsScreen.kt`, `DisplayLockScreen.kt`. A sincronização do Não Perturbe é lida só para o diagnóstico. |
| Recursos da pulseira, bloco 3 | #23 | — | Vibração por tipo de aviso em **Alertas** (2/46 lê, 2/58 guarda, 2/47 atribui, 2/59 testa), com cinco vibrações prontas. `Vibration.kt`, `VibrationPatterns.kt`, `VibrationScreen.kt`. Não apaga nem renomeia nada na pulseira. |
| Recursos da pulseira, bloco 4 | #24 | — | Widgets em **Controle → Tela e aparência** (2/51 e 2/53 leem, 2/52 grava): mover, remover e trocar por outro do mesmo tamanho, com volta ao estado inicial da conexão. `Widgets.kt`, `WidgetsFeed.kt`, `BandWidgetsScreen.kt`. Não se sabe se a Band 10 responde ao 2/51. |
| Recursos da pulseira, bloco 5 | #25 | — | Envio opcional da última noite à pulseira (8/41), desligado por padrão, em **Configurações → Monitoramento do sono**. `SleepToBand.kt`, `SleepBandWriter.kt`. Não se sabe se a Band 10 mostra o que recebe. |
| Recursos da pulseira, bloco 6 | #26 | — | Ajustes finos que só aparecem se a pulseira os informar: ritmo irregular (FC), frequência do oxigênio e pausa nos lembretes para levantar. `DeviceSettings.kt`, `BandHealthPages.kt`. |
| Recursos da pulseira, bloco 7 | #27 | — | Capturas de tela feitas na pulseira (2/108), salvas na galeria. Desligado por padrão, em **Tela e bloqueio**. `Screenshots.kt`, `BandScreenshots.kt`, `spec-screenshots.md`. Não se sabe se a Band 10 faz capturas. |
| Roadmap, bloco 8 | #28 | 055, 056 | Treinos sugeridos a partir das leituras diárias, com motivo e confirmação (`WorkoutSuggestions.kt`, `SuggestionCard.kt`, `HealthStore.addConfirmedWorkout`), e zonas de batimentos por esporte com todas as versões guardadas (`SportZones.kt`, `SportZonesStore.kt`, `SportZonesScreen.kt`). Os dados digitados ficam em JSON por `JsonFile.kt`, dentro do backup. |
| Roadmap, bloco 9 | #29 | 059, 060, 063 | Calendário de treino com metas semanais e registro de força (`training_plan.json` e `strength_log.json`, ambos no backup) |
| Roadmap, bloco 10 | #30 | 080 | Widgets nativos de bateria e de último sono, com o sono oculto por padrão |
| Roadmap, bloco 11 | #31 | 044, 103, 104, 105 | Bem-estar em Hoje > Ferramentas de saúde: diário de sintomas, respiração guiada, acompanhamento de dicas e pausas nas metas (`wellbeing.json`, no backup) |
| Roadmap, bloco 12 | #32 | 042, 043, 047, 072, 082, 083, 087 | Histórico de permissões com atalhos, prazos de retenção (desligados por padrão), relatório de diagnóstico por partes, exportação só dos ajustes, preferências de orientação e provedor por tarefa |
| Roadmap, bloco 13 | #33 | 013, 016, 075, 077, 078, 079, 106 | Trimestre em Tendências, versão em texto dos gráficos, alto contraste e menos movimento, painel "Sua rotina" e cobertura em todos os detalhes |
| Roadmap, bloco 14 | #34 | 014, 022, 034, 035 | Correção reversível do tipo de sono (`sleep_marks.json`) com efeito na Conexão Saúde, alertas pessoais locais (desligados por padrão) e escolha do que entra na recuperação |
| Roadmap, bloco 15 | #35 | 012, 091, 092, 093 | Perfis de sensores com volta aos valores anteriores (`sensor_profile.json`), saúde da pulseira com consumo medido (`battery_log.json`) e mapa de respostas por firmware (`firmware_answers.json`) |
| Roadmap, bloco 16 | #36 | 010, 017, 067, 071, 102 | Importação de GPX, TCX e FIT com prévia, comparação de duas fontes da Conexão Saúde, opção de não repetir treinos e importação do histórico de ciclo |
| Roadmap, bloco 17 | #37 | 051, 070, 086 | Mudança direta entre celulares e chaves temporárias de leitura para outros apps |
| Roadmap, bloco 18 | #38 | 026, 036, 038, 040, 045, 049, 057, 058, 061, 062, 084, 107 | Prévia de exportação, mesmo percurso, parciais alinhadas, retirada do pulso, evidência por dia, categorias da IA e relatório com treinos e leituras. O compartilhamento pela lista de treinos passa a respeitar corte e zonas privadas. |
| Etapa Controle | — | — | Aba **Controle** no lugar de Pulseira e da engrenagem: catálogo único de ajustes (`ui/control/ControlCatalog.kt`), busca sem acentos e com sinônimos (`ControlSearch.kt`), último valor lido e desfecho de cada mudança (`features/SettingMemory.kt`), histórico com **Desfazer** e metas do app e da pulseira unificadas (`GoalSync.kt`). Para acrescentar um ajuste, inclua um `ControlItem`; o que a pulseira recusa fica só na busca, com a explicação |
| Regras, motor | — | — | Motor das regras em `:protocol` (`rules/AutomationEngine.kt`, `AutomationRule.kt`, `AutomationLog.kt`), sem Android. "Dormiu" e "tirou do pulso" só agem depois de provados nesta pulseira: `TriggerTrial.kt` compara o que ela avisou ao vivo com a noite gravada e com o carregador. O app já grava o aviso de dormir (`sleep_signal_log.json`, no backup). |
| Regras, tela | — | — | **Controle → Avisos → Suas regras** (`ui/rules/`): cada regra é uma frase com palavras que se tocam e uma linha com o que ela fez. `features/Automations.kt` guarda as regras e o registro (`automation_rules.json`, `automation_log.json`, no backup) e responde a `NotificationForwarder` e `CallAlerts` se um aviso passa. Nada é gravado na pulseira. Ficaram de fora "vibrar" (exige comando à pulseira) e "antes do treino" (só há reuniões da agenda). A regra do coração só tem leituras com uma tela de batimentos ao vivo aberta. |
| Etapa Hoje nova | #69 | — | Hoje com uma conclusão por hora do dia (`TodayStory.kt`), o dia como fita viva ou lista e o que ainda vem (`DayAhead.kt`, `ui/today/LivingRibbon.kt`), números com o seu normal ao lado. Chaves em Controle → App: tela antiga, lista e cor pela hora. |
| Etapa O pulso | #70 | — | Recuperação com as parcelas à vista e **Discordo deste número** (`ReadinessFeedback.kt`), Sono e Treinos abrindo por uma conclusão e uma fita (`NightStoryCards.kt`, `WorkoutStoryCard.kt`), treino ao vivo na tela de bloqueio (`WorkoutNotification.kt`), respirar no escuro pela vibração, perguntas no pulso (`WristQuestions.kt`, `wrist_questions.json`), modos de vida (`LifeModes.kt`, `life_modes.json`) e aviso da Sentinela de manhã (`SentinelMorning.kt`). Os dois JSONs estão no backup. |
| Etapa Extraordinário | — | — | Segurar e deslizar o despertador na fita, com o sono que sobra (`AlarmDrag.kt`), **Histórico → Dias lado a lado** (7 dias, 30 dias e 1 ano, `RibbonField.kt`) e **Histórico → Explorador** (dois números juntos, `TwoMeasures.kt`). |
| CI/Docs | #1, #8, #9 | — | Merge do bump Dependabot `cross-spawn` em `bandapp/qr` (#1); `npm audit fix` seguro (sem `--force`) em `bandapp/nav` (#8); criação de `.github/workflows/publish-apk.yml`; atualização de `README.md`, `AGENTS.md`, `docs/auditoria.md` e criação de `docs/handoff-codex.md` (#9). |

## 3. Convenções, ambiente e armadilhas

- **Toolchain:** JDK 17 (`openjdk-17-jdk-headless`), Android SDK `platforms;android-37.1`, `build-tools;37.0.0`, Node.js 22.
- **Comandos de verificação obrigatórios antes de PR:**
  ```bash
  bash tools/build-band-apps.sh
  ./gradlew :protocol:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --console=plain
  ```
- **Checagem de paridade EN/PT-BR (deve dar `missing=0 extra=0`):**
  ```bash
  python3 - <<'EOF'
  import glob, xml.etree.ElementTree as ET
  def load(pat):
      return {(el.tag, el.attrib["name"]) for p in sorted(glob.glob(pat))
              for el in ET.parse(p).getroot()
              if el.tag in ("string", "plurals", "string-array") and "name" in el.attrib}
  en, pt = load("app/src/main/res/values/strings*.xml"), load("app/src/main/res/values-pt-rBR/strings*.xml")
  print(f"EN={len(en)} PT={len(pt)} missing={len(en-pt)} extra={len(pt-en)}")
  assert en == pt
  EOF
  ```
- **`:protocol` usa `explicitApi()`:** toda classe, propriedade, enum e função pública exige o modificador `public`. Testes em `:protocol` usam `kotlin.test.*`.
- **`:app` unit tests usam JUnit Jupiter:** importe `org.junit.jupiter.api.Test` e `org.junit.jupiter.api.Assertions.*` (não `kotlin.test.Test`). Testes existentes: `AppBackupPolicyTest`, `MiFitnessAuditFlowTest`, `SleepAssistantTest`, `SleepReportExportTest`, `RouteExportPrivacyTest`. Exceção: `HealthStoreTest` usa JUnit 4 porque o Robolectric exige; ele roda o banco num SQLite real, pelo motor `junit-vintage`.
- **Serviços da pulseira:** recebem `BandLink` (interface de `BandConnection`) e são testados com `FakeBandLink`, sem Bluetooth, com tempo virtual (`runTest` e `backgroundScope`). Um serviço que grava em disco recebe o dispatcher de IO pelo construtor. Exemplos: `ActivitySyncerTest`, `PhoneGpsTest`, `BandSettingsSyncTest`, `BandListsTest`, `CycleTrackerTest`, `NotificationForwarderTest` (JUnit 4, pelo Robolectric). `getString` com recurso do app falha nesses testes.
- **Trabalho com hora marcada:** use `DailyWork.schedule`, nunca um periódico de 24 h com atraso inicial: ele escorrega a cada execução tardia e fica no fuso antigo depois de uma viagem. Todo item novo desse tipo entra também em `FeatureHub.onClockChanged` (chamado por `StartupReceiver` quando relógio ou fuso mudam). Alarme de `AlarmManager` precisa conferir o que ficou pendente ao abrir o app, como `WristClock.check`.
- **"Chegou dado novo":** ouça `ActivitySyncer.completedWithData`. Ele sai uma vez por passada que trouxe algo, mesmo se um arquivo faltou, e o que uma sincronização cortada guardou é anunciado na seguinte.
- **Banco (`HealthStore`):** toda tabela nova ou mudança de coluna sobe `VERSION`, ganha um passo em `onUpgrade` e um teste de migração. Uma tabela derivada nova que possa receber dados importados também precisa entrar em `HealthRebuild`.
- **Arquivos que DEVEM ficar fora de `AppBackup.PATHS` (privacidade/segredos):**
  - `shared_prefs/drive_backup.xml`
  - `shared_prefs/assistant_vault.xml`
  - `files/assistant_log.json`
  - `files/connection_history.json`
  - `files/route_privacy.json`
  - `shared_prefs/morning_notification.xml`
  - `shared_prefs/resting_session.xml`
  - `shared_prefs/bedtime_reminder.xml`
  - `shared_prefs/sensitive_lock.xml`
  - Use `AppBackup.PATHS` como lista de referência. Ela inclui o banco, registros locais de diário e ajustes e preferências autorizadas. Preserve as exclusões de segredos e zonas de rota.
- **Compose Material 3:** use `OutlinedSecureTextField` + `TextFieldState` + `TextObfuscationMode.Hidden` para senhas e chaves de API (`OutlinedSecureTextField` não aceita `singleLine` nem `value`/`onValueChange`).
- **XML Android:** escape apóstrofo como `\'` e cifrão literal como `\$`. Use `%` simples em strings sem placeholders (ex.: `20%`) e `%%` apenas em strings formatadas com `%1$...`.
- **Dependências npm em `bandapp/`:** o `aiot-toolkit` 2.0.5 fixa pacotes vulneráveis; `overrides` em `bandapp/nav/package.json` e `bandapp/qr/package.json` os substituem, e `npm audit` acusa `0` nos dois (22/12/2026). São ferramentas de build: não entram no APK nem nos `.rpk`. Regras para mexer neles em `bandapp/README.md`. Não rode `npm audit fix --force`: ele troca a versão do toolkit.
- **Fluxo Git:** trabalhe sempre em branch dedicada + PR para `main`, mantenha strings de fase em `strings_phases.xml` (EN + PT-BR) e preserve `SleepReportExport.withoutDates()` como padrão para envios de IA.

## 4. Próximo bloco, quando autorizado

As fases 8, 9 e 10 estão na `main`. A fase 10 (#17) entregou a comparação opcional de provedores (053) e o bloqueio com credencial ou biometria (085). Os treinos sugeridos (055) e as zonas por esporte (056) entraram no #28. O calendário de treino e o registro de força (059/060/063) entraram no #29. Os widgets (080) entraram no #30. Os demais itens pendentes e parciais do roteiro entraram nos PRs #31 a #38. Continuam parciais 010, 038 e 045, com o motivo em [execução do brainstorm](execucao-brainstorm.md), e o que depende de serviço externo está marcado como Externo. O próximo passo é o teste no aparelho (seção 5); a ROM fica por último. A personalização da tela Hoje (073) já entrou no #15. Use o [roadmap](brainstorm.md) e as pendências abaixo para separar implementação de validação real.

Ficam como manutenção os avisos do Node 20 e das versões antigas das Actions, além das atualizações de dependências dos miniapps que o Dependabot não conseguiu aplicar. Atualize os lockfiles com testes de geração de ambos os RPKs.

## 5. Pendências exclusivas do usuário (hardware / credenciais)

- Os APKs publicados recebem um `versionCode` crescente do workflow e mostram o commit curto no nome da versão. Para validar a instalação, confira a versão nas informações do app no Android e compare com a release.
- Preservar uma cópia privada da chave de assinatura do Dell. O secret `OMB_DEBUG_KEYSTORE_BASE64` está configurado e a publicação verifica a impressão digital do certificado antes de disponibilizar um APK. Para instalações antigas assinadas por um runner temporário, exportar os dados no app antigo antes de migrar para a assinatura fixa. Testar a atualização por cima de uma instalação com a chave fixa e conferir o cadastro OAuth com esse certificado.
- Fazer o **Teste da fita** (Configurações, seção do app): 14 dias reais, fita contra lista. O resultado decide a tela inicial; depois dele, a tela do teste (`ui/ribbon`, `RibbonTrial`, `strings_ribbon.xml`) sai do app. `DayRibbon` fica se a fita ganhar.
- Abrir **Histórico → Descobertas** com as noites reais: anotar quantas têm VFC e respiração, quanto a tela demora e se os avisos antigos tiveram motivo. Na origem dos dados, conferir uma troca conhecida entre importação e pulseira.
- Validar com a **Xiaomi Smart Band 10** real:
  - Reconexão em segundo plano / tela bloqueada e perda de alcance.
  - Sincronização adaptada à bateria (`006`) com bateria da pulseira/celular ≤ 20%, confirmando que arquivos adiados não recebem `ack` e sincronizam após recarga.
  - Paridade de métricas, qualidade das amostras (`013`) e cobertura contra o Mi Fitness.
  - Sessões reais de viagem com fuso diferente (`015`) no sono, cochilos e treinos.
  - Auditoria e confirmação com um ZIP cifrado real exportado do Mi Fitness (`018`).
  - Instalação e uso dos miniapps `.rpk` (`omb-nav.rpk` e `omb-qr.rpk`).
  - Miniapp Traxk (`omb-traxk.rpk`), nada confirmado no pulso ainda. Pela tela **Mostradores e apps → Traxk na pulseira**:
    1. Instalar e abrir com o celular por perto: a noite aparece em até 10 s, com acentos e os sinais "−" e "×" corretos.
    2. Desligar o Bluetooth do celular, fechar e abrir o miniapp: a noite continua lá. Anotar um humor e religar: ao abrir perto do celular, o humor aparece no app, uma vez só. Apagar no app e abrir de novo na pulseira: ele não volta.
    3. Fechar três séries: contar se a vibração curta e a longa saem, se a tela fica acesa no descanso e o que acontece quando ela apaga ou o pulso baixa.
    4. Desfazer uma série e conferir **Registro de força**; anotar uma série no app do celular no meio da sessão e ver que as duas ficam.
    5. **Abrir na pulseira** com a tela dela apagada: anotar se acende.
    6. Reiniciar a pulseira com notas esperando: elas ainda chegam ao celular.
  - Revogação, nova concessão, relógio atrasado e deduplicação no Health Connect.
  - Restauração do backup cifrado do Google Drive em outro aparelho.
  - Limites, modelos e erros reais dos provedores de IA com chaves válidas.
  - Revisão visual em temas claro/escuro, fonte ampliada e TalkBack em todas as telas novas.
  - Correção de dados: atualizar por cima da instalação com o histórico do Mi Fitness já importado e conferir as contagens; tocar em "Ler arquivos novamente" e conferir que as noites importadas continuam e quanto tempo leva; excluir uma noite e um treino, sincronizar e reler, confirmando que não voltam.
  - Fase 10: comparar dois provedores com chaves reais (erro em um só, limites, custos); ligar e desligar o bloqueio em Android 10 e 11+, com e sem biometria; conferir o novo bloqueio após 30 s fora do app, o retorno do seletor de compartilhamento e da tela de PIN, e a tela de bloqueio com TalkBack.
  - Recursos da pulseira, bloco 1 (formatos vindos do Gadgetbridge, sem confirmação na Band 10 3.2.7): após conectar, ver no diagnóstico quais de `vitality`, `goals_shown` e `screen_on_notifications` responderam e se o estado respondeu; mudar cada ajuste, conferir o efeito na pulseira e se o valor permanece após reconectar; tirar e recolocar a pulseira olhando o cartão da pulseira em Controle; confirmar que as leituras antigas (FC, SpO₂, estresse) continuam respondendo com as novas na fila.
  - Recursos da pulseira, bloco 2: no diagnóstico, ver a linha `General settings` e se `2/14` apareceu como comando não tratado (formato diferente do esperado). Mudar o modo de uso e cada opção de aviso, conferir na pulseira e após reconectar. Para liberar o Não Perturbe: ligar e desligar na pulseira e anotar se chega `2/23` ou `2/42`.
  - Recursos da pulseira, bloco 3: em Alertas → Vibração por tipo de aviso, testar as cinco vibrações; escolher uma para notificações, conferir se a lista confirma e se um aviso real vibra assim; reconectar e conferir de novo; voltar para o padrão da pulseira.
  - Recursos da pulseira, bloco 4: abrir Controle → Tela e aparência → Widgets e anotar se a lista aparece. Se não aparecer, exportar o diagnóstico (procurar resposta a 2/83). Se aparecer, trocar um widget, mover uma tela, conferir na pulseira e usar **Voltar como estava**; só depois testar a remoção.
  - Recursos da pulseira, bloco 5: anotar o sono que a pulseira mostra, sincronizar e exportar um backup; ligar **Enviar a última noite à pulseira**; conferir o que mudou na tela de sono da pulseira e se a próxima sincronização traz o mesmo sono de antes.
  - Recursos da pulseira, bloco 6: anotar quais aparecem (Frequência cardíaca → Verificar ritmo irregular; Oxigênio no sangue → Frequência; Lembretes para levantar → Pausar os lembretes); mudar cada um, conferir na pulseira e após reconectar, e confirmar que os outros ajustes da mesma tela não mudaram.
  - Recursos da pulseira, bloco 7: em Tela e bloqueio, ligar **Salvar as capturas da pulseira**; descobrir se a pulseira tem como capturar a tela; tocar em **Buscar agora** e ver se algo chega à galeria. No diagnóstico, procurar `Band screenshots`. Depois desligar, reconectar e confirmar que a conexão continua normal.
  - Treinos sugeridos (055): caminhar rápido por 15 min sem iniciar treino na pulseira, sincronizar e ver se a sugestão aparece em **Treinos** depois de uns 15 min; adicionar, abrir, remover; ignorar outra e conferir que não volta. Zonas (056): em **Treinos → Zonas de batimentos**, definir as de um esporte e conferir que um treino antigo continua com as zonas de antes.
  - Bloco 9: planejar um treino para hoje, gravar o mesmo esporte na pulseira e ver se ele aparece vinculado; anotar uma sessão de força durante um treino gravado e conferir os batimentos de cada série depois de sincronizar
  - Bloco 10: pôr os dois widgets na tela inicial, conferir que o sono começa oculto, ligar "Mostrar o sono no widget", ativar o bloqueio do app e ver o sono se ocultar; conferir também que ele não é oferecido na tela de bloqueio
  - Bloco 11: fazer uma respiração guiada de 1 min com a pulseira conectada e ver se a frequência antes/depois aparece; anotar um sintoma; pausar um dia e conferir Tendências.
  - Bloco 12: revogar e devolver a localização e conferir as duas entradas em "O que o app pode acessar"; exportar só os ajustes, mudar uma meta, restaurar e conferir que a meta volta e o histórico continua; escolher um prazo curto para diagnóstico e conferir o relatório
  - Bloco 13: em Tendências, abrir Trimestre e medir a espera com o histórico real; ler "Ver em texto" com o TalkBack; ligar alto contraste e menos movimento e percorrer as abas
  - Bloco 14: com a Conexão Saúde ligada, ocultar um cochilo falso, conferir que ele some do Sono e da Conexão Saúde e trazê-lo de volta em Registros ocultos; ligar um alerta pessoal e conferir a permissão de notificação
  - Bloco 15: aplicar cada perfil de sensores, conferir os valores na pulseira e em Ajustes, voltar aos ajustes anteriores e comparar o consumo após alguns dias em cada perfil.
  - Bloco 16: importar um arquivo exportado do Strava ou do Samsung Health e conferir data, distância e rota; importar o mesmo arquivo de novo e conferir que nada se repete; comparar passos com o Samsung Health; ligar Não repetir treinos e conferir a Conexão Saúde após um treino gravado pelos dois apps.
  - Bloco 17: com dois celulares no mesmo Wi-Fi, passar os dados com o código e confirmar a restauração; repetir com um no roteador Wi-Fi do outro. Criar uma chave de passos, ler por um app como o Tasker, cancelar a chave e conferir a recusa na lista.
  - Bloco 18: tirar a Band do pulso por alguns minutos à noite, conectada, e ver o horário em Sono; comparar dois treinos no mesmo percurso; abrir a prévia de GPX, TCX e FIT e conferir o arquivo; gerar o relatório com todas as seções; usar o app um dia em modo avião com Bluetooth ligado; pedir a alguém que leia os avisos de privacidade.
  - Revisão da conexão (#39 e seguinte): numa caminhada iniciada na pulseira, desligar e religar o Bluetooth do celular e conferir se a rota continua depois da reconexão; reconectar e tocar logo em **Voltar aos meus ajustes** nos perfis de sensores, conferindo que os valores salvos não somem; com o ciclo ligado, conferir as datas na pulseira.
  - Revisão de telas e banco: conferir que **Treinos** mostra também os treinos antigos importados (a lista parava nos 100 mais novos) e se a rolagem continua fluida; com a Conexão Saúde ligada, enviar o histórico e conferir um treino antigo gravado pela pulseira; confirmar um treino sugerido antes de sincronizar e ver que fica só um depois que a pulseira envia o dela. Se o confirmado já tiver ido para a Conexão Saúde, a cópia antiga continua lá e precisa ser apagada no app dela. Em **Mostradores e apps**, trocar de mostrador e conferir que os passos e o resultado aparecem em português.
  - Etapa Controle: com a pulseira conectada, abrir **Controle**, mudar um ajuste lido da pulseira (por exemplo, o lembrete para levantar) e ver "Confirmado pela pulseira" com a hora; mudar o perfil ou o idioma e anotar se aparece "a pulseira aceitou" ou "sem resposta"; abrir **Últimas mudanças** e usar **Desfazer** em um ajuste da pulseira e em um do celular; desligar o Bluetooth e conferir que cada linha mostra o último valor lido e a data; anotar quais itens com o selo **em teste** passaram a funcionar (o selo some depois da primeira confirmação); se aparecer o aviso de metas diferentes, escolher um lado e conferir na pulseira.
  - Regras: dormir três noites com o celular conectado à pulseira e o app atualizado, sincronizar de manhã e carregar a pulseira três vezes com o celular por perto. É o que prova os gatilhos "dormiu" e "tirou do pulso". Em **Controle → Suas regras**: criar a regra do treino, começar um treino na pulseira e ver que uma mensagem fica só no celular e uma chamada passa; criar a da reunião com um evento daqui a 10 min; escolher uma pessoa e receber uma chamada dela e outra de fora. Ler as linhas de prova depois.
  - Fase 9: conferir execução do lembrete com economia de bateria e notificações revogadas; sessão em repouso com pulseira e interrupções; prévia, paginação e compartilhamento do PDF com dados reais.
  - Etapa Verdade (#54, #56 e o PR de energia e respiração):
    - Sem gravar nada na pulseira: abrir **Hoje → Energia do dia** e comparar com o valor que a pulseira mostra no mesmo horário; conferir dias antigos em semana e mês.
    - Abrir **Sono** em várias noites e ver se aparece **Respiração no sono**. Se não aparecer em nenhuma, exportar o diagnóstico e procurar `Breathing:` (quantas leituras vieram em cada arquivo) e `census` (pacotes `0x0a`). A pulseira pode só enviar isso com **Frequência respiratória durante o sono** ligada.
    - Iniciar na pulseira um treino em lugar fechado e ver se o cartão ao vivo mostra batimentos, calorias e tempo; pausar por mais de 1 min e ver o que o cartão mostra.
  - Etapas Hoje nova, O pulso e Extraordinário (nada confirmado no pulso ainda):
    - **Treino ao vivo:** iniciar um treino na pulseira e olhar a tela de bloqueio e a barra do Samsung: batimentos e tempo devem andar; dispensar o aviso e ver que ele não volta no mesmo treino.
    - **Respirar no escuro:** com a pulseira conectada, ligar a vibração e o modo escuro; anotar o atraso entre a tela e o pulso e se as vibrações curtas (100 ms) são sentidas.
    - **Pergunta no pulso:** criar uma pergunta para daqui a poucos minutos, conferir o aviso na pulseira e responder nela e no celular; anotar quais opções de resposta a pulseira mostra.
    - **Modos de vida:** com um despertador que possa mudar, ligar **Viagem** ou **Plantão**, ver "confirmado" ou "sem resposta", conferir a pulseira, desligar e ver tudo voltar. Repetir desligando o Bluetooth no meio.
    - **Despertador na fita:** em Hoje, segurar o despertador da pulseira, deslizar, conferir a pergunta, gravar, olhar a hora na pulseira e usar **Desfazer**. Repetir com um que toca em vários dias.
    - **Revisão geral de erros (#73):** tocar uma música longa e ver se o tempo na pulseira acompanha o celular; desligar e religar **Conexão em segundo plano** rápido e ver se ela volta; instalar um mostrador e ver se o resultado aparece certo; com o bloqueio do app ligado, pedir uma exportação, sair do app com o pedido aberto, voltar depois de 1 min e ver o bloqueio.
    - **Sentinela de manhã:** ligar em **Descobertas** e contar quantos avisos chegam em duas semanas e quantos fizeram sentido.
    - **Dias lado a lado** e **Explorador** com o histórico real: medir a espera ao abrir 1 ano.
