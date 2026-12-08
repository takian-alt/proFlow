# Day-in-Flow Autopilot & Bio-Wellness Assistant — Design Specification

**Date:** 2026-12-08  
**Status:** Ready for CEO Approval (Builder Check Completed)  
**Scope:** Project (Approach A — Strangler-Fig domain engines, Room `v32 -> v33` migration, Day-1 retention & Flow-transition fixes, Flow Front-Door Presets, `ToolsSheet` Bio/Flow Calculator Hub, Offline-first 1-tap AI Coaching)

---

## 1. Intent & Why

Two core problems drive this design:

1. **Daily app usage is too low:** New and unorganized users hit a blocking Day-1 onboarding gauntlet (`POST_NOTIFICATIONS` before value in `MainActivity.kt`, back-to-back Yearly/Weekly `TopGoalsRefillCard` gates, and `NewChapterCard`), then land on task-starved dead ends (`FreeFlowHeroCard` in `FlowScreenV2.kt`, silent `DailyPlanWorker`/`StreakCheckWorker` in `NotificationWorker.kt`, and actionless `"No active tasks"` home widgets), while fast daily relief (`SmartAssistantBriefEngine.kt`) sits buried in Vault.
2. **The app breaks its own "in-flow" promise:** Starting focus triggers `UpgradedWoopPromptSheet` (`woopEnabled = true` in `UserPreferencesDataStore.kt`), finishing a task stacks up to three consecutive modals (`AffordanceRating` → 180s `DecompressionZone` → `CompletionCelebration`) in `FocusScreenV2.kt`, three divergent "Next Task" rankers pick inconsistent tasks (`FocusViewModelV2.findNextActionableTask`, `MainActivity.resolveDefaultFocusTask`, `NextUpMlEngine`), `AutonomyNudgeWorker` leaks notifications mid-session, `HyperFocusManager` `strictLock` blocks `requestManualDeactivate()` on completion, and pausing/exiting Focus unleashes queued check-in popups mid-momentum.

The CEO's vision—**smart presets for physical/psychological health, interactive calculations, and AI analytics & advice**, all serving the **OG goal of keeping the user's day effortlessly in flow**—must be achieved **with zero feature deletions**.

---

## 2. Goals, Non-Goals & Anti-Goals

### Goals
1. **Zero Feature Deletions:** Preserve all 8 `CheckInLogType` timed popups (kept default-ON for accurate physiological timestamps and individually toggleable in `SmartAssistantCheckInSettingsSection`), WOOP, Affordance Rating, Decompression Zone, Celebration, HyperFocus, Soundscapes, and all 10 existing `ToolsSheet` routes.
2. **Fix Day-1 Retention & 0-Task Pull (Slice 1):** Make `neuroFlow` immediately useful before a user types a single task—via a calm Day-1 entry, 1-tap starter Rhythm Preset in onboarding, and task-free Morning Wave Brief / Widget launch.
3. **Seamless Day-in-Flow Execution (Slice 1):** Unify the "Next Task" ranker across Flow, Focus, `MainActivity`, and widgets; mute mid-focus task nudges and queued popups across active **Flow Chains**; swap chained tasks in-place inside `FocusViewModelV2` so audio never drops; and smoothly defer repetitive transition modals to ultradian wave boundaries.
4. **Health, Psychological & Flow Rhythm Presets (Slice 2):** Ship **4 Core Rhythm Presets** (*Deep Flow*, *Balanced Health & Flow*, *Overwhelmed / Low-Will Rescue*, *Sleep & Recovery Repair*) + **Auto-Custom** + **User-Created Preset Profiles** persisted in Room (`v33`), surfaced through a calm **Rhythm & Daily Wave Card** replacing `SlimCircadianEnergyPill` at the top of `FlowScreenV2`.
5. **Interactive Bio & Flow Calculator Hub (Slice 2):** Elevate existing Borbély, burnout, stimulant-cutoff, hydration, and planning-realism math into a dedicated `ToolsSheet` calculator hub (extending `SimulateLeversPopupContent`) with 1-tap today-only plan adjustments, fixing existing `applySimulationToPlan()` caffeine bugs, and displaying clear non-medical estimate disclaimers.
6. **1-Tap Actionable AI & Post-Win BYOK (Slice 3):** Turn Vault Brief & Weekly Friction Audit insights into deterministic 1-tap execution actions offline, fix existing `useAi` gating gaps in `GeminiAiOnlineService.kt`, enhance `GoalBreakdownEngine.kt` when BYOK is set, and show an optional post-win BYOK Gemini prompt rather than blocking Day 1.

