# Vault Polishing & Time Usage Intelligence — Design Specification

**Date:** 2026-12-07
**Status:** Ready for User Approval (Builder Check Completed)
**Scope:** Project (Room v31 → v32 schema migration, domain time-ledger engine, passive/proactive ingestion, Vault UI overhaul, legacy `AnalyticsScreen` retirement)

---

## 1. Intent & Why

Users currently have to inspect scattered screens and raw records (`HistoryScreen`, `SleepLogsScreen`, `VaultTodayLogbookCard`, `AnalyticsScreen`, `LogTimeScreen`) to answer a simple question: **"Where am I using, wasting, or losing my time?"**

Meanwhile, `AnalyticsScreen` (17 stacked cards) and `InsightsScreenV2` duplicate basic metrics, surface algorithm-debug telemetry (e.g., `MorningCalibrationCard` abstention counters, raw XP), lose historical physiological/rest logs due to DataStore caps (40 items / 48 hours), and only allow logging manual time for *active* tasks ending *right now*.

The goal of this redesign is to polish **Vault** (`InsightsScreenV2`) into a single, fast, mobile-first **Time Usage & Insights hub** where a user can understand their day, week, month, or any past date in seconds—without scrolling log after log—while supporting retroactive logging across any category and keeping high-value assistant, check-in, and circadian tools clean and accessible.

---

## 2. Goals, Non-Goals & Anti-Goals

### Goals
1. **Instant Time Visibility**: Show how every elapsed minute of Today (or full 24 hours of any past day / 7D / 30D window) splits across **5 buckets**: **Deep Focus**, **Sleep & Recovery**, **Life & Routine**, **Wasted / Leak**, and **Invisible** (unallocated time).
2. **Unified Multi-Source Ingestion**: Merge Focus/Timer sessions (including live running timers and `TASK_UNTRACKED_FOCUS`), Sleep logs (`MANUAL`, `HEALTH_CONNECT`, `AUTO_DEFAULT`), Check-in popups & rest breaks, confirmed Protected Slots (with post-buffer popup prompts), phone app usage (`UsageStatsManager` with learned 1-tap classification rules), and retroactive manual logs.
3. **Low-Motivation / 1-Tap Gap Capture**: Never rely on the user remembering to open a form page—capture ~75% automatically and surface 1-tap catch-up popups on app reopen after large (`>= 90m`) blank offline blocks, a 5-second evening wrap-up, and 1-tap classification for frequent phone apps.
4. **Zero History Evaporation**: Remove DataStore history caps for physiological/rest logs and Android's ~7-day `UsageEvents` eviction limit by persisting historical activity logs, daily app usage snapshots, and learned app classification rules in Room (`v32`), with full `CloudBackupManager` and `DatabaseCleaner` parity.
5. **Retroactive "Any Past" & Gap-Fill Logging**: Replace the limited active-task-only `LogTimeScreen` / `ManualTimeLogSheet` flow with a unified **Log Time Block** sheet for any past date, time range or duration, and any bucket—prefillable directly by tapping an Invisible gap.
6. **Vault Polish & Analytics Consolidation**: Retire `AnalyticsScreen` and redundant/noisy cards after fusing genuinely actionable analytics (Peak vs. Off-Peak focus & waste, 7D/30D stacked trends, estimation calibration, interruption friction) cleanly into Vault.

### Non-Goals
- Passive tracking of *every* minor background system process or unpermitted phone usage when `PACKAGE_USAGE_STATS` is denied (only `distractingPackages`, user-classified apps, and `>= 15m` candidate apps when permitted).
- Blindly counting external Android Calendar (`CalendarContract`) events or unconfirmed `ProtectedTimeSlot` blocks as spent time.
- Building a separate 5th bottom-navigation tab (staying strictly inside the 4-hub `NavHubsV2` shell).
- Introducing a configurable "Daily Waste Limit" setting or extra standalone Gemini API call (Time Usage diagnostics are local/deterministic and enrich the existing `Refresh Coach` audit prompt with zero extra API calls).

### Anti-Goals (What Would Make This Fail Even If It Works Technically)
- **Log-after-log scrolling**: Opening Vault must NOT drop the user into a 24-hour chronological vertical list of raw entries. Summaries, insights, and grouped collapsible buckets come first; individual entries appear only when a bucket or ribbon slice is tapped.
- **Fake precision / Future-hour distortion**: Never count future hours of Today as "Invisible", never silently double-count overlapping activities past 100% of elapsed time, and never disguise unconfirmed `AUTO_DEFAULT` sleep as verified sleep.
- **Broken cloud restore or memory bloat**: Adding Room tables without `CloudBackupManager` / `DatabaseCleaner` support or exceeding 7.4 GB host Gradle limits (`--no-daemon -Dorg.gradle.workers.max=1`).

---

## 3. Architectural Constraints

- **Platform & UI**: Android (Min SDK 26, Target/Compile SDK 34+), Jetpack Compose Material 3, mobile-first 360dp–412dp layouts, minimum 48dp touch targets, `NeuroFlowThemeV2` / `NeuroFlowPaletteV2` color tokens.
- **DataStore Scalar Freeze (ADR-004)**: `UserPreferencesDataStore` is frozen to scalar primitives; no new variable-length JSON history lists may be added to DataStore. All persistent historical time blocks and usage snapshots belong in Room.
- **Memory & Build Safety (`AGENTS.md`)**: Host RAM is ~7.4 GB. Gradle tests and builds MUST run with `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1`.
- **AI BYOK & Privacy (`AGENTS.md`)**: 100% offline-first. All Time Usage math and leak insights run deterministically offline (`Dispatchers.Default`). Gemini BYOK (`gemini-flash-latest`) is used only when the user manually triggers `Refresh Coach` (`calibrateAiCoach`), enriching the existing bundled prompt with 7-day 5-bucket metrics—zero extra endpoints or API requests.
- **Database Migration & Backup Integrity**: Non-destructive `MIGRATION_31_32` on `NeuroFlowDatabase` (currently `version = 31`); `CloudBackupManager`, `BackupPayload`, `FirestoreBackupRepository`, and `DatabaseCleaner` updated in lockstep.
- **Test Greenness**: 100% unit test pass rate maintained; tests referencing the retired `"analytics"` route / `AnalyticsScreen` updated cleanly.

---

## 4. Approaches Considered

