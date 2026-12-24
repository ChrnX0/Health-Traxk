# Health-Traxk — Guide for AI Agents (Codex & Antigravity)

Android companion app for the **Xiaomi Smart Band 10** built on top of OpenMemeBand (MIT). Health-Traxk is GPL-3.0-only with a Google Play services exception; see `NOTICE` before adding a dependency or third-party code, and keep `docs/licenses/openmemeband-MIT.txt`.
This file keeps Codex, Antigravity, and human contributors aligned on conventions, architecture, and verification.

## Modules

- `:protocol` — Pure Kotlin/JVM module (`explicitApi()`, JVM toolchain 17). Bluetooth framing, crypto, activity/sleep/workout parsers, pure analytics (`SleepBaseline`, `SleepTiming`, `SleepConfidence`, `MorningSummary`, `SleepStageHeartRate`, `SleepRegularity`, `SleepPeriodComparison`, `SleepInterruptions`, `Spo2Histogram`, `RoutineExperiment`, `HeartRateRecovery`, `WorkoutComparison`, `RoutePrivacy`, `AssistantCostEstimate`, `AssistantAnswerComparison`, `SensitiveLockPolicy`, `HealthExportWindow`, `SyncBatteryPolicy`, `SampleQuality`, `TimelineZone`, `MiFitnessImportAudit`, the rule engine `AutomationEngine`/`AutomationRule`/`AutomationLog`/`TriggerTrial`), and unit tests (JUnit 6).
- `:app` — Android app (Kotlin + Jetpack Compose + Material 3 Expressive, `minSdk = 29`, `compileSdk = 37.1`, `targetSdk = 37`). Local SQLite (`HealthStore`), WorkManager workers (`HealthConnectWorker`, `DriveBackupWorker`), encrypted Google Drive backup (`DriveBackup`), AI sleep assistant (`SleepAssistant`), and UI.
- `bandapp/` — QuickApp packages for Smart Band 10 (`nav`, `qr` and `traxk`), bundled into the APK by `tools/build-band-apps.sh`.

## Build & Test

Use JDK 17, Android SDK 37.1, `build-tools;37.0.0`, and Node.js 22:

```bash
bash tools/build-band-apps.sh
./gradlew :protocol:test :app:testDebugUnitTest :app:assembleDebug
```

## Non-negotiable Conventions

1. **Localization (EN + PT-BR parity):** Every new user-visible string MUST be added to both `app/src/main/res/values/` and `app/src/main/res/values-pt-rBR/`. Keep 0 missing keys.
2. **Privacy & secrets:**
   - Never log API keys, auth keys, passwords, OAuth tokens, or raw health exports.
   - `KeyVault` (Android Keystore AES-256-GCM) seals secrets stored on-device. Never include sealed secrets or assistant keys in `AppBackup.PATHS`.
   - `SleepReportExport.withoutDates()` is the default for AI prompts and workspace exports; exact dates require explicit opt-in.
3. **Data provenance & reversibility:**
   - Distinguish measured band values from app estimates and manual adjustments.
   - Manual edits (e.g., sleep start/end adjustments, diary entries) must live separately and preserve the raw synced record untouched.
   - `HealthStore.kt` holds the database, schema and record types; reads and writes live by subject in `HealthStoreRaw`, `HealthStoreDaily`, `HealthStoreSleep`, `HealthStoreWorkouts`, `HealthStoreImport`, `HealthStoreDeletion` and `HealthStoreExternal` (what other apps wrote to Health Connect, never mixed with band data) as extension functions (import them outside the `health` package). A new query goes in its subject's file with a case in `HealthStoreQueriesTest`.
4. **Tests with pure logic:** Put calculation, windowing, confidence, and summary logic in `:protocol` (with `explicitApi()` and JUnit tests) whenever it doesn't depend on Android APIs. Read protobuf fields with `wireFields` (`protocol/wire/WireFields.kt`); don't write another reader.
   - What is usual for the user has one calculation, `PersonalRange`: 42 days, from 7 nights, without the days marked as unusual (`unusualDays`). Take it from `NightHistory.usual`, `usualSleep` or `PersonalRange.counted`; don't average or take a median of past nights on a screen. The bedtime is the exception (`SleepTiming`). Why these numbers: `docs/motor-de-descobertas.md`.
   - Band features take a `BandLink`, not `BandConnection`, so tests can use `FakeBandLink` and virtual time (`runTest`). Only bulk transfers and capabilities (`AppIcons`, `BandFiles`, `BandScreenshots`) need the real class.