### Non-Goals
- Generic lifestyle/body trackers outside physical & psychological flow (no BMI/BMR/calorie/macro tracking, no personal finance/expense calculators, no open-ended AI chat tab).
- Replacing live `PassiveSleepSyncManager.kt` abstractions with a new Health Connect SDK integration in this spec (keep existing `SleepTelemetryRepository` contract and clearly label projected bio curves as *model estimates* when telemetry is unverified).
- Adding a 5th bottom-navigation tab (stay strictly inside the 4-hub `NavHubsV2` shell: `Flow`, `Plan`, `Goals`, `Vault`).

### Anti-Goals (Failure Modes to Prevent)
- **Deleting or hiding existing controls:** Never remove any of the 8 `CheckInLogType` entries or Settings switches; built-in presets must never silently turn off any of the 8 check-ins; never bundle/delay check-ins in a way that ruins meal/caffeine timestamp accuracy.
- **Cluttering Flow:** Never stack extra permanent toolbars, multi-field calculator forms, or nagging AI chat cards onto `FlowScreenV2`.
- **Day-1 API Key Wall:** Never require or block onboarding on a Google Gemini API key (`AGENTS.md` pure BYOK + seamless offline degradation invariant).
- **Medical / Clinical Overreach:** Never present pharmacokinetic stimulant decay (`PRESCRIPTION_STIMULANT_IR`/`XR`), sleep debt, or burnout metrics as medical advice or medication dosing guidance.

---

## 3. Architectural Constraints

- **Strangler-Fig Refactoring (`AGENTS.md`):** Do not bloat `FlowViewModelV2.kt` (2,911 LOC), `FocusViewModelV2.kt` (2,270 LOC), or `FlowBioQuickPopups.kt` (2,140 LOC). Extract cohesive pure-Kotlin domain engines (`UnifiedNextActionSelector`, `FlowPresetEngine`, `BioFlowCalculatorEngine`) with dedicated unit tests.
- **DataStore Scalar Freeze (`ADR-004`):** `UserPreferencesDataStore` holds scalar primitives and existing scalar JSON preferences only. New structured **User-Created Preset Profiles** belong in Room (`NeuroFlowDatabase`, `version = 32 -> 33`, `MIGRATION_32_33`) with full `CloudBackupManager`, `FirestoreBackupRepository`, and `DatabaseCleaner` parity (auto-reseeding built-in presets if `DatabaseCleaner.clearAllTables()` runs).
- **AI Invariants (`AGENTS.md`, `ADR-010`, `ADR-011`):** Online AI uses `gemini-flash-latest` via pure user BYOK (`UserPreferences.geminiApiKey`), 20-min TTL caching, 60s `429` backoff, single bundled prompts, and 100% deterministic local heuristic fallback.
- **UI & Accessibility (`ADR-039`):** Mobile-first 360dp–412dp layouts, zero horizontal overflow, >= 48dp touch targets, `NeuroFlowThemeV2` / `NeuroFlowPaletteV2` color tokens.
- **Memory & Build Safety (`AGENTS.md`):** Host RAM ~7.4 GB; run builds/tests exclusively via `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1`.

---

## 4. Approaches Considered