| Approach | Summary | Trade-offs | Decision |
| :--- | :--- | :--- | :--- |
| **Approach A: Dedicated Room Ledger + Daily Usage Snapshots + Pure `TimeUsageLedgerService` + 2-Tab Vault** | Bump `NeuroFlowDatabase` v31 → v32 with `time_activity_logs` and `daily_app_usage_snapshots`; keep `time_sessions` and `sleep_logs`; pure Kotlin `TimeUsageLedgerService` slices intervals with deterministic overlap precedence; 2-tab Vault (`Time Usage` default \| `Brief & Logbook`). | Requires `MIGRATION_31_32` and CloudBackup wiring, **but** honors ADR-004 DataStore scalar freeze, preserves unlimited history for 30D/any-past queries against Android's ~7d `UsageEvents` eviction, prevents synthetic-task pollution, and keeps insights instant on mobile. | **CHOSEN** |
| **Approach B: Zero-Migration Synthetic Tasks + Expanded DataStore JSON** | Reuse `time_sessions` with synthetic `TaskEntity` IDs for non-task time, raise DataStore JSON limits from 40 to 500, and query `UsageStatsManager` live without snapshots. | Avoids Room migration, **but** pollutes task queries across schedulers/history, violates ADR-004 scalar freeze, and loses UsageStats data older than ~7 days. | Rejected |
| **Approach C: Room v32 Ledger + Vertical Hour-by-Hour Timeline First** | Same Room v32 backend as Approach A, but Vault opens to a scrollable 24-hour chronological timeline with a compact summary header. | Easy chronological editing, **but** forces users to scroll through logs instead of giving immediate insight on mobile. | Rejected |

---

## 5. Detailed Design

### 5.1 The 5-Bucket Time Model & Accounting Rules

Every evaluated time window resolves into **5 mutually exclusive buckets**:

| Bucket | Code ID | Included Sources | Semantic Theme Token (`LocalNeuroFlowColors` / `NeuroFlowThemeV2`) |
| :--- | :--- | :--- | :--- |
| **Deep Focus** | `DEEP_FOCUS` | Completed & live running `TimeSessionEntity` focus timers (excluding paused gaps), `TASK_UNTRACKED_FOCUS`, manual task logs (`time_sessions`), manual standalone focus blocks (`time_activity_logs`), confirmed Protected Slots with `PtsCategory.WORK` or `PtsCategory.STUDY`. | `primaryIndigo` (Nordic Cobalt `#6B98F8` default) |
| **Sleep & Recovery** | `SLEEP_RECOVERY` | Nocturnal `SleepLogEntity` (`MANUAL`, `HEALTH_CONNECT`, plus `AUTO_DEFAULT` flagged `isEstimated = true`), daytime `NAP` logs, `REST_BREAK` logs (break timer or manual), `WIND_DOWN`, and confirmed Protected Slots with `PtsCategory.BREAK`. | `hyperFocusViolet` (Muted Lavender `#9A8CF0` default) |
| **Life & Routine** | `LIFE_ROUTINE` | Meals (`BREAKFAST`, `LUNCH`, `DINNER`, `SNACK`), `WORKOUT`, `SUNLIGHT_WALK`, manual routine/chores/commute/family/reading blocks, and confirmed Protected Slots with `PtsCategory.MEAL`, `FAMILY`, `EXERCISE`, `MINDFULNESS`, or `CUSTOM`. | `energyPeakMint` (Nordic Sage `#42A37C` default) |
| **Wasted / Leak** | `WASTED_LEAK` | Distracting phone app usage (`prefs.distractingPackages` from `daily_app_usage_snapshots` / live `UsageEvents` for Today) + manual waste/scrolling/procrastination blocks (`time_activity_logs`). *(Pause counts / app-switch counts during focus are surfaced as Focus Friction diagnostics rather than fabricated duration if not backed by UsageEvents.)* | `energyLowCoral` (Muted Terracotta `#E57069` default) |
| **Invisible** | `INVISIBLE` | Elapsed minutes within the evaluated window not covered by any of the 4 active buckets above. | `surfaceElevated` / `border` (neutral charcoal slate) |

#### Evaluation Window & Day-Slicing Rules
- **Today**: Evaluated over **`[todayStartMillis, nowMillis]`** (`00:00` local time up to `now`), updating live with any running `FocusService` / `TimeSessionEntity` (`endedAt == null`) session. Remaining minutes `(todayEndMillis - nowMillis)` are displayed subtly as *"Xh Ym remaining today"* and are **never** counted as Invisible.
- **Any Past Day / Week / Month / Past X Days / All Time**:
  - Supported presets: `Today`, `7D` (rolling last 7 days), `Month` (`This Month`, 1st of month → `now`), plus `More ▾`: `This Week` (Mon → `now`), `Last 30D`, `Past X Days` (user-picked `N`), `All Time`, and `Pick Date` / custom date.
  - Each completed past day is evaluated over its full **24 hours (`[dayStart, nextDayStart)`)** (respecting local DST transitions via `ZoneId` `ZonedDateTime` day bounds).
  - **`All Time` Start Bound**: Starts from `earliestRecordedDay = min(firstAppOpenDay, earliestSleepLogDay, earliestTimeSessionDay, earliestActivityLogDay, earliestUsageSnapshotDay)` so unrecorded pre-install history is never miscounted as Invisible.
  - **Period-over-Period Deltas**: Multi-day views (`7D`, `This Week`, `Month`, `Last 30D`, `Past X Days`) compare the selected window against the immediately preceding equal-length period (e.g., `"Focus +18% · Wasted -22% vs. prior 7d"`) plus daily averages (`Avg Xh Focus/day · Yh Wasted/day`).
- **Cross-Midnight Proportional Slicing**: Any interval (`SleepLogEntity`, `TimeSessionEntity`, `TimeActivityLogEntity`) spanning midnight is clipped precisely to `[windowStart, windowEnd]` so each day receives only its true in-day slice.
- **Live Session Guard**: Open `TimeSessionEntity` rows (`endedAt == null`) use `trackedMinutes(nowMillis)` (excluding accumulated pause time and capped by `LIVE_SESSION_CEILING_MINUTES`).