5. **Collaboration (Codex + Antigravity):**
   - Work on a dedicated branch and open a PR rather than pushing straight to `main`.
   - Keep commits scoped by phase/feature and note which `docs/brainstorm.md` IDs they address.
   - Before editing shared files (`HealthStore*.kt`, `SleepScreen.kt`, `DataPages.kt`, `strings*.xml`), check `git status` and recent commits so parallel Codex work is preserved.

6. **Look and hierarchy:**
   - The answer comes first, then its chart, then the reason. Method, margins and caveats go in `Explain`; rare tools go in a `FoldGroup`.
   - One hue per subject everywhere: `sleep` violet, `heart` red (HRV and VO₂ too), `move` green (calories, training, energy), `water` blue (steps, oxygen), `energy` amber (stress and "take care"). `sun` and `rose` containers are for warnings, plus the hero of the stress and heart details.
   - Cards are `surfaceContainer` on a tinted `surface`; tiles share `OmbShapes.tile` and align to the start. Figures use `text`; only icons and charts take the hue. `ContrastTest` checks the colours.
   - Text stays whole up to 2× text. A number is glued to its unit with `\u00A0`, in strings and in code, and an hour comes from `timeFormat()` or `dateTimeText()`, which do the same for AM and PM. A figure wider than its column would then break inside the unit, so figures side by side go one a line when they don't fit: `fitSideBySide`, `HeroStats`, `FigureRow`, `BothEnds`, and `AdaptiveFields` for two fields (`TimeFields` for from and until). A button or a switch beside a text goes under it before a word would be split: `TextWithSide`, which `ListRow` and `TabHeader` use. A height that holds text is taken from the letters (`fontSize.toDp()` times the line's proportion), never from `N.sp.toDp()`, which grows less than they do. Keys and codes use `TextStyle.code()`, which adds no hyphen, and dots before a code keep to its line with `\uFEFF` ("…\uFEFF7K2F"). A label has the corners of `OmbShapes.label`: those of `CircleShape` cut the letters of a second line. Names from the user, the band or another app wrap too, with no `maxLines`. A card with a mark or a level beside its title takes `SealedTitle` or `TopWithLevel`. Figures that count while they are seen pass `counting = true` to `fitSideBySide`, or they change places with their digits. Android's bold text has wider letters: `open(bold = true)` in a test. `StringsTest`, `WholeTextsTest` and `EveryScreenTest` check all this, and also that nothing covers a text (`unreadTexts()`); a new screen gets a case in one of the last two, full of long contents. The home-screen widgets have a layout for each shape of room (`HomeWidgets.Shape`), with letters that shrink until the text fits; `WidgetTextsTest` shows them in every size. A notification takes its text through `says()` (`Notices.kt`): without it Android shows one line of it, even once it is opened. Opened, it shows 10 lines at most; closed, its title has room for some 22 letters beside the time on an S25+. `NotificationTextsTest` posts them all and measures them in Android's own layout (`DrawnNotifications.kt`); a new one goes in there with the longest text that it can say.
   - Android draws the app under the keyboard too and, lying down, under the camera and the three buttons at the sides. `AppShell` keeps every tab and page clear of them, so a page adds no `imePadding()` and no side padding for them. A window of its own (another activity, or a `Dialog` with `decorFitsSystemWindows = false`) takes `safeDrawingPadding()`. Anything in a window scrolls: lying down, the phone is 384 dp high or less. Robolectric has neither camera nor keyboard: `CoveredByThePhoneTest` puts them there with `cover()`, and the tour with `lying` and `typing`.
   - A page puts its cards in `TabScreen`, `PushedScreen` or, for one page of a pager, `PageCards`. These keep a page that is at its top there when a card comes in above the others. A `LazyColumn` of its own would hold on to the card that was the first, by its key, and leave the new one out of sight. They also bring a page seen again, after another one or with the phone turned, back to the card that it was showing, although it reads its data again: give a key to every card that comes and goes.
   - Draw every changed screen with `tools/tour/` in light, dark and 1.5× text before opening a PR.

## Current Product Context