| Approach | Summary | Trade-offs | Decision |
| :--- | :--- | :--- | :--- |
| **Approach A: Strangler-Fig Domain Engines + Retention-First Vertical Slices (Room v33)** | Extract `UnifiedNextActionSelector`, `FlowPresetEngine`, `BioFlowCalculatorEngine`; store custom presets in Room `v33`; ship **Slice 1 (Retention & Flow Continuity)** → **Slice 2 (Presets Front-Door & `ToolsSheet` Calculators)** → **Slice 3 (Actionable AI & Post-Win BYOK)**. | Requires `MIGRATION_32_33` and wiring clean domain engines upfront, **but** respects `ADR-004`, keeps large ViewModels maintainable, and solves low Day-1 usage & flow breaks immediately in Slice 1. | **CHOSEN** |
| **Approach B: Strangler-Fig Domain Engines, Presets & Calculators First** | Same Room `v33` + domain architecture, but build Presets & Calculators before fixing onboarding gates, 0-task retention, and Focus transitions. | Shows new presets/calculators earlier, **but** leaves Day-1 users hitting the onboarding gauntlet and transition walls first. | Rejected |
| **Approach C: In-Place ViewModel Extension + Scalar JSON Profiles** | Keep Room at `v32`, serialize custom preset profiles in DataStore JSON, and extend `FlowViewModelV2`/`FocusViewModelV2` directly. | Skips Room migration, **but** pushes complex structured objects into DataStore (`ADR-004` pressure) and bloats 2,200–2,900 LOC ViewModels. | Rejected |

---

## 5. Detailed Design

### Slice 1 — Day-1 Retention & Seamless Day-in-Flow Continuity

#### 5.1.1 Calm Day-1 Onboarding & Deferred Interruptions (`MainActivity.kt`, `OnboardingScreen.kt`, `ProactiveCheckInCoordinator.kt`)
- **Defer Blocking Gates Past First Win (`[Author Call]` triggers & migration):**
  - Add scalar tracking in `UserPreferencesDataStore`: `onboardingCompletedAtMillis: Long = 0L`, `firstWinCompleted: Boolean = false`.
  - **`[Author Call]` `firstWinCompleted` triggers & existing-user migration:** Set `firstWinCompleted = true` whenever the user completes any `TaskEntity`, completes a 2m Quick Flow (`TASK_UNTRACKED_FOCUS`), or completes a Bio Booster. For returning users (`onboardingCompleted == true` or existing logged sessions on upgrade), migrate/initialize `firstWinCompleted = true` so returning users are never downgraded.
  - In `MainActivity.kt`, suppress `TopGoalsRefillCard` (Yearly/Weekly) and `NewChapterCard` on launch until `firstWinCompleted == true`. **Day-2 Calm Launch (CEO Decision):** Even on Day 2+, if `firstWinCompleted == false`, keep cold app launches calm and non-blocking—surface unresolved Goal Refills passively inside `Goals` / `Plan` instead of popping blocking launch cards.
  - Move `POST_NOTIFICATIONS` permission out of `MainActivity.onCreate` into a soft pre-primer shown right after `firstWinCompleted == true` (including when the user tapped `Skip` in onboarding).
- **Starter Preset & `Skip` Fallback in `OnboardingScreen.kt`:**
  - Add an optional 1-tap **Starter Rhythm Preset** step at the end of `OnboardingScreen` (pre-highlighting *Balanced Health & Flow*). **`[Author Call]`:** If the user taps `Skip` on step 0 (`OnboardingScreen.kt:101-106`), default `activePresetId = "preset_balanced_health"` and record `onboardingCompletedAtMillis = nowMillis`.
- **Day-1 Pre-Onboarding Check-In Guard:**
  - In `ProactiveCheckInCoordinator.evaluateMissedCheckInCatchUp`, ignore any check-in window whose `effectiveEnd` closed *before* `onboardingCompletedAtMillis` on the user's install day (`epochDay` matching `onboardingCompletedAtMillis`), eliminating retroactive afternoon Day-1 catch-up ambushes while keeping all 8 timed check-ins active going forward.

