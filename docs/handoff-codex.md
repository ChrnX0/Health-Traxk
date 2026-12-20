# Nota de passagem para o Codex — Health-Traxk

Última atualização: 20/12/2026 (base `main` no commit `d8e66ab`, PRs #1–#9 mesclados; Fase 8 no **PR #10**, aberto com CI verde).

Este documento resume o estado atual do repositório após o ciclo de desenvolvimento das Fases 1–8 (Fase 8 no PR #10) para facilitar a retomada contínua no **Codex**.

## 1. Resumo executivo e estado atual

- **Branch principal (`main`):** limpa, sincronizada no commit `d8e66ab` e com todos os PRs **#1 a #9** mesclados e CI verde (`Android` e `Publish APK`).
- **PR em aberto (Fase 8):** [`#10`](https://github.com/ChrnX0/Health-Traxk/pull/10) (`feat/phase-8-reliability-quality-tz-import` → `main`), CI verde (`2m40s` e `3m3s`), commits iniciais `767b4b1`, `020472f`, `125f182` (itens `006`, `013`, `015`, `018`).
- **Fase 9 em desenvolvimento:** branch baseada no commit `14d28c2` do PR #10; a mesclagem do PR #10 continua pendente. A branch adiciona lembrete e comparação de início do sono (025), observação em repouso (033) e PDF com prévia (036/107). Nenhuma destas funções foi validada na pulseira.
- **Conferência no emulador Android 15:** permissão, horário e desativação do lembrete; bloqueio da sessão de repouso sem conexão; seleção e prévia de relatórios vazios de 7 e 30 dias; geração do PDF e prévia de impressão de uma página, sem envio a destinatários. A execução efetiva agendada, a coleta real e PDFs com várias páginas permanecem pendentes.
- **CI da Fase 9:** o workflow Android também confere paridade EN/PT-BR e executa lint, publicando o relatório de lint como artefato quando disponível. Ele roda em PRs e em pushes para `main`, evitando duplicar execuções em branches com PR. O resultado remoto deve ser conferido no PR.
- **Download automático do APK:** [`.github/workflows/publish-apk.yml`](../.github/workflows/publish-apk.yml) publica automaticamente a prerelease móvel `latest-debug` a cada push na `main`:
  - APK: `https://github.com/ChrnX0/Health-Traxk/releases/download/latest-debug/Health-Traxk-debug.apk`
  - Release e checksums (`SHA256SUMS.txt`): `https://github.com/ChrnX0/Health-Traxk/releases/tag/latest-debug`
  - Última publicação validada em `main` (`d8e66ab`): run `50611169912` (o merge do PR `#10` publicará automaticamente um novo APK `latest-debug`).
- **Testes base (no PR #10):** `:protocol:test` (`339` testes, `0` falhas/erros/ignorados) e `:app:testDebugUnitTest` (`11` testes, `0` falhas/erros/ignorados).
- **Localização (EN + PT-BR):** `2255/2255` chaves em paridade (`0` faltando, `0` sobrando).
- **Segurança de campos de senha:** `0` ocorrências restantes de `PasswordVisualTransformation` (migrado para `OutlinedSecureTextField` + `TextFieldState`).
- **Branch antiga `apk-downloads`:** mantida apenas como histórico de referência; os links do `README.md` já apontam para o GitHub Releases.

## 2. O que foi implementado (Fases 1 a 8)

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
| 8 | #10 (aberto) | 006, 013, 015, 018 | Política e analíticos puros + testes em `:protocol`: `SyncBatteryPolicy`, `SampleQuality`, `TimelineZone`, `MiFitnessImportAudit`. Em `:app`: sincronização adaptada à bateria com toggle em `ConnectionPage.kt` e aviso de adiados em `TodayScreen.kt` (`ActivitySyncer.kt`, `HealthViewModel.kt`); indicadores não destrutivos de leituras isoladas/horas esparsas e maior lacuna em `ReadingCoverageCard` (`MetricDetailScreen.kt`); alternância entre fuso de origem (padrão em viagens) e horário local atual via `TimelineZoneToggleCard` em `SleepScreen.kt`, `SleepAdjustSheet` e `WorkoutDetailScreen.kt`; auditoria/prévia sem escrita (`HealthStore.readImportAuditSnapshot`, `minuteFieldMasks`, `MiFitnessImport.audit`/`confirmImport`/`cancelAudit`) e cartão `ImportAuditCard` em `DataPages.kt`. |
| CI/Docs | #1, #8, #9 | — | Merge do bump Dependabot `cross-spawn` em `bandapp/qr` (#1); `npm audit fix` seguro (sem `--force`) em `bandapp/nav` (#8); criação de `.github/workflows/publish-apk.yml`; atualização de `README.md`, `AGENTS.md`, `docs/auditoria.md` e criação de `docs/handoff-codex.md` (#9). |

## 3. Convenções, ambiente e armadilhas

- **Toolchain:** JDK 17 (`openjdk-17-jdk-headless`), Android SDK `platforms;android-37.1`, `build-tools;37.0.0`, Node.js 22.
- **Comandos de verificação obrigatórios antes de PR:**
  ```bash
  bash tools/build-band-apps.sh
  ./gradlew :protocol:test :app:testDebugUnitTest :app:assembleDebug --console=plain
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
- **`:app` unit tests usam JUnit Jupiter:** importe `org.junit.jupiter.api.Test` e `org.junit.jupiter.api.Assertions.*` (não `kotlin.test.Test`). Testes existentes: `AppBackupPolicyTest`, `MiFitnessAuditFlowTest`, `SleepAssistantTest`, `SleepReportExportTest`, `RouteExportPrivacyTest`.
- **Arquivos que DEVEM ficar fora de `AppBackup.PATHS` (privacidade/segredos):**
  - `shared_prefs/drive_backup.xml`
  - `shared_prefs/assistant_vault.xml`
  - `files/assistant_log.json`
  - `files/connection_history.json`
  - `files/route_privacy.json`
  - `shared_prefs/morning_notification.xml`
  - `shared_prefs/resting_session.xml`
  - `shared_prefs/bedtime_reminder.xml`
  - (Somente `files/sleep_diary.json` e `files/sleep_adjustments.json` entram no backup junto com `health.db` e preferências permitidas, incluindo `shared_prefs/activity_sync.xml`.)
- **Compose Material 3:** use `OutlinedSecureTextField` + `TextFieldState` + `TextObfuscationMode.Hidden` para senhas e chaves de API (`OutlinedSecureTextField` não aceita `singleLine` nem `value`/`onValueChange`).
- **XML Android:** escape apóstrofo como `\'` e cifrão literal como `\$`. Use `%` simples em strings sem placeholders (ex.: `20%`) e `%%` apenas em strings formatadas com `%1$...`.
- **Dependências npm em `bandapp/`:** após PR #1 e PR #8, tanto `bandapp/nav` quanto `bandapp/qr` têm `26` alertas transitivos (`2` críticos, `11` altos, `10` moderados, `3` baixos) vindos de `devDependencies` do `aiot-toolkit` usadas apenas em tempo de build para gerar `omb-nav.rpk` (24K) e `omb-qr.rpk` (19K) — não entram no APK. Não rode `npm audit fix --force` sem revalidar `bash tools/build-band-apps.sh`.
- **Fluxo Git:** trabalhe sempre em branch dedicada + PR para `main`, mantenha strings de fase em `strings_phases.xml` (EN + PT-BR) e preserve `SleepReportExport.withoutDates()` como padrão para envios de IA.

## 4. Próximos passos recomendados para o Codex (sem hardware)

Ordem sugerida dentro das ideias restantes de [`docs/brainstorm.md`](brainstorm.md):

1. ~~**Confiabilidade e dados:** `006`, `013`, `015`, `018`~~ (implementados na Fase 8 — PR #10 aberto com CI verde; mesclar antes de iniciar o próximo bloco).
2. **Sono e saúde (Fase 9 em desenvolvimento):** `025` oferece lembrete opcional sujeito aos atrasos do Android e compara duas janelas de sete dias; `033` guarda só a última observação e conta até uma atualização recebida por segundo, não amostras independentes; `036`/`107` oferece 7 ou 30 dias, seções de sono e treinos, seleção de noites, contexto opcional, prévia e compartilhamento manual. O PDF considera até 100 treinos e não inclui seleção de amostras individuais de sensores; faltam testes em dispositivo, incluindo impressão, acessibilidade e cenários reais.
3. **IA e privacidade:** `053` (comparação opcional entre dois provedores), `085` (bloqueio biométrico/credencial do Android).
4. **Treinos e experiência diária:** `055` (fila de treinos sugeridos), `056` (zonas de FC configuráveis por esporte), `060`/`063` (calendário de treino e registro de força), `073` (tela Hoje personalizável), `080` (widgets de bateria/sono com privacidade).
5. **Manutenção menor de CI:** atualizar `actions/setup-java@v4` → `v5` e actions ainda em Node 20 (`actions/checkout`, `actions/setup-node`, `gradle/actions/setup-gradle`) em `.github/workflows/android.yml` e `publish-apk.yml` quando conveniente.

## 5. Pendências exclusivas do usuário (hardware / credenciais)

- Os APKs publicados recebem um `versionCode` crescente do workflow e mostram o commit curto no nome da versão. Para validar a instalação, confira a versão nas informações do app no Android e compare com a release.
- Preservar uma cópia privada da chave de assinatura do Dell. O secret `OMB_DEBUG_KEYSTORE_BASE64` está configurado e a publicação verifica a impressão digital do certificado antes de disponibilizar um APK. Para instalações antigas assinadas por um runner temporário, exportar os dados no app antigo antes de migrar para a assinatura fixa. Testar a atualização por cima de uma instalação com a chave fixa e conferir o cadastro OAuth com esse certificado.
- Validar com a **Xiaomi Smart Band 10** real:
  - Reconexão em segundo plano / tela bloqueada e perda de alcance.
  - Sincronização adaptada à bateria (`006`) com bateria da pulseira/celular ≤ 20%, confirmando que arquivos adiados não recebem `ack` e sincronizam após recarga.
  - Paridade de métricas, qualidade das amostras (`013`) e cobertura contra o Mi Fitness.
  - Sessões reais de viagem com fuso diferente (`015`) no sono, cochilos e treinos.
  - Auditoria e confirmação com um ZIP cifrado real exportado do Mi Fitness (`018`).
  - Instalação e uso dos miniapps `.rpk` (`omb-nav.rpk` e `omb-qr.rpk`).
  - Revogação, nova concessão, relógio atrasado e deduplicação no Health Connect.
  - Restauração do backup cifrado do Google Drive em outro aparelho.
  - Limites, modelos e erros reais dos provedores de IA com chaves válidas.
  - Revisão visual em temas claro/escuro, fonte ampliada e TalkBack em todas as telas novas.
  - Fase 9: conferir execução do lembrete com economia de bateria e notificações revogadas; sessão em repouso com pulseira e interrupções; prévia, paginação e compartilhamento do PDF com dados reais.