- **Start here when resuming in Codex:** see `docs/handoff-codex.md` for the full state, backup exclusion list, test conventions, next priorities, and hardware-only checklist.
- See `docs/brainstorm.md` for the 108-item roadmap.
- See `docs/compatibilidade.md` for competitor parity targets and hardware validation checklists.
- See `docs/auditoria.md` for known audit findings and verification status.
- Completed feature areas on `main`:
  - Phase 1: Reliability, `AGENTS.md`, `:app` unit tests, Drive backup hardening, Health Connect per-type status matrix (009, 064).
  - Phase 2: Sleep confidence/coverage (020), 10-second morning diary (023), reversible manual sleep boundary adjustment (022).
  - Phase 3: Optional Keystore vault for AI API keys (046), local AI send audit log (054), verifiable local morning summary (037, 045).
  - Phase 4: HR by sleep stage (031), weekday vs. weekend sleep regularity (024), route endpoint masking helper (061).
  - Phase 5: Route privacy toggle (061), HR recovery after workouts (032), 24h sleep total (021), period comparison logic (027), AI cost estimate (048), connection history store (008), morning notification helper (081).
  - Phase 6: Connection history UI (008), opt-in morning notification + Settings toggle (081), 4-week sleep comparison card (027), configurable route trim radius & saved privacy zones (061), `OutlinedSecureTextField` migration, editable AI payload preview & metadata stripping (049).
  - Phase 7: Pure analytics (`SleepInterruptions`, `Spo2Histogram`, `RoutineExperiment`, `WorkoutComparison`), visible sync queue & reconnect diagnostics (001, 004), interruptions/SpO₂ histogram/factor comparison/atypical filter/TalkBack summaries (026, 030, 038–041, 077), workout comparison card (058), granular local deletion (088).
  - Phase 8 (PR #10): Pure helpers (`SyncBatteryPolicy`, `SampleQuality`, `TimelineZone`, `MiFitnessImportAudit`), battery-adaptive sync toggle & deferred status (006), non-destructive sample quality indicators in `ReadingCoverageCard` (013), origin-vs-local timezone toggle for sleep/nap/workout timelines (015), dry-run Mi Fitness import audit & preview card (018).
  - Phase 10 (PR #17): optional comparison of two AI providers with the same question and reviewed payload, per-provider authorization and a local word-overlap comparison (`AssistantAnswerComparison`, 053); optional biometric/screen-lock gate on app open and before exports (`SensitiveLock`, `SensitiveLockPolicy`, 085). `shared_prefs/sensitive_lock.xml` stays out of `AppBackup.PATHS`.
  - Data safety (after phase 10): `HealthStore.rebuild` re-reads the raw files in one transaction and keeps imported history (`HealthRebuild`); deletions also remove the raw files and are remembered in `deleted_records` (schema 7, 088). Database tests: `HealthStoreTest` (Robolectric).
  - Control stage: every app and band setting is one `ControlItem` in `ui/control/ControlCatalog.kt`, listed once in the Control tab and found by its search (`ControlSearch`, words in `strings_control.xml`). `SettingMemory` remembers the last value read, how each change ended and the change history; `GoalSync` keeps the app's and the band's goals together. Settings the band refuses only show up in the search, with the reason. A setting that does nothing without an Android permission gets `blocked` (`Access` in `AlertsCommon.kt`), so its row says what is missing instead of "On".
  - Rules stage: `protocol/rules/AutomationEngine` decides, `features/Automations` feeds it signals and keeps the rules and their log, and `ui/rules/` shows each rule as a sentence. A trigger the band hasn't been seen sending goes in `AutomationProof.NEEDS_TRIAL`: it is only written down until `TriggerTrial` trusts it. Rules never write to the band, and logs carry kinds of rules, never names. When in doubt an alert goes through.
  - New screens stage: a screen opens with a conclusion, then the number, then why, each beside the user's own normal. Ribbons are read through `ui/ribbon/RibbonSource` and drawn with `drawRibbon`; a gap in the readings stays a gap. `NewScreensRenderTest` and `NewTodayRenderTest` draw them with made-up data, and CI keeps the pictures as `rendered-screens`.
  - Wrist stage: `WristClock` (questions), `LifeModeSwitch` (alarms and sensor profile, put back when the mode ends) and dragging the alarm on Today's ribbon write to the band only after the user asks, confirm by reading it back, and stay marked as being tested until section 5 of the handoff is done.
  - Phase 9 (merged via PR #11): opt-in wind-down reminder and local comparison of sleep starts (025); one-minute resting observation with explicit posture and separately saved summary (033); selectable sleep/workout PDF with exact text preview and manual sharing (036, 107). Real-device verification is pending; received updates lack independent sensor timestamps and may repeat the same reading.
- Releases: `.github/workflows/publish-apk.yml` publishes rolling prerelease `latest-debug` (`Health-Traxk-debug.apk` + `SHA256SUMS.txt`) on pushes to `main`.