#### 5.1.2 Task-Free Daily Pull (Flow, Morning Notification & Widgets)
- **`FlowScreenV2.kt` (`0` Active Tasks):** Upgrade `FreeFlowHeroCard` alongside the **Rhythm & Daily Wave Card** (see 5.2.2) with immediate 1-tap **"Start 2m Quick Flow"**, **"Apply Bio Booster"**, or **"Add 1 Task"** actions so Day-1 / unorganized users get instant payoff.
- **`NotificationWorker.kt` (`DailyPlanWorker`, `StreakCheckWorker`):**
  - When `topTasks.isEmpty()`, `DailyPlanWorker` emits a helpful **Morning Wave Brief** notification (predicted peak window + active Rhythm Preset + 1-tap open to Flow/Booster) instead of returning silently.
  - When `dailyStreak == 0`, `StreakCheckWorker` emits a gentle, non-guilt recovery/kickoff prompt (capped and respecting quiet/notification settings) rather than returning silently.
  - Guard `NeuroFlowApplication.scheduleNotificationWorkers` against unnecessary `CANCEL_AND_REENQUEUE` initial-delay resets when unrelated preferences change.
- **Home Widgets (`FocusWidgetProvider.kt`, `NextActionWidgetProvider.kt`):**
  - When `topTask == null`, instead of hiding controls behind `"No active tasks"`, render the active Rhythm Preset name, live energy phase / next peak window, and a 1-tap **"Quick Flow (2m)"** or **"Pick Preset / Booster"** deep-link button.

#### 5.1.3 Unified Next-Task Brain (`UnifiedNextActionSelector`)
- Extract a single pure-Kotlin `UnifiedNextActionSelector` domain service combining `NextUpMlEngine`, `TaskSchedulerService`, `CircadianSnapshot`, and `WillpowerMood` (preserving `NextUpMlEngine` context affinity and `2m Doorway` recommendations).
- **`[Author Call]` Task filtering & Widget context fallback:** `UnifiedNextActionSelector` consistently applies `isSchedulableUserTask()` (fixing `MainActivity.resolveDefaultFocusTask` not filtering out `TaskEntity.TASK_UNTRACKED_FOCUS`) and honors `activeWorkContextPreset`, falling back cleanly to the 0-task `Quick Flow (2m)` widget/hero state if all tasks are context-filtered out.
- Wire `FlowViewModelV2`, `FocusViewModelV2.findNextActionableTask`, `MainActivity.resolveDefaultFocusTask`, and `FocusWidgetUpdateWorker` to `UnifiedNextActionSelector`.

#### 5.1.4 Flow-Protected Transitions & Active Flow Chains (`FocusViewModelV2.kt`, `FocusScreenV2.kt`, `AutonomyNudgeWorker.kt`, `SmartAssistantViewModel.kt`, `HyperFocusManager.kt`)
- **Zero Deletions, Smarter Timing:** Keep `woopEnabled`, `AffordanceRating`, `DecompressionZone`, `CompletionCelebration`, and all 8 `CheckInLogType` popups intact and individually toggleable in Settings.
- **In-Place Flow Chain Execution (`[Author Call]`):**
  - Avoid tearing down `FocusViewModelV2` via `NeuroFlowAppV2.kt`'s `popUpTo(inclusive = true)` (`578-592`) during `onNavigateToNextTask`. Support swapping `taskId` **in-place** inside `FocusViewModelV2` during an active Flow Chain so `NeuralSoundscapePlayer` playback and wave cumulative minutes continue smoothly with zero audio teardown.
  - **`[Author Call]` Wave Ceiling Math:** Enforce the active Flow Chain ceiling using raw cumulative focus minutes in the current wave (`<= preset.ultradianWaveMinutes`), while surfacing `BurnoutGuardEngine` risk alerts at wave boundaries.
  - **Flow Glide Banner & Unattended Countdown (CEO Decisions):**
    - When a user completes Task A with another matched task ready inside the same ultradian wave, suppress the 3-modal stack (`AffordanceRating` → `DecompressionZone` → `CompletionCelebration` dialog) and show a **5-second inline Flow Glide banner** (`"Task Done · Up Next: <Task B>"` with `[Start Now]`, `[Pause & Reflect]`, `[1m Breath]`).
    - When the 5-second countdown expires without user input, **load Task B paused/ready** (preventing phantom focus minutes if the user stepped away) so starting takes 1 tap.
    - **Defer `AffordanceRating` and `DecompressionZone` to wave end** (or when the user taps `[Pause & Reflect]` / exits the Flow Chain). If `woopOnEveryTask == false` while `prefs.woopEnabled == true`, **`[Author Call]`** keeps WOOP **pull-only** via the focus WOOP chip rather than blocking task start (`woopOnEveryTask = true` restores per-task WOOP prompts).
    - **`[Author Call]` Settings override:** Users can toggle `flowChainAutoContinueEnabled` (default `true`) off in Settings to immediately get the legacy per-task sheets.