#### Deterministic Overlap Precedence (Sweep-Line Union)
To guarantee bucket totals **never exceed 100%** of the window and the 24h Day Ribbon renders cleanly:
1. Build closed `[startMillis, endMillis]` intervals clipped to the window.
2. Assign strict 5-tier priority order (highest wins any overlapping minute):
   1. **Confirmed Sleep & Recovery** (`MANUAL` / `HEALTH_CONNECT` `SleepLogEntity`, plus `NAP` / `REST_BREAK` / `WIND_DOWN` / `PtsCategory.BREAK` `TimeActivityLogEntity`)
   2. **Wasted / Leak during Focus Gaps & Background Distractions** vs **Deep Focus** (see exact rule below):
      - Active/manual/confirmed `DEEP_FOCUS` (`TimeSessionEntity`, `TASK_UNTRACKED_FOCUS`, manual focus blocks, `PtsCategory.WORK`/`STUDY`) sits above `LIFE_ROUTINE`.
      - **Author Call — Paused & Distracted Focus Gap Heuristic (No `time_sessions` Schema Change):** Keep `time_sessions` unchanged (`startedAt`, `endedAt`, `totalPausedMs`, `durationMinutes`). For any `TimeSessionEntity`, any overlapping `WASTED_LEAK` (`UsageEvents` distracting app interval) inside `[startedAt, endedAt]` wins those exact foreground timestamps over `DEEP_FOCUS` (exposing phone leaks that occurred while paused or left running). Then, if `totalPausedMs > overlapWastedMs`, deduct the remaining unexplained `pausedMs` from the trailing end of the session's `[startedAt, endedAt]` span (`effectiveEnd = endedAt - remainingPausedMs`) so `DEEP_FOCUS` never exceeds `durationMinutes` and unexplained paused pauses stay `INVISIBLE` (or accept a manually logged break).
   3. **Wasted / Leak** (outside/overlapping Focus as above: `daily_app_usage_snapshots` / Today's live `UsageEvents` + manual waste blocks)
   4. **Life & Routine** (check-in meals/workouts, confirmed Protected Slots mapped to `LIFE_ROUTINE`, manual life blocks)
   5. **Estimated (`AUTO_DEFAULT`) Sleep** (**Author Call**: Placed at lowest active priority—above only `INVISIBLE`—so unconfirmed fallback sleep still prevents empty-looking mornings while never erasing real late-night/early-morning tracked Focus sessions, phone distractions, or logged events.)
3. **Sweep-Line Resolution**: Flatten overlapping intervals by splitting at event boundaries and awarding each micro-segment `[t_i, t_{i+1}]` to the single highest-priority active source present in that slice. Any uncovered `[t_i, t_{i+1}]` inside `[windowStart, windowEnd]` becomes an **InvisibleGap** segment.
4. **Author Call — Backward Timestamp Anchoring (`[ts - dur, ts]`) for Check-Ins, Boosters & Rest Breaks**:
   - Check-in popups (*"Have you had breakfast/lunch/workout/nap yet? Yes, just now"*), `EnergyBooster` completions, and `RestBreakLog` (`completedAtMillis`) record completion/confirmation time. Therefore, when writing or migrating (`MIGRATED_JSON`) these events into `time_activity_logs`, anchor their time block **backwards** as `startedAt = ts - durationMinutes * 60_000L`, `endedAt = ts` (clamped at `startedAt >= 0` and `endedAt <= nowMillis`). This prevents `"Just now"` logs from resolving to `0m` in Today's ledger.
   - Leave `quickPhysiologicalLogsJson` and `restBreakLogsJson` timestamps untouched for `EnergyBoosterEngine` and `BurnoutGuardEngine` so existing energy-curve impulses and cooldown calculations remain unchanged.

#### `AUTO_DEFAULT` Sleep Handling
- `SleepLogEntity` rows with `source == "AUTO_DEFAULT"` are included in **Sleep & Recovery**, tagged `isEstimated = true`.
- Vault surfaces a dedicated quick action pill (`🌙 Sleep Xh Ym (Estimated) · [Confirm]`) that opens the Sleep confirmation picker (bedtime/wake time) and upgrades/replaces the log via `SleepPressureRepository` so `AUTO_DEFAULT` becomes `MANUAL`.
- If a day has *no* sleep log at all, Sleep is `0m` and Vault shows a 1-tap `Log Sleep` chip rather than fabricating sleep hours.

---

### 5.2 Data Layer & Persistence (Room v31 → v32)

Bump `NeuroFlowDatabase` from `version = 31` to `version = 32` with non-destructive `MIGRATION_31_32`.

#### New Entity 1: `time_activity_logs` (`TimeActivityLogEntity`)
Stores all non-sleep, non-task time blocks permanently (eliminating the 40-item `quickPhysiologicalLogsJson` cap and 48-hour `restBreakLogsJson` purge):
- `id: String` (PK, UUID)
- `bucket: String` (`"DEEP_FOCUS"`, `"SLEEP_RECOVERY"`, `"LIFE_ROUTINE"`, `"WASTED_LEAK"`)
- `subtype: String` (e.g., `"MEAL"`, `"SNACK"`, `"WORKOUT"`, `"NAP"`, `"REST_BREAK"`, `"SUNLIGHT_WALK"`, `"WIND_DOWN"`, `"PROTECTED_SLOT"`, `"COMMUTE"`, `"FAMILY"`, `"CHORES"`, `"SCROLLING"`, `"GAMING"`, `"PROCRASTINATION"`, `"CUSTOM"`)
- `label: String` (display label, e.g., `"Lunch"`, `"Gym"`, `"Instagram"`)
- `packageName: String?` (nullable Android package name, e.g., `"com.instagram.android"`, used to merge manual app logs with `DailyAppUsageSnapshotEntity` under a single grouped row without duplicates)
- `overrideAutoSnapshot: Boolean` (default `false`; when `true` for `(epochDay, packageName)`, suppresses auto `DailyAppUsageSnapshotEntity` minutes for that app on that day so manual `"Replace phone's Xm"` logs never double-count)
- `startedAt: Long` (epoch ms, indexed)
- `endedAt: Long` (epoch ms)
- `durationMinutes: Int`
- `source: String` (`"CHECK_IN"`, `"BREAK_TIMER"`, `"PROTECTED_SLOT"`, `"MANUAL"`, `"MIGRATED_JSON"`, `"GAP_CATCHUP"`)
- `sourceRefId: String?` (nullable; e.g., `"slot_${slotId}_${epochDay}"` or `"checkin_${type}_${epochDay}"` for idempotent upsert/replace/skip)
- `status: String` (`"LOGGED"` | `"SKIPPED"` — `"SKIPPED"` records allow suppressing today's Protected Slot suggestion & popup without adding duration!)
- `notes: String`
- `createdAt: Long`, `updatedAt: Long`
- **Indices**: `(startedAt)`, `(endedAt)`, `(sourceRefId)`

#### New Entity 2: `daily_app_usage_snapshots` (`DailyAppUsageSnapshotEntity`)
Preserves phone app usage across months despite Android's ~7–10 day `UsageEvents` window:
- `id: String` (PK, deterministic `"${epochDay}_${packageName}"`)
- `epochDay: Long` (indexed)
- `packageName: String`
- `appLabel: String`
- `bucket: String` (`"WASTED_LEAK"` for `prefs.distractingPackages` or user-classified leak rules; `"DEEP_FOCUS"` / `"LIFE_ROUTINE"` for learned rules; `"UNCLASSIFIED"` for non-system apps used `>= 15m` awaiting 1-tap classification—only `DEEP_FOCUS`, `LIFE_ROUTINE`, and `WASTED_LEAK` count toward active ledger buckets!)
- `totalDurationMinutes: Int`
- `peakWindowMinutes: Int` (minutes falling inside the user's effective peak window on that day)
- `intervalsJson: String` (JSON array of `[startMs, endMs]` merged intervals for that day's 24h ribbon & overlap deduplication)
- `syncedAtMillis: Long`
- **Index**: `(epochDay)`

#### New Entity 3: `app_category_rules` (`AppCategoryRuleEntity`)
Stores user-learned 1-tap app classification rules in Room (respecting ADR-004's DataStore scalar freeze):
- `packageName: String` (PK)
- `appLabel: String`
- `bucket: String` (`"DEEP_FOCUS"`, `"LIFE_ROUTINE"`, `"WASTED_LEAK"`, `"IGNORED"`)
- `updatedAt: Long`

#### Migration & Dual-Write Strategy (`MIGRATION_31_32` + Repository Sync)
- **Check-ins, Flow Bio Logs, Boosters & Rest Breaks**:
  - Centralize physiological/rest recording across **both** `SmartAssistantViewModel` (Check-in popups, Energy Boosters, Rest Breaks) and `FlowViewModelV2` (Bio Log & Boost completions) so every non-caffeine/non-hydration timed event (`MEAL`, `SNACK`, `WORKOUT`, `NAP`, `REST_BREAK`, `SUNLIGHT_WALK`, `WIND_DOWN`) writes canonically to `time_activity_logs` in Room via `TimeActivityLogRepository` anchored as `[ts - dur, ts]`, while continuing to write scalar flags and existing `quickPhysiologicalLogsJson` / `restBreakLogsJson` for `EnergyBoosterEngine` / `BurnoutGuardEngine`.
  - Removing or editing a `CHECK_IN` row from Vault (`TimeActivityLogRepository`) also synchronizes/clears the corresponding entry in `dailyCheckInStateJson` (via `UserPreferencesDataStore.removeDailyCheckInRecord` / `updatePhysiologicalEventTimestamp`) so `Time Usage` and `Brief & Logbook` stay 100% consistent.
  - On first launch after migration (one-time guarded idempotent backfill via `TimeActivityLogRepository`), parse existing entries in `quickPhysiologicalLogsJson` and `restBreakLogsJson` and insert missing rows into `time_activity_logs` (`source = "MIGRATED_JSON"`, anchored `[ts - dur, ts]`), deduping by `sourceRefId` / timestamp+subtype.
- **Daily App Usage Snapshotting & Classification Sync**:
  - Extract a reusable `DailyAppUsageSyncService` used by both `DistractionSyncWorker` (daily periodic) and `InsightsViewModelV2` (on-demand refresh for Today + any un-snapshotted days in the last 7 days when `BehavioralSupportService.hasUsagePermission(context)` is true).
  - Query `UsageStatsManager.queryEvents(dayStart, minOf(dayEnd, now))` (excluding `com.neuroflow.app`, system launchers, and `IGNORED` rules):
    - Reconstruct foreground intervals (`MOVE_TO_FOREGROUND` → next foreground/background event, ignoring brief `< 3s` blips and capping single unclosed foreground tails conservatively at 30 minutes or `now`).
    - Resolve `bucket` via `app_category_rules` first, else `"WASTED_LEAK"` if in `prefs.distractingPackages`, else `"UNCLASSIFIED"` if daily total `>= 15` minutes (smaller incidental system/utility usage `< 15m` is skipped to avoid clutter).
    - Compute `peakWindowMinutes` and upsert `DailyAppUsageSnapshotEntity`.
  - When a user taps `[Focus]`, `[Life]`, `[Leak]`, or `[Ignore]` on a frequent app card in Vault, save the `AppCategoryRuleEntity` (also adding to `prefs.distractingPackages` if `WASTED_LEAK`) and immediately re-tag recent `DailyAppUsageSnapshotEntity` rows for that package.
  - Note: For **Today**, always refresh Today's snapshot lazily when opening Vault (throttled e.g. to once every 2 minutes) so Today's buckets stay fresh right now.
- **Cloud Backup & Database Cleaner**:
  - Extend `BackupPayload`, `FirestoreBackupRepository`, and `CloudBackupManager` to backup and restore `timeActivityLogs`, `dailyAppUsageSnapshots`, and `appCategoryRules` inside the existing Room transaction.
  - `DatabaseCleaner.clearAllDataAndInvalidateBackup()` already calls `database.clearAllTables()`, clearing all new tables automatically.

---

### 5.3 Protected Slots Confirmation & Consistent Post-Buffer Popup

Per design decisions: Protected Slots (`prefs.protectedTimeSlots`) are **never** silently auto-counted into Time Usage totals. Instead:

1. **Category Mapping**:
   - `PtsCategory.WORK`, `PtsCategory.STUDY` → `DEEP_FOCUS`
   - `PtsCategory.BREAK` → `SLEEP_RECOVERY`
   - `PtsCategory.MEAL`, `PtsCategory.FAMILY`, `PtsCategory.EXERCISE`, `PtsCategory.MINDFULNESS`, `PtsCategory.CUSTOM` → `LIFE_ROUTINE`
2. **Scheduled Occurrence Resolution**:
   - Helper checks whether each enabled `ProtectedTimeSlot` applies to `epochDay` (`DAILY`, `WEEKDAYS`, `WEEKENDS`, `CUSTOM` weekday bitmask, `SPECIFIC_DATE` matching `dateMillis`).
   - Occurrence window: `[slotStartMs, slotEndMs]` where `slotEndMs = slotStartMs + durationMinutes * 60_000L`.
   - Popup trigger time: **`slotEndMs + recoveryBufferMinutes * 60_000L`**.
3. **Consistent Post-Buffer Popup (`ProactiveCheckInCoordinator` + `SmartAssistantViewModel` + `SmartAssistantOverlayHost`)**:
   - A due Protected Slot confirmation proposal fires consistently once `nowMillis >= slotEndMs + recoveryBufferMinutes * 60_000L` (and within the same calendar day / before midnight + 2h grace), provided:
     - Not currently in an active unpaused Focus session (`!isFocusRunning`).
     - No `TimeActivityLogEntity` exists with `sourceRefId == "slot_${slot.id}_${epochDay}"` (neither `"LOGGED"` nor `"SKIPPED"`).
     - Not snoozed for later today (in-memory or lightweight per-day snooze timestamp).
   - **Priority**: Does not override an already-visible Sleep/Meal check-in, and uses the existing `UnifiedAssistantPopupCard` shell in `SmartAssistantOverlay.kt` with 3 clear actions:
     - **`✓ Yes, Log It`** → inserts `TimeActivityLogEntity(status = "LOGGED", source = "PROTECTED_SLOT", sourceRefId = "slot_${slot.id}_${epochDay}", ...)` mapped by `PtsCategory`.
     - **`Adjust`** → opens the Unified `LogTimeBlockSheet` pre-filled with the slot's title, mapped bucket, date, and start/end times so the user can tweak duration or bucket before saving.
     - **`Skip`** → inserts `TimeActivityLogEntity(status = "SKIPPED", durationMinutes = 0, sourceRefId = "slot_${slot.id}_${epochDay}")` so it won't re-prompt or clutter Today's pending list.
4. **In-Vault Pending Confirmations Strip**:
   - Any enabled Protected Slot for Today whose `slotStartMs <= nowMillis` (ended or in progress) and has no `LOGGED`/`SKIPPED` record appears in a compact *"Confirm Scheduled Slots"* row in Vault's `Time Usage` tab with 1-tap `✓`, `Edit`, and `✕` actions.

#### 5.3.1 Proactive 1-Tap Gap Catch-Up (Zero-Willpower Offline Capture)
To ensure offline/non-phone activities get logged without expecting users to spontaneously visit Vault:
1. **Smart Pre-Guessed App-Reopen Catch-Up (`>= 90m` daytime gap)**:
   - When the user opens a hub screen (`Flow`, `Plan`, `Goals`, `Vault`), `SmartAssistantViewModel` checks Today's ledger for the most recent daytime awake `InvisibleGap` with `durationMinutes >= 90` (after wake-up / last sleep end, outside any Focus, Sleep, Activity log, or `UsageEvents` usage, and not overlapping any existing `GAP_CATCHUP` `"SKIPPED"` row; transitions `< 15m` are ignored).
   - **Smart Guess Inference**: Before rendering generic buttons, `TimeUsageIntelligenceEngine` ranks the most likely activity for `[gapStart, gapEnd]` from (a) unstarted/untracked `TaskEntity` scheduled inside that window (`"Worked on '<Title>'?"`), (b) recurring `ProtectedTimeSlot` or historical `TimeActivityLogEntity` (`<= 14d`) within `±45m` of the same clock time (`"Commute / Lunch?"`), and (c) current `EnergyPhase` (`DIP`/`CRASH` → surfaces `Rest / Nap` first; `PEAK` → `Work / Study` first).
   - Respects active Focus sessions (`!isFocusRunning`), higher-priority Sleep/Meal/Protected-Slot popups, and `ProactiveCheckInCoordinator.GLOBAL_POPUP_COOLDOWN_MS`.
   - Renders inside `UnifiedAssistantPopupCard` with the **top Smart Guess highlighted as a 1-tap primary pill**, plus quick fallback chips (`Work / Study`, `Life / Routine`, `Rest / Nap`, `Chill / Wasted`), `Edit / Split…` (opens `LogTimeBlockSheet` pre-filled with `[gapStart, gapEnd]`), and `Leave Invisible` (writes `TimeActivityLogEntity(status = "SKIPPED", source = "GAP_CATCHUP", sourceRefId = "gap_${epochDay}_${gapStart}")` so the same gap never re-prompts).
2. **Evening 5-Second Wrap-Up**:
   - Once per `epochDay` during evening wind-down (when `nowMinute >= (sleepHour * 60 - 60)` and `prefs.lastEveningGapWrapUpEpochDay < epochDay`, tracked via one scalar `Long` in DataStore), if Today still has 1–2 unskipped daytime `InvisibleGap` blocks `>= 60m`, surface a compact *"Wrap up today's blank blocks"* popup in `SmartAssistantOverlayHost` with smart-guessed 1-tap chips or `Done for today`.

---

### 5.4 Unified "Any Past", App-Icon & Non-Conflicting Logging (`LogTimeBlockSheet`)

Replace the narrow active-task-only `ManualTimeLogSheet` + `LogTimeScreen` flow with a unified **`LogTimeBlockSheet`** (and upgrade `LogTimeScreen` / `"log_time"` route to launch/host this experience for both Tasks and Non-Task Time Blocks):

1. **Beautiful Visual App & Activity Tile Grid**:
   - Instead of raw text forms, the sheet leads with a visual grid of **installed app tiles** (resolved cleanly via `PackageManager` with real app icons for `prefs.distractingPackages` + `app_category_rules`, e.g., Instagram, YouTube, TikTok, Reddit, Games) alongside **Focus / Routine / Sleep** tiles (Task Focus, Meal, Workout, Commute, Family, Reading, Nap, Custom).
   - Tapping any app (or tapping an existing sink like `"Instagram"` in Vault's *Top Time Sinks*) pre-selects its `packageName`, brand/bucket accent, and app icon.
2. **Non-Conflicting Smart Merge & Replace Guard**:
   - When logging a specific app (`packageName != null`) on a day where `DailyAppUsageSnapshotEntity` already recorded auto usage (e.g., *"Auto-detected 24m Instagram on this phone today"*):
     - **Time-Range Mode (`Start → End`)**: Automatically deduplicates overlapping phone `UsageEvents` intervals via sweep-line precedence while grouping auto + manual slices into a **single merged `"Instagram"` row** in Top Sinks (`"24m phone + 20m manual"`).
     - **Duration-Only Mode (`+15m / +30m / +45m / Custom`)**: Displays a crisp 1-tap conflict guard toggle: **`[Add extra (other device)]`** (`overrideAutoSnapshot = false`) vs **`[Replace phone's Xm total]`** (`overrideAutoSnapshot = true`). When opened directly by tapping an auto-detected app row in Top Sinks, defaults cleanly to `Replace` so adjusting a number never surprises the user with double-counted time.
3. **Date & Time Window**:
   - **Date selector**: `Today`, `Yesterday`, or Material 3 `DatePickerDialog` for **any past date** (rejecting strictly future dates beyond `now`).
   - **Input mode toggle**:
     - **Time Range (`Start → End`)**: pre-filled automatically when opened from an Invisible gap or Protected Slot adjust action, or defaults to recent window ending near `now`. Supports cross-midnight edge handling cleanly via date + start/end.
     - **Duration (`Xh Ym` stepper / quick chips `15m`, `30m`, `45m`, `1h`, `2h`)**: anchors into the selected day (defaulting to the largest free gap on that day or ending at `now` if Today, with adjustable start time).
4. **Category & Target**:
   - **Deep Focus**: Pick any **active OR completed** task (searchable/scrollable compact picker) OR **"Standalone Focus"** (writes to `time_sessions` for tasks / `TASK_UNTRACKED_FOCUS`, updating `task.totalTimeTrackedMinutes`, `sessionCount`, and `actualDurationMinutes` if completed, or `time_activity_logs` for standalone).
   - **Life & Routine**: Preset chips (`Meal`, `Workout`, `Commute`, `Family`, `Chores`, `Reading`, `Custom`) + editable label.
   - **Sleep & Recovery**: Choose **Night Sleep** (saves via `SleepPressureRepository` / `SleepLogRepository` replacing overlapping `AUTO_DEFAULT`), **Nap**, or **Rest Break** (saves to `time_activity_logs`, plus `quickPhysiologicalLogsJson`/`restBreakLogsJson` if occurring within last 48h so energy curves stay synced!).
   - **Wasted / Leak**: App icon tiles (Instagram, YouTube, TikTok, Reddit, etc.) + activity chips (`Scrolling`, `Gaming`, `Procrastination`, `Custom`).
5. **Edit & Delete**:
   - Tapping any manual, check-in, or confirmed protected-slot item inside Top Sinks, an expanded Vault bucket, or the 24h ribbon opens `LogTimeBlockSheet` in **Edit mode** (with a Delete button). Editing/deleting a task `TimeSessionEntity` properly adjusts `task.totalTimeTrackedMinutes` and `sessionCount`.

---

### 5.5 Vault UI Architecture & Existing Analytics Disposition

#### Top-Level Vault (`InsightsScreenV2`) Structure
- **Header**: Title `"Vault"`, Streak badge (`${state.dailyStreak}d`), Settings icon button.
- **2-Mode Segmented Switcher**:
  - **`Time Usage` (Default)**: Opens directly to time intelligence with zero scrolling past check-ins/briefs.
  - **`Brief & Logbook`** (with subtle dot indicator if any daily check-in is still `PENDING`): Hosts daily assistant brief, 8 check-in tiles + hydration, quick records, AI Coach audit, and collapsed Science drawer.

#### `Time Usage` View (Calm 3-Card Nordic Editorial + Awake Spotlight)
Designed strictly around **NeuroFlow's native `LocalNeuroFlowColors` palette** (`NordicDarkSemanticPalette` default: understated `#101215` / `#171A1F` graphite surfaces, hairline `#2E343E` borders, muted cobalt/sage/terracotta/lavender accents, zero bright neon glows or emoji clutter) and **zero duplicate category lists**:

1. **Period Selector & Sleep Header Pill**:
   - Mobile-safe pill row: **`[ Today | 7D | Month | More ▾ ]`** + compact `+ Log` button (`48dp` target).
   - **`More ▾`** reveals **`This Week`**, **`Last 30D`**, **`Past X Days`** (custom `N`-day selector), **`All Time`**, and **`Pick Date`** (`DatePickerDialog`).
   - **Sleep Header Pill** right below: tucks Sleep cleanly out of the awake ring so nocturnal ~7–8h sleep doesn't crush Focus/Waste visibility:
     - Single day: `Sleep 7h 00m · Estimated [Confirm]` (or `Sleep 7h 30m`, tapping opens Sleep confirmation/edit).
     - Multi-day: `Avg Sleep 7h 18m / night`.
     - *(Note: Daytime Naps & Rest Breaks still add to Recovery/Awake summary inside Sleep & Recovery when expanded, or keep Sleep & Recovery visible in the header pill + expandable detail.)*
   - If `PACKAGE_USAGE_STATS` is not granted, a quiet 1-line link: *"Enable App Usage access to detect phone leaks → Grant"*.
2. **Card 1 — Awake Time Spotlight (Ring + Tappable Buckets + Slim Day Line / Trend)**:
   - **Awake Donut Ring** centered on awake elapsed time (e.g., `7h 20m awake` today, `116h awake · 7d`, etc.) beside **4 tappable rows** (`Deep Focus`, `Life & Routine`, `Wasted / Leak`, `Invisible`).
   - **No duplicate accordion list**: tapping any row directly inside Card 1 expands its grouped items inline right below the legend (with tap-to-edit/delete).
   - **Bottom strip inside Card 1**:
     - **Single Day (`Today` / `Pick Date`)**: Slim **Awake Day Ribbon** (`Wake → Now/24:00`) where tapping an Invisible stretch opens `LogTimeBlockSheet` pre-filled to that gap.
     - **Multi-Day (`7D`, `This Week`, `Month`, `30D`, `Past X Days`, `All Time`)**: Compact **Stacked Trend Bars** (daily for `<= 31d`, weekly/monthly for longer) + period-over-period delta summary (`"Focus +18% vs prior 7d · Wasted -22%"`). Tapping any bar drills into that day.
3. **Inline Action Strips (Only When Pending on Today)**:
   - **Pending Protected Slots**: Compact 1-line confirm row (`Gym (12:30–1:30 PM) · [Log] [Skip]`).
   - **Unclassified Frequent Apps (`>= 15m`)**: Shows up to 2 candidates with 1-tap `[Focus] [Life] [Leak] [Ignore]`.
4. **Card 2 — Smart Cross-Signal Insights (Top 2–3 Ranked Findings + 1-Tap Action Fix)**:
   - Keeps visual text ultra-calm (max 2–3 highest-impact insights ranked by `TimeUsageIntelligenceEngine`—never a cluttered wall of metrics), where every insight either correlates multiple NeuroFlow signals or attaches a direct 1-tap action (`Tag`, `5m Start`, `HyperFocus`, `Details`):
     - Examples: *"Avoidance Signal: 'Tax Filing' (Frog) postponed 3× while 52m leaked to Instagram — [5m Start]"*, *"Danger Hour: 2–4 PM accounts for 58% of your weekly leaks — [Guard Window]"*, *"Goal Alignment: 72% of Deep Focus went to active Goals"*, *"Sleep → Waste: Nights < 6.5h averaged +48% leaks"*, *"Blind Spot: 12:00–1:35 PM looks like Lunch/Break — [Confirm]"*.
   - *(Tap-through `"Calibration & Friction Details"` sheet holds granular sMAPE, Auto-Buffer multiplier, interruption/app-switch counts, and `"Reset Estimation Data"` so the main Vault view stays serene.)*
5. **Card 3 — Top Consumers**:
   - Clean ranked list of the biggest merged tasks, apps (`packageName`-merged so Instagram never duplicates), and routines in the period.
   - Tapping an app row opens `LogTimeBlockSheet` with the non-conflicting `Add extra` / `Replace` guard.

### 5.6 Smarter Intelligence Engine (`TimeUsageIntelligenceEngine`)
A pure Kotlin domain engine (`Dispatchers.Default`, zero network dependency) that turns raw time intervals into high-leverage behavioral diagnostics by correlating all existing NeuroFlow signals:

1. **Danger Hour (Recurring Leak Hotspot)**: Bins `WASTED_LEAK` intervals across 24 hourly buckets (over trailing 14 days for Today, or over the selected multi-day window) to locate the highest 2-hour contiguous leak cluster (`>= 30%` of waste), labels its `EnergyPhase` (e.g., *Post-Lunch Dip* vs *Morning Peak*), and links straight to `hyperfocus_allowlist` / break scheduling.
2. **Post-Focus Dopamine Crash Detection**: Scans closed focus `TimeSessionEntity` runs (`>= 25m`) followed within 15 minutes by `WASTED_LEAK` intervals (`>= 10m`). Surfaces actionable nudge when recurring (`>= 2` times in 7d or `>= 15m` today) to chain a 5-minute decompression timer.
3. **Energy-Matched Efficiency (Borbély Curve × Time Usage)**: Evaluates `Deep Focus` and `Wasted / Leak` directly against `CircadianEnergyService` (`usableEnergy` & `EnergyPhase`), quantifying **High-Energy Waste** (leaks while `usableEnergy >= 65%`) and **Low-Energy Grind** (`HIGH`-effort work executed below `40%` energy).
4. **Procrastination Displacement & Goal Alignment**:
   - Detects when `WASTED_LEAK >= 30m` coincides with unstarted high-postpone tasks (`postponeCount >= 2` or `isFrog == true`) and offers a 1-tap **5-minute Doorway Focus** launch (`focus_v2/{taskId}?mode=JUST_5_MIN`) right from Vault.
   - Computes **Goal Alignment %**: share of `Deep Focus` minutes spent on tasks linked to active `GoalEntity` rows (`goalId != null`) or Frogs vs. unlinked ad-hoc tasks.
5. **Sleep → Next-Day Leak Correlation**: Over `7D`, `Month`, `Past X Days`, and `All Time`, compares average daily `WASTED_LEAK` following short sleep (`< 6.5h`) vs. adequate sleep (`>= 7h`) whenever `>= 2` sample days exist in both cohorts.
6. **Smart Gap Guessing & Micro-Gap Coalescing**: Coalesces noisy `< 15m` micro-transitions out of Blind Spot prompts and predicts the likeliest label (`scheduled task`, `recent same-hour habit`, or `EnergyPhase` match) for every gap `>= 30m`.
7. **AI Coach Enrichment (`calibrateAiCoach` / Gemini BYOK)**: Serializes top discovered patterns (`dangerHourWindow`, `goalAlignmentPct`, `highEnergyWasteMinutes`, `postFocusCrashCount`, `topWasteSinks`) into `timeUsage7d` inside the existing bundled `WeeklyAvoidanceAudit` prompt—zero extra API requests.

#### `Brief & Logbook` View
1. `VaultDailyBriefCard` (Smart Assistant Brief + Energy pill + Refresh Coach)
2. `VaultTodayLogbookCard` (8 daily check-in tiles + 1-Cup hydration counter — logging a meal/nap/workout/sleep here updates `Time Usage` immediately!)
3. Quick Records Row: `Quick Notes` (`notes`) + `Completed History` (`history`)
4. `WeeklyAiFrictionAuditCard` (Frequently postponed tasks + AI Chrono-Coach & Avoidance Audit — `calibrateAiCoach()` enriched with `timeUsage7d` JSON summarizing 7-day 5-bucket totals, peak-hour waste, and top distracting apps!)
5. Collapsed `Advanced Science & Focus Tools` Drawer:
   - `BorbelyTwoProcessDeepDiveCard` (Process C, Process S, signal confidence, MEQ Quiz & Sleep Logs links)
   - `CircadianDensityHeatmapCard` (24-Hr focus density bars)
   - `UlyssesCommitmentsCard`
   - `IdentityAffirmationsCard`

#### Explicit Fate of Existing Components (Keep / Fuse / Delete)

| Existing Component / Screen | Fate | Rationale |
| :--- | :--- | :--- |
| `AnalyticsScreen.kt` & `AnalyticsViewModel.kt` | **DELETE** | Replaced completely by unified Vault; remove `"analytics"` NavHost route & `ToolsSheet` entry. |
| `TodayCard`, `OverallProgressCard`, `FocusTimeCard`, `VaultWeeklyProgressCard` | **DELETE** | Redundant summary tiles replaced by the 5-bucket Time Budget & Period Switcher. |
| `XpCard`, `MorningCalibrationCard`, `NeuroBoostCard`, `QuadrantCard`, `PriorityCard`, `HabitsCard`, `RecurrenceAndScheduleCard`, `CommitmentsCard` (in `AnalyticsScreen`) | **DELETE** | Low-signal vanity/algorithm-debug/lifetime-task-count clutter. |
| `MapeCard` / `SmapeCard` / `EstimatedTimeCard` / `VelocityAndAccuracyCard` | **FUSE** | Consolidated into Card 2 insights & the tap-through `"Calibration & Friction Details"` sheet (with `"Reset Estimation Data"` preserved). |
| `PeakHourCard` & `CircadianSynchronyAndEfficiencyRow` | **FUSE** | Upgraded into Borbély-curve Energy-Matched Efficiency (covering both high-energy Focus and high-energy Waste). |
| `SevenDayTrendCard` | **FUSE & UPGRADE** | Upgraded into the adaptive stacked trend bars inside Card 1 (`7D`, `Month`, `All Time`). |
| `InterruptionTelemetryCard` & `CognitiveFrictionRadarCard` | **FUSE** | Consolidated into Post-Focus Crash / Friction insights & the Calibration Details sheet. |
| `ProcrastinationCard` | **FUSE** | Already fed into `WeeklyAiFrictionAuditCard`; show top chronically postponed tasks succinctly there. |
| `DeepHubNavigationCard`, `InsightsTabbedUpgradesV2.kt` (`UpgradedInsightsHubV2`), `ExecutiveMomentumCard`, `NeuroscienceInterventionsCard` | **DELETE** | Dead/superseded composables. |
| `HistoryScreen` & `SleepLogsScreen` | **KEEP** | `HistoryScreen` remains the searchable archive of completed tasks; `SleepLogsScreen` remains the Health Connect & detailed sleep editor. Both link smoothly with `LogTimeBlockSheet`. |
| `LogTimeScreen` & `ManualTimeLogSheet` | **UPGRADE / REPLACE** | Rebuilt around `LogTimeBlockSheet` so `"log_time"` route supports any past date and all categories. |

---

## 6. Domain Contracts & `TimeUsageLedgerService` Sketch

A new pure domain service `TimeUsageLedgerService` (bound in `DomainServiceModule`) computes reports off the main thread (`Dispatchers.Default`):

- **Input**:
  - `windowStartMillis: Long`, `windowEndMillis: Long`, `isTodayPartial: Boolean`, `nowMillis: Long`, `zoneId: ZoneId`
  - `tasks: List<TaskEntity>`, `timeSessions: List<TimeSessionEntity>`, `sleepLogs: List<SleepLogEntity>`, `activityLogs: List<TimeActivityLogEntity>`, `appUsageSnapshots: List<DailyAppUsageSnapshotEntity>`, `appCategoryRules: List<AppCategoryRuleEntity>`, `protectedSlots: List<ProtectedTimeSlot>`, `prefs: UserPreferences`
  - Optional live focus session state (`FocusService.ActiveSessionState?`)
- **Output (`TimeUsageReport`)**:
  - `windowDurationMinutes: Int`
  - `awakeWindowDurationMinutes: Int` (total window minus sleep, backing the Awake Donut Ring & Sleep pill)
  - `sleepSummary: SleepPeriodSummary` (`totalMinutes`, `avgMinutesPerNight`, `hasEstimatedAutoDefault`)
  - `bucketTotalsMinutes: Map<TimeBucket, Int>` (exact sum == `windowDurationMinutes`)
  - `periodComparison: PeriodComparisonDelta?` (previous equal-length period deltas per bucket + daily averages for multi-day views)
  - `topSinks: List<TopTimeSinkItem>` (merged by task / `packageName` / activity label, sorted descending by duration with app/category metadata)
  - `trendSlices: List<TrendBucketSlice>` (daily slices for `<= 31d`, weekly/monthly slices for `> 31d` / `All Time`)
  - `ribbonSegments: List<TimeRibbonSegment>` (non-overlapping contiguous `[start, end, bucket, title, sourceRef]` for single-day ribbon, including `INVISIBLE` gaps)
  - `groupedBucketItems: Map<TimeBucket, List<GroupedTimeItem>>` (grouped totals + underlying editable `LedgerBlockRef` items)
  - `insights: List<TimeLeakInsight>` (top 2–3 ranked cross-signal findings with optional 1-tap `InsightAction` target: `TagGap`, `StartDoorwayFocus(taskId)`, `OpenHyperFocus`, `StartBreakTimer`, `ConfirmSleep`)
  - `smartGapGuesses: Map<Long, SmartGapGuess>` (pre-ranked guess per `gapStartMillis` using scheduled tasks, recurring habits, and `EnergyPhase`)
  - `pendingProtectedSlots: List<PendingProtectedSlotItem>` (Today's unconfirmed/unskipped slots with `slotStart <= now`)
  - `unclassifiedApps: List<UnclassifiedAppCandidate>` (top Today apps `>= 15m` with `bucket == "UNCLASSIFIED"` awaiting 1-tap classification)
  - `intelligenceSummary: TimeIntelligenceDetails` (goal alignment %, danger hour window, post-focus crash count, energy-matched focus/waste minutes, sleep-to-waste correlation, focus interruptions, estimation calibration & sMAPE)

---

## 7. What Is Left to the Builder

- Exact Compose Canvas/Row geometry, animations, and semantic color mapping from `NeuroFlowThemeV2Colors` / `NeuroFlowPaletteV2`.
- Exact SQL DDL syntax for `MIGRATION_31_32` (`time_activity_logs`, `daily_app_usage_snapshots`, `app_category_rules`), DAO Flow queries, and Room schema JSON export (`32.json`).
- One scalar key `lastEveningGapWrapUpEpochDay: Long = 0L` in `UserPreferencesDataStore` (complying with ADR-004 scalar freeze) + app-reopen gap detection hook in `SmartAssistantViewModel`.
- Throttling/caching strategy for Today's lazy `UsageStatsManager` refresh so recompositions never hammer `UsageStatsManager` IPC.
- Specific unit tests for `TimeUsageLedgerService` (sweep-line overlaps, midnight slicing, Today partial window, `AUTO_DEFAULT` sleep priority, `PtsCategory` mapping, `overrideAutoSnapshot`), `TimeUsageIntelligenceEngineTest` (danger hour, post-focus crash, energy-matched efficiency, goal alignment, procrastination displacement, sleep correlation, smart gap guessing), `RoomMigration31To32Test`, `DailyAppUsageSyncServiceTest`, `ProtectedSlotCheckInTest`, `GapCatchUpTest`, `InsightsViewModelV2Test`, and updating existing navigation/audit tests that assert on the retired `"analytics"` route.