- **Wave-Scoped HyperFocus Continuity (CEO Decision):**
  - Extend `HyperFocusManager` / `FocusViewModelV2` so when a preset has `autoShieldHyperFocus = true` and `flowChainEnabled = true`, HyperFocus arms for the **full `ultradianWaveMinutes` wave** (not torn down inside `completeTask()` across chained tasks) and **cleanly auto-unlocks when the wave ends**, including when `preferredStrictLock == true` (via a wave-completion system unlock token rather than failing `requestManualDeactivate()`).
  - If Accessibility or Allowlist permissions are **not** granted yet when Focus starts, **launch Focus normally without app blocking** (non-blocking graceful fallback; never block Flow entry with `FocusHyperFocusSetupSheet` or `PermissionSetupScreen`).
- **Mid-Flow Nudge & 7-Channel Popup Shield:**
  - Fix `AutonomyNudgeWorker.kt` to check `FocusService.activeSession` (and active HyperFocus / Flow Chain state) and skip/defer task notifications during active focus—matching `ProactiveWellnessNudgeWorker`.
  - **`[Author Call]` 7-Channel Hold & Flush Rule:** Update `SmartAssistantViewModel.kt` so all 7 overlay channels (`dueCheckInProposal`, `missedCheckInsProposal`, `dueProtectedSlot`, `activeGapCatchUp`, `activeRestCheckIn`, `activeEnergyBoosterNudge`, `activeWellnessNudge`) remain held not only while `isFocusRunning == true`, but also during active Flow Chain transitions and short pauses (`<= 5 minutes` pause grace), flushing held check-ins promptly when the wave finishes, a pause exceeds 5 minutes, or the user navigates back to `FlowScreenV2`.

---

### Slice 2 — Rhythm Presets, Room `v33`, & `ToolsSheet` Bio/Flow Calculator Hub

#### 5.2.1 Data Model & Room `v32 -> v33` (`FlowPresetEntity`, `ProtectedSlotEntity`, `FlowPresetEngine`)
Bump `NeuroFlowDatabase` from `version = 32` to `version = 33` with non-destructive `MIGRATION_32_33` and full `CloudBackupManager`, `FirestoreBackupRepository`, and `DatabaseCleaner` parity (automatically re-seeding the 4 built-in presets after `DatabaseCleaner.clearAllTables()`).

- **New Room Table `flow_presets` (`FlowPresetEntity`):**
  - `id: String` (PK — fixed IDs for 4 built-ins: `"preset_deep_flow"`, `"preset_balanced_health"`, `"preset_low_will_rescue"`, `"preset_sleep_repair"`; UUIDs for user-created profiles)
  - `name: String`, `subtitle: String`, `isBuiltIn: Boolean`
  - `soundscapeType: String?` (optional auto-armed `SoundscapeType` on focus start)
  - `autoShieldHyperFocus: Boolean`
  - `flowChainEnabled: Boolean` (wave-boundary modals vs. per-task modals)
  - `woopOnEveryTask: Boolean` (false = pull-only; true = per-task)
  - `ultradianWaveMinutes: Int` (`90`, `60`, `45`, `50`)
  - `recoveryBreakMinutes: Int` (`15`, `10`, `15`, `20`)
  - `burnoutBufferWeight: Float` (scales `BurnoutGuardEngine` reserve)
  - `caffeineCutoffHoursBeforeBed: Int` (`8`, `9`, `9`, `10`)
  - `hydrationTargetCups: Int` (`10`, `11`, `9`, `10` — **`[Author Call]`**: cup-based at standard `250 ml/cup` against existing `todayHydrationCount`, avoiding DataStore storage format changes while rendering `mL` + cups in UI)
  - `protectedSlotsJson: String` (template blocks mapped to `ProtectedTimeSlot`—e.g., sunlight walk, meals, mindfulness/sigh, wind-down)
  - `checkInOverrideMaskJson: String?` (**CEO Decision:** strictly `null` for all 4 built-in presets so all 8 check-ins stay ON by default; user-created custom presets may optionally store per-type enable/window overrides)
  - `sortOrder: Int`, `createdAtMillis: Long`, `updatedAtMillis: Long`
- **Preset-Tagged `ProtectedTimeSlot` & `ProtectedSlotEntity` (`[Author Call]`):**
  - Add nullable `originPresetId: String? = null` to `ProtectedTimeSlot` (DataStore JSON) and `origin_preset_id` column to `ProtectedSlotEntity` (plus missing `category`, `recoveryBufferMinutes`, `dateMillis` sync parity in `ProtectedSlotEntity` / `CloudBackupManager` if preset swaps touch Room slots). Switching presets replaces/updates only slots matching the prior preset's `originPresetId` and leaves user-created manual slots untouched.
  - Allow preset and coaching recovery reset blocks (`ADD_PROTECTED_RESET(10m)`) down to **`10..360` minutes** (`ProtectedSlotBottomSheet.kt` manual floor relaxed or bypassed for preset/coaching resets), and let `DailyBlueprintOrchestrator.kt:643` read `recoveryBreakMinutes` (`10..30m`) instead of hard-clamping `.coerceIn(15, 20)`.
- **Write-Through Mapping & Auto-Custom Tracking (`[Author Call]`):**
  - Scalar pointer in `UserPreferencesDataStore` (`ADR-004`): `activePresetId: String = "preset_balanced_health"`, `isPresetCustomized: Boolean = false`, plus scalar backing fields for preset knobs lacking Settings persistence (`activeSoundscapeType`, `autoShieldHyperFocus`, `flowChainAutoContinueEnabled`, `caffeineCutoffHoursBeforeBed`, `hydrationTargetCount`).
  - Applying a preset **writes through** to mapped `UserPreferences` fields (`flowChainAutoContinueEnabled`, `woopEnabled`/per-task setting, `focusBreakThresholdMinutes` from `ultradianWaveMinutes`—leaving `FocusTimerModeV2`/`defaultPomodoroMinutes` sprint lengths untouched—`defaultBreakMinutes` from `recoveryBreakMinutes`, `autoShieldHyperFocus`, `activeSoundscapeType`, `hydrationTargetCount`, `caffeineCutoffHoursBeforeBed`, and preset-owned `ProtectedTimeSlot`s), and sets `isPresetCustomized = false`.
  - Editing any mapped setting manually in Settings flips `isPresetCustomized = true` (*"Custom (Modified)"* badge with `[Save as New Preset]` / `[Re-apply Preset]`).
  - **`[Author Call]` Caffeine Cutoff Precedence:** Compute effective cutoff as `min(computeLatestSafeStimulantCutoffMinute(sleepHour), bedtimeMinutes - caffeineCutoffHoursBeforeBed * 60)` so preset strictness and pharmacokinetic clearance always agree conservatively.
- **4 Core Built-In Rhythm Presets (`FlowPresetEngine`):**
  1. **Deep Flow** — 90m ultradian waves, continuous Flow Chains, wave-boundary Decompression/Affordance, pull-only WOOP, auto-armed ambient soundscape & wave-scoped HyperFocus shield, 15m wave breaks, all 8 check-ins active.
  2. **Balanced Health & Flow** — 60m waves, protected Sunlight/Movement walk + Meal + Hydration blocks (`10m` breaks), steady pacing, all 8 check-ins active.
  3. **Overwhelmed / Low-Will Rescue** — 2m Doorway-first matching (`WillpowerMood.LOW_WILL`), 45m gentle waves, `FreshStartEngine` soft backlog buffer, 60s Physiological Sigh quick action, high burnout guard, all 8 check-ins active.
  4. **Sleep & Recovery Repair** — 10h pre-bed caffeine cutoff, protected Evening Wind-Down slot, lighter afternoon cognitive cap, NSDR/recovery booster bias, all 8 check-ins active.

#### 5.2.2 Calm Flow Front-Door (`FlowScreenV2.kt`)
- **Replace `SlimCircadianEnergyPill` (CEO Decision):** Replace `SlimCircadianEnergyPill` (`FlowScreenV2.kt:333-344`) with **one** compact, collapsible **Rhythm & Daily Wave Card** (leaving `FlowWillpowerMoodBar` and `FlowWorkContextPresetBar` cleanly below—do **not** resurrect unused `FlowBioQuickActionStrip`):
  - **Line 1:** Active Preset pill (`[Balanced Health & Flow ▾]` — opens 1-tap preset switcher + "Save Current as Preset" / "Create Custom Preset") + live clickable **Wave & Energy Pill** (*"78% Peak · 1h 40m wave left"* — tapping opens the existing `FlowQuickSheet.ENERGY` sheet containing `Curve`, `Boost`, `Bio Log`, and `Simulate` tabs!).
  - **Line 2 (Single Shared Action Slot):** Shows the highest-priority live decision/coaching insight (e.g., *"Caffeine cutoff 2:30 PM"*, *"Burnout buffer tight — 2 tasks exceed today's energy"*, or Slice 3's top offline/BYOK `CoachingAction`) with a single 1-tap chip (`[Rebalance]` / `[2m Start]` / `[Calculators]`).

#### 5.2.3 Interactive Bio & Flow Calculator Hub (`BioFlowCalculatorEngine` + `ToolsSheet` in `NeuroFlowAppV2.kt`)
Add a `"bio_calculators"` route (**Flow Calculators**) to `ToolsSheet` (and deep-link from Flow's Wave Card and Plan's capacity bar), backed by pure-Kotlin `BioFlowCalculatorEngine`:

1. **Day Capacity & Burnout Budgeter (Today-Only Actions — CEO Decision):** Uses `AnalyticsEngine.PlanningCalibration`, `TaskSchedulerService`, and `BurnoutGuardEngine.evaluateBurnoutRisk` to show *"Planned workload vs. realistic usable energy today"*, with 1-tap **today-only** adjustments: `[Apply Burnout Shield]` (inserts today's recovery `ProtectedTimeSlot` + caps today's recommended load) and `[Auto-Shift Overflow]` (pushes today's excess tasks past capacity via `MultiDayScheduleOrchestrator` / tomorrow/backlog without altering multi-day settings).
2. **Sleep Debt & Bedtime / Caffeine Cutoff Calculator (`[Author Call]` Baseline):** Reconciles existing `450m` vs `480m` inconsistencies behind a single `BioFlowCalculatorEngine` target (user's scheduled `sleepHour - wakeUpHour` duration, defaulting to **`480m` / 8h** when unconfigured, computing both last-night deficit and 7-day cumulative sleep debt). Interactive sliders (`Target Bedtime`, `Caffeine Time/Dose`, `Nap Duration`) compute live SWS suppression and safe stimulant cutoff—read-only what-if math unless the user explicitly taps `[Save as Target Bedtime]`.
3. **Interactive "What-If" Intervention Simulator (`[Author Call]` Bug Fix):** Elevates `SimulateLeversPopupContent` (`+20m Nap`, `Walk/Sunlight`, `Caffeine`, `Bedtime Shift`) with `[Apply to Today's Plan]` and `[Schedule Protected Block]`. **Fix existing `FlowViewModelV2.applySimulationToPlan()` (`1609-1613`) bug:** never log hypothetical simulated caffeine into real `stimulantLogsJson` (`recordStimulantDose`); apply schedule/bedtime adjustments (or schedule a safe-cutoff reminder) and re-run today's scheduler instead.
4. **Hydration & Ultradian Rest Pacer:** Computes daily cup/`mL` hydration progress (scaled by preset + logged workouts/caffeine) and next ultradian reset countdown, with 1-tap `+1 Cup (250ml)` and `Start 60s Sigh` buttons.
5. **Scientific Trust & Non-Medical Disclaimers:** Every calculator screen and `PharmacokineticStimulantCalculator` (`PRESCRIPTION_STIMULANT_IR`/`XR`) readout includes a clear footer/info badge stating that curves, cutoff times, and energy deltas are **biophysical model estimates for productivity planning—not medical or medication-dosing advice**. Sleep metrics derived from `AUTO_DEFAULT` or non-wearable inputs are explicitly tagged *Estimated* with 1-tap confirmation.

---

### Slice 3 — Actionable 1-Tap AI Analytics & Post-Win BYOK Upgrade

#### 5.3.1 Deterministic 1-Tap Execution Actions (`SmartAssistantBriefEngine.kt`, `InsightsScreenV2.kt`)
- **`[Author Call]` Schema-Safe Deterministic Actions:** Derive typed `CoachingAction`s (`SWITCH_PRESET`, `START_TWO_MIN_DOORWAY`, `APPLY_BURNOUT_SHIELD`, `ADD_PROTECTED_RESET(10m)`, `DEFER_HEAVY_AFTERNOON_TASKS`) **deterministically on-device** from `weeklyAiAuditJson` prescriptions + live task/energy telemetry—preserving the existing 4-key `weeklyAiAuditJson` schema (`primaryAvoidancePattern`, `biologicalCircadianMismatch`, `neuropsychologicalTrigger`, `tacticalPrescriptions`), preventing hallucinated `taskId`s, and keeping `Adr022RobustnessTest` green.
- Surface today's top 1-tap `CoachingAction` inside Flow's Wave Card Line 2 (between waves, never mid-focus) and inside Vault's `VaultDailyBriefCard` & `WeeklyAiFrictionAuditCard`.

#### 5.3.2 Gemini BYOK Hardening & Post-Win Upgrade (`GeminiAiOnlineService.kt`, `GoalBreakdownEngine.kt`)
- **Fix `useAi` Gating & Retire Dead Interface Methods (`[Author Call]`):**
  - Pass explicit `useAi = prefs.geminiAiEnabled && prefs.geminiApiKey.isNotBlank()` into `generateDailyBlueprintCoaching` (`DailyBlueprintOrchestrator.kt:670`) and `remedyRejectedSlot` (`PlanViewModelV2.kt:1869`).
  - Retire unused `adviseEnergyControl` and `suggestTaskSlot` (update `GeminiAiOnlineServiceTest.kt`), keeping `generateDailyBlueprintCoaching` strictly scoped to Daily Blueprint (no extra daily network requests from Flow/Vault) while respecting `gemini-flash-latest`, 20-min TTL cache, and 60s `429` backoff.
- **Optional AI Goal Breakdown Upgrade:** Allow `GoalBreakdownEngine.kt` to optionally enhance breakdown steps via a single `GeminiAiOnlineService` call when BYOK is configured, falling back seamlessly to keyword heuristics offline.
- **Post-Win BYOK Prompt (Non-Blocking):** Only after `firstWinCompleted == true` (and inside Vault's Brief / Friction Audit cards when `geminiApiKey.isBlank()`), show a dismissible, zero-pressure banner: *"Want personalized natural-language coaching & smart goal breakdowns? Add your free personal Gemini API key in Settings."*

---

## 6. What Is Explicitly Left to the Builder

- Exact Compose component naming, Material 3 spacing/typography matching `NeuroFlowPaletteV2` and `ADR-039` 360dp responsiveness, and exact `RemoteViews` ID adaptations in `widget_focus.xml` / `widget_next_action.xml`.
- Exact SQLite column types, indices, `MIGRATION_32_33` SQL statements in `NeuroFlowDatabase.kt`, and Room schema JSON exports (`exportSchema = true`).
- Exact Hilt DI bindings (`@Singleton` / `@Binds`), WorkManager cooldown caps for `StreakCheckWorker` kickoff notifications, and async loading UI for `GoalsViewModel.requestSmartBreakdown`.
- Comprehensive unit tests covering `MIGRATION_32_33`, `ProactiveCheckInCoordinator` install-day catch-up boundary, `FlowPresetEngine` write-through/custom-override semantics, `UnifiedNextActionSelector` determinism, `FocusViewModelV2` in-place chaining + wave-scoped HyperFocus unlock, and `BioFlowCalculatorEngine` math/bug-fix invariants.
