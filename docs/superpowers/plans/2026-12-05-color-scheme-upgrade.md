# Multi-Preset Color Scheme Upgrade Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the generic AI-styled default palette with a curated multi-preset color system (`NORDIC_INK` default, `EUCALYPTUS_STONE`, `CLASSIC`), retire the silent Material You override, and unify every Compose screen, HyperFocus view, note swatch, and home widget onto the active preset's semantic tokens.

**Architecture:** Add a scalar `AppColorScheme` preference backed by `UserPreferencesDataStore` and `CloudBackupManager`, expand `NeuroFlowThemeV2.kt` and `NeuroFlowComponentsV2.kt` into a preset-keyed token registry (`Light`, `Dark`, `AMOLED`, `onPrimary`, `EnergyPhase` accents, and surface wash/border metadata) keeping existing reactive `NeuroFlowThemeV2Colors` / `NeuroFlowPaletteV2` call sites intact, then migrate V2 raw literals, legacy `NeuroFlowColors` screens, HyperFocus activities/screens, and XML home widgets onto those tokens.

**Tech Stack:** Kotlin, Android Jetpack Compose Material 3, Hilt, Preferences DataStore, WorkManager `RemoteViews`, Kotest `StringSpec` / JUnit 4 / Robolectric / MockK.

**Spec:** [docs/superpowers/specs/2026-12-05-color-scheme-upgrade-design.md](file:///home/takian/.gemini/antigravity/worktrees/PROCUS/upgrade_color_scheme/docs/superpowers/specs/2026-12-05-color-scheme-upgrade-design.md)

## Global Constraints

- **ADR-004 DataStore:** `UserPreferences` remains strictly scalar primitives (`colorScheme: AppColorScheme`, key `"color_scheme"`), and theme-observing collectors (`MainActivity`, `SettingsViewModel`) must track `colorScheme` in `distinctUntilChanged` where used.
- **No Material You Split:** `dynamicColorEnabled` defaults to `false`, is omitted from Settings UI, and `NeuroFlowThemeV2` never invokes `dynamicDarkColorScheme` / `dynamicLightColorScheme`.
- **HyperFocus Boundaries:** `HyperFocusHomeScreen` keeps `#050505` focus-shield background; `BlockingOverlayScreen`, `GateTaskScreen`, `GatewayScreen`, and `EndSessionGateScreen` stay dark-only (`darkTheme = true`); `AllowlistSettingsScreen`, `RewardsScreen`, `PlanningPromptScreen`, `HomeRoleSetupScreen`, and `PermissionSetupScreen` follow host Light/Dark/AMOLED.
- **Preserved Adversarial Test Contracts:** `NeuroFlowThemeV2.kt` retains `LocalIsDarkTheme provides darkTheme // LocalIsDarkTheme provides true` and `NeuroFlowThemeV2Colors.Static*` constants; `NoteColors` dark items maintain luminance `<= 0.05` and WCAG `>= 7.0:1` (`StaticTextPrimary`) / `>= 4.5:1` (`StaticTextSecondary`).
- **Build & Memory Safety (`AGENTS.md`):** Always run `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1` (JVM ceiling `-Xmx2048m -XX:MaxMetaspaceSize=512m`).

## Review Focus

1. **Corrupt or unknown `"color_scheme"` preference / backup string:** Must safely fall back to `AppColorScheme.NORDIC_INK` (or existing preference in `fromBackupMap`) without throwing `IllegalArgumentException` — pinned in Task 1.
2. **Legacy `dynamicColorEnabled = true` restored from disk or backup:** Even if `dynamicColor = true` is passed to `NeuroFlowThemeV2`, Material 3 `colorScheme` must stay pinned to the active `AppColorScheme` — pinned in Task 2.
3. **Light mode with `amoledDark = true`:** `amoledDark` must never turn Light mode surfaces black when `darkTheme == false` — pinned in Task 2.
4. **Filled accent button contrast across all `3 presets x 3 modes`:** `onAccentColor` / `onPrimary` must achieve `>= 4.5:1` WCAG AA contrast on `NORDIC_INK`, `EUCALYPTUS_STONE`, and `CLASSIC` without returning light background ink on Light-mode amber — pinned in Task 2.
5. **HyperFocus interceptor vs setup sheet in Light mode:** Interceptors stay dark-only with high text contrast while `HomeRoleSetupScreen` / `PermissionSetupScreen` adapt cleanly to Light surfaces — pinned in Task 6.

---

### Task 1: Domain Enum, DataStore Persistence & Backup Sync

**Files:**
- Modify: `app/src/main/java/com/neuroflow/app/domain/model/Enums.kt`
- Modify: `app/src/main/java/com/neuroflow/app/data/local/UserPreferencesDataStore.kt`
- Modify: `app/src/main/java/com/neuroflow/app/data/sync/CloudBackupManager.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/settings/SettingsViewModel.kt`
- Test: `app/src/test/java/com/neuroflow/app/data/local/UserPreferencesAndBackupRoundTripTest.kt`
- Test: `app/src/test/java/com/neuroflow/app/data/sync/CloudBackupManagerTest.kt`
- Test: `app/src/test/java/com/neuroflow/app/presentation/settings/SettingsViewModelPreferencePersistenceTest.kt`

**Interfaces:**
- Produces:
  - `enum class AppColorScheme(val displayName: String, val subtitle: String)` (`NORDIC_INK`, `EUCALYPTUS_STONE`, `CLASSIC`)
  - `UserPreferences.colorScheme: AppColorScheme = AppColorScheme.NORDIC_INK`
  - `UserPreferences.dynamicColorEnabled: Boolean = false`
  - `suspend fun UserPreferencesDataStore.setColorScheme(scheme: AppColorScheme)`
  - `fun SettingsViewModel.setColorScheme(scheme: AppColorScheme)`

- [ ] **Step 1: Add failing tests for `AppColorScheme` defaults, unknown fallback, backup round-trip, and `SettingsViewModel.setColorScheme`**

Add test cases to:
- `UserPreferencesAndBackupRoundTripTest.kt`:
  - `UserPreferences()` defaults `colorScheme` to `AppColorScheme.NORDIC_INK` and `dynamicColorEnabled` to `false`.
  - `prefsDataStore.setColorScheme(AppColorScheme.EUCALYPTUS_STONE)` persists across reads.
  - Corrupt DataStore string `"UNKNOWN_SCHEME"` under `stringPreferencesKey("color_scheme")` resolves to `AppColorScheme.NORDIC_INK`.
- `CloudBackupManagerTest.kt`:
  - `toBackupMap()` emits `"colorScheme" -> "EUCALYPTUS_STONE"`; `fromBackupMap(mapOf("colorScheme" to "CLASSIC"))` yields `AppColorScheme.CLASSIC`; `fromBackupMap(mapOf("colorScheme" to "BAD_VALUE"))` keeps current `colorScheme`.
- `SettingsViewModelPreferencePersistenceTest.kt`:
  - `viewModel(prefsDataStore).setColorScheme(AppColorScheme.EUCALYPTUS_STONE)` updates `colorScheme` via `updatePreferences`.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.data.local.UserPreferencesAndBackupRoundTripTest" --tests "com.neuroflow.app.data.sync.CloudBackupManagerTest" --tests "com.neuroflow.app.presentation.settings.SettingsViewModelPreferencePersistenceTest"`
Expected: FAIL (`Unresolved reference: AppColorScheme` / `colorScheme`).

- [ ] **Step 3: Implement `AppColorScheme`, DataStore read/write paths, backup mapping, and `SettingsViewModel.setColorScheme`**

1. In `Enums.kt`, add `AppColorScheme(val displayName: String, val subtitle: String)` with `NORDIC_INK`, `EUCALYPTUS_STONE`, `CLASSIC` matching Spec §5.1.
2. In `UserPreferencesDataStore.kt`:
   - Add `val colorScheme: AppColorScheme = AppColorScheme.NORDIC_INK` and change `val dynamicColorEnabled: Boolean = false` in `UserPreferences`.
   - Add `val COLOR_SCHEME = stringPreferencesKey("color_scheme")` in `Keys`.
   - Parse `colorScheme` safely in **both** `preferencesFlow` (`~line 436`) and `updatePreferences` (`~line 689`) using `runCatching { AppColorScheme.valueOf(prefs[Keys.COLOR_SCHEME] ?: AppColorScheme.NORDIC_INK.name) }.getOrDefault(AppColorScheme.NORDIC_INK)`.
   - Flip both `prefs[Keys.DYNAMIC_COLOR_ENABLED] ?: false` reads (`lines 539 & 792`).
   - Persist `prefs[Keys.COLOR_SCHEME] = updated.colorScheme.name` in `updatePreferences` (`~line 867`) and add `suspend fun setColorScheme(scheme: AppColorScheme) { updatePreferences { it.copy(colorScheme = scheme) } }`.
3. In `CloudBackupManager.kt`: add `put("colorScheme", colorScheme.name)` in `toBackupMap()` and `colorScheme = str("colorScheme")?.let { runCatching { AppColorScheme.valueOf(it) }.getOrNull() } ?: colorScheme` in `fromBackupMap()`.
4. In `SettingsViewModel.kt`: add `fun setColorScheme(scheme: AppColorScheme)` updating preferences and safely calling `runCatching { FocusWidgetUpdateWorker.enqueueImmediateUpdate(context) }` (also enqueue in `setTheme` and when `amoledDarkEnabled` changes via `updatePreferences`).

- [ ] **Step 4: Run targeted tests to verify pass**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.data.local.UserPreferencesAndBackupRoundTripTest" --tests "com.neuroflow.app.data.sync.CloudBackupManagerTest" --tests "com.neuroflow.app.presentation.settings.SettingsViewModelPreferencePersistenceTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/neuroflow/app/domain/model/Enums.kt \
  app/src/main/java/com/neuroflow/app/data/local/UserPreferencesDataStore.kt \
  app/src/main/java/com/neuroflow/app/data/sync/CloudBackupManager.kt \
  app/src/main/java/com/neuroflow/app/presentation/settings/SettingsViewModel.kt \
  app/src/test/java/com/neuroflow/app/data/local/UserPreferencesAndBackupRoundTripTest.kt \
  app/src/test/java/com/neuroflow/app/data/sync/CloudBackupManagerTest.kt \
  app/src/test/java/com/neuroflow/app/presentation/settings/SettingsViewModelPreferencePersistenceTest.kt
git commit -m "feat(theme): add AppColorScheme persistence, backup sync, and disable silent dynamicColor"
```

---

### Task 2: Multi-Preset Theme Engine & Component Tokens

**Files:**
- Modify: `app/src/main/java/com/neuroflow/app/presentation/v2/theme/NeuroFlowThemeV2.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/v2/theme/NeuroFlowComponentsV2.kt`
- Create: `app/src/test/java/com/neuroflow/app/presentation/v2/theme/NeuroFlowThemeV2ContrastTest.kt`
- Verify: `app/src/test/java/com/neuroflow/app/adversarial/Milestone1ParityAdversarialTest.kt`, `app/src/test/java/com/neuroflow/app/presentation/v2/Phase4TriptychViewModelIntegrationTest.kt`

**Interfaces:**
- Consumes: `AppColorScheme` (Task 1)
- Produces:
  - `data class NeuroFlowSemanticPalette(..., val onPrimary: Color = Color.White, val ambientTopAlphaDark: Float = 0.16f, val ambientTopAlphaLight: Float = 0.09f, val ambientMidAlphaDark: Float = 0.05f, val ambientMidAlphaLight: Float = 0.025f, val useSpecularBorders: Boolean = true, val surgeAccent: Color = ..., val windDownAccent: Color = ..., val crashAccent: Color = ...)`
  - `fun resolveThemePalettes(colorScheme: AppColorScheme, darkTheme: Boolean, amoledDark: Boolean): Pair<NeuroFlowSemanticPalette, NeuroFlowExtendedColors>`
  - `fun buildMaterialColorScheme(colorScheme: AppColorScheme, darkTheme: Boolean, amoledDark: Boolean): ColorScheme`
  - `fun NeuroFlowThemeV2(darkTheme: Boolean = isSystemInDarkTheme(), amoledDark: Boolean = false, dynamicColor: Boolean = false, colorScheme: AppColorScheme = AppColorScheme.NORDIC_INK, content: @Composable () -> Unit)`
  - `NeuroFlowThemeV2Colors.OnPrimary`
  - `NeuroFlowPaletteV2.onAccentColor(accent: Color): Color` and `@Composable @ReadOnlyComposable fun onAccentColorForTheme(accent: Color): Color`
  - Unified `phaseAccentColor(phase: EnergyPhase, palette: NeuroFlowSemanticPalette, colors: NeuroFlowExtendedColors)` and `NeuroFlowPaletteV2.accentForPhase(phase: EnergyPhase)`

- [ ] **Step 1: Write failing unit tests in `NeuroFlowThemeV2ContrastTest.kt`**

Test every preset (`NORDIC_INK`, `EUCALYPTUS_STONE`, `CLASSIC`) across all 3 modes (`Light`, `Dark`, `AMOLED`) plus edge inputs:
1. `resolveThemePalettes(scheme, darkTheme = false, amoledDark = true)` returns the Light palette (`!isDark`, non-black background).
2. `buildMaterialColorScheme(scheme, darkTheme, amoledDark = false)` ignores any `dynamicColor = true` override in `NeuroFlowThemeV2` and uses `palette.primaryIndigo` and `palette.onPrimary`.
3. `textPrimary` and `textSecondary` on `background`, `surface`, and `surfaceElevated` meet WCAG AA `>= 4.5:1` across all 9 combinations (`3 presets x 3 modes`).
4. `onAccentColor(accent)` achieves `>= 4.5:1` on Nordic/Eucalyptus `primaryIndigo`, `energyPeakMint`, `energyModerateAmber`, `energyLowCoral` and returns `Color.White` on `CLASSIC` `0xFF6366F1`.
5. `phaseAccentColor(phase, palette, colors)` covers every `EnergyPhase.entries` value without throwing or returning `Color.Unspecified`.
6. Wash alphas: `NORDIC_INK` and `EUCALYPTUS_STONE` have `ambientTopAlphaDark == 0.045f`, `ambientTopAlphaLight == 0.03f`, `useSpecularBorders == false`; `CLASSIC` has `0.16f`, `0.09f`, `useSpecularBorders == true`.

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2ContrastTest"`
Expected: FAIL (`Unresolved reference: resolveThemePalettes` / `buildMaterialColorScheme`).

- [ ] **Step 3: Implement multi-preset palettes, Material 3 builder, wash/border metadata, and WCAG `onAccentColor` in `NeuroFlowThemeV2.kt` & `NeuroFlowComponentsV2.kt`**

1. In `NeuroFlowThemeV2.kt`:
   - Extend `NeuroFlowSemanticPalette` with `onPrimary`, wash alpha properties, `useSpecularBorders`, and `surgeAccent` / `windDownAccent` / `crashAccent` (with backward-compatible defaults).
   - Define exact palettes from Spec §5.2 for `NORDIC_INK` (`NordicDarkSemanticPalette`, `NordicAmoledSemanticPalette`, `NordicLightSemanticPalette`, plus `NordicDarkExtendedColors`, `NordicAmoledExtendedColors`, `NordicLightExtendedColors`) and `EUCALYPTUS_STONE` (`Eucalyptus*`), keeping `CLASSIC` mapped to existing `Dark*`/`Amoled*`/`Light*` definitions.
   - Implement pure `resolveThemePalettes(colorScheme, darkTheme, amoledDark)` (note: `amoledDark` only applies when `darkTheme == true`) and `buildMaterialColorScheme(colorScheme, darkTheme, amoledDark)` (using `palette.onPrimary` and `extendedColors.*Container`).
   - Update `NeuroFlowThemeV2(...)` signature to accept `colorScheme: AppColorScheme = AppColorScheme.NORDIC_INK`, bypass `dynamicDarkColorScheme`/`dynamicLightColorScheme` completely, and preserve `LocalIsDarkTheme provides darkTheme // LocalIsDarkTheme provides true` plus `NeuroFlowThemeV2Colors.Static*` constants unchanged.
   - Expose `NeuroFlowThemeV2Colors.OnPrimary` (`current.onPrimary`) and unify `phaseAccentColor(phase, palette, colors)` (preserving existing 2-arg `phaseAccentColor(phase, colors)` overload delegating to current `LocalNeuroFlowPalette.current` for call compatibility).
2. In `NeuroFlowComponentsV2.kt`:
   - Update `NeuroFlowPaletteV2.accentForPhase(phase)` to delegate directly to `phaseAccentColor(phase, LocalNeuroFlowPalette.current, LocalNeuroFlowColors.current)`.
   - Update `NeuroFlowPaletteV2.specularBorderBrush(accent, alphaBoost)` to inspect `LocalNeuroFlowPalette.current.useSpecularBorders`: when `false`, render a crisp flat hairline gradient (`border.copy(alpha = 0.72f)` when `accent == BorderSubtle`, or subtle `accent.copy(alpha = (0.24f * alphaBoost).coerceIn(0f, 1f))` to `BorderSubtle.copy(alpha = 0.65f)`); when `true` (`CLASSIC`), keep existing specular highlight.
   - Update `PhaseAmbientScreenContainer` to read `ambientTopAlphaDark/Light` and `ambientMidAlphaDark/Light` from `LocalNeuroFlowPalette.current`.
   - Update `NeuroFlowPaletteV2.onAccentColor(accent)` (and add `@Composable @ReadOnlyComposable fun onAccentColorForTheme(accent: Color): Color`) to compare WCAG 2.1 contrast ratios `(White vs accent)` vs `(darkInk vs accent)` so `>=` preserves `Color.White` on near-ties (`CLASSIC` `#6366F1`) and guarantees `>= 4.5:1` across Nordic & Eucalyptus dark accents.

- [ ] **Step 4: Run contrast tests and existing adversarial tests**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.presentation.v2.theme.NeuroFlowThemeV2ContrastTest" --tests "com.neuroflow.app.adversarial.Milestone1ParityAdversarialTest" --tests "com.neuroflow.app.presentation.v2.Phase4TriptychViewModelIntegrationTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/neuroflow/app/presentation/v2/theme/NeuroFlowThemeV2.kt \
  app/src/main/java/com/neuroflow/app/presentation/v2/theme/NeuroFlowComponentsV2.kt \
  app/src/test/java/com/neuroflow/app/presentation/v2/theme/NeuroFlowThemeV2ContrastTest.kt
git commit -m "feat(theme): implement Nordic Ink, Eucalyptus & Stone, and Classic preset engine"
```

---

### Task 3: Main Entry Wiring, `ToolsSheet` & Appearance Settings Picker

**Files:**
- Modify: `app/src/main/java/com/neuroflow/app/MainActivity.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/v2/navigation/NeuroFlowAppV2.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/settings/SettingsScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/settings/SettingsSystemSubPages.kt`
- Create: `app/src/test/java/com/neuroflow/app/presentation/settings/AppearanceSettingsLogicTest.kt`

**Interfaces:**
- Consumes: `AppColorScheme`, `resolveThemePalettes`, `NeuroFlowThemeV2(..., colorScheme)`, `SettingsViewModel.setColorScheme`
- Produces: `NeuroFlowAppV2(..., colorScheme: AppColorScheme = AppColorScheme.NORDIC_INK)`, `formatAppearanceSubtitle(prefs: UserPreferences): String`

- [ ] **Step 1: Write failing unit tests in `AppearanceSettingsLogicTest.kt`**

Test:
- `formatAppearanceSubtitle(UserPreferences(colorScheme = AppColorScheme.NORDIC_INK, theme = AppTheme.SYSTEM, amoledDarkEnabled = false))` returns `"Nordic Ink · System theme"`.
- `formatAppearanceSubtitle(UserPreferences(colorScheme = AppColorScheme.EUCALYPTUS_STONE, theme = AppTheme.DARK, amoledDarkEnabled = true, identityLabel = "Builder"))` returns `"Eucalyptus & Stone · Dark theme · AMOLED · Builder"`.
- `resolveThemePalettes(scheme, darkTheme, amoledDark)` supplies distinct 4-swatch preview sets (`background`, `surface`, `primaryIndigo`, `energyPeakMint`) for each `AppColorScheme.entries`.

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.presentation.settings.AppearanceSettingsLogicTest"`
Expected: FAIL (`Unresolved reference: formatAppearanceSubtitle`).

- [ ] **Step 3: Wire `colorScheme` through `MainActivity`, `NeuroFlowAppV2`, `SettingsScreen`, and build preset picker in `SettingsSystemSubPages`**

1. In `MainActivity.kt`:
   - Add `old.colorScheme == new.colorScheme` to `distinctUntilChanged` (`~line 278`).
   - Pass `colorScheme = preferences?.colorScheme ?: AppColorScheme.NORDIC_INK` to `NeuroFlowThemeV2(...)` (`line 319`) and `NeuroFlowAppV2(...)` (`line 551`).
2. In `NeuroFlowAppV2.kt`:
   - Add `colorScheme: AppColorScheme = AppColorScheme.NORDIC_INK` parameter and forward it to inner `NeuroFlowThemeV2(...)` (`line 219`).
   - Update `ToolsSheet` (`lines 727–741`) to build `ToolHubEntry` accents inside composition from `NeuroFlowThemeV2Colors` & `phaseAccentColor(EnergyPhase.SURGE)` instead of hardcoded Tailwind hexes (`0xFF38BDF8`, `0xFF10B981`, etc.).
3. In `SettingsScreen.kt`:
   - Extract `internal fun formatAppearanceSubtitle(prefs: UserPreferences): String` including `prefs.colorScheme.displayName`.
   - Pass `onSetColorScheme = { viewModel.setColorScheme(it) }` into `SettingsAppearanceAndIdentitySubPage`.
   - Replace remaining `NeuroFlowColors.TrackingRed` usages (`lines 291, 310`) with `NeuroFlowThemeV2Colors.RoseCoral`.
4. In `SettingsSystemSubPages.kt`:
   - Add `onSetColorScheme: (AppColorScheme) -> Unit` to `SettingsAppearanceAndIdentitySubPage`.
   - Add a **"Color Scheme"** picker rendering 3 selectable preset cards (`AppColorScheme.entries`) using `resolveThemePalettes(scheme, LocalNeuroFlowPalette.current.isDark, prefs.amoledDarkEnabled)` to display live 4-color swatch circles alongside `scheme.displayName` and `scheme.subtitle` (`testTag("color_scheme_${scheme.name}")`). Keep no Material You toggle.
   - Replace `NeuroFlowColors.TrackingRed` (`lines 581–582`) with `NeuroFlowThemeV2Colors.RoseCoral`.

- [ ] **Step 4: Run targeted tests**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.presentation.settings.AppearanceSettingsLogicTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/neuroflow/app/MainActivity.kt \
  app/src/main/java/com/neuroflow/app/presentation/v2/navigation/NeuroFlowAppV2.kt \
  app/src/main/java/com/neuroflow/app/presentation/settings/SettingsScreen.kt \
  app/src/main/java/com/neuroflow/app/presentation/settings/SettingsSystemSubPages.kt \
  app/src/test/java/com/neuroflow/app/presentation/settings/AppearanceSettingsLogicTest.kt
git commit -m "feat(settings): wire AppColorScheme entry points, ToolsSheet accents, and Appearance preset picker"
```

---

### Task 4: V2 Flow, Plan, Focus & Upgrades Token Cleanup

**Files:**
- Modify: `app/src/main/java/com/neuroflow/app/presentation/v2/flow/EnhancedCircadianEnergyGraph.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/v2/plan/PlanScreenV2.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/v2/focus/FocusScreenV2.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/v2/focus/FocusHyperFocusChip.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/v2/flow/FlowBioQuickPopups.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/v2/flow/FlowRemindersAndShutdown.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/v2/flow/CircadianHeroBarometer.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/v2/common/SecondaryScreensUpgradesV2.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/v2/settings/HyperFocusNotesAndSettingsUpgradesV2.kt`
- Create: `app/src/test/java/com/neuroflow/app/presentation/v2/V2ColorTokenAuditTest.kt`

**Interfaces:**
- Consumes: `phaseAccentColor`, `NeuroFlowPaletteV2.accentForPhase`, `NeuroFlowPaletteV2.onAccentColorForTheme`, `NeuroFlowThemeV2Colors.OnPrimary`

- [ ] **Step 1: Write failing source-audit test in `V2ColorTokenAuditTest.kt`**

Assert that none of the 9 V2 files above contain raw `Color(0x` literals (`#0A0B0E`, `#042F2E`, `#06B6D4`, `#6366F1`, `#A78BFA`, etc.).

- [ ] **Step 2: Run audit test to verify it fails**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.presentation.v2.V2ColorTokenAuditTest"`
Expected: FAIL (reports existing `Color(0x` lines in `EnhancedCircadianEnergyGraph.kt`, `PlanScreenV2.kt`, `FocusScreenV2.kt`, etc.).

- [ ] **Step 3: Replace all raw hex colors in the 9 V2 files with semantic theme tokens**

1. `EnhancedCircadianEnergyGraph.kt`: replace hardcoded `SurgeCyan`, `InertiaLavender`, `CrashRust`, `TroughNavy`, `RestoringMint`, `MORNING_RAMP` with `phaseAccentColor(phase)`.
2. `PlanScreenV2.kt`: replace inline phase gradient `when (snap.phase)` (`lines 2571–2579`) with `NeuroFlowPaletteV2.accentForPhase(snap.phase)` and replace hardcoded CTA foregrounds if any with `NeuroFlowPaletteV2.onAccentColorForTheme(...)`.
3. `FocusScreenV2.kt` (`lines 1515, 2314, 2449`), `FlowBioQuickPopups.kt` (`line 665`), `FlowRemindersAndShutdown.kt` (`line 433`), `CircadianHeroBarometer.kt` (`lines 2003, 2161`), `SecondaryScreensUpgradesV2.kt` (`line 131`), `HyperFocusNotesAndSettingsUpgradesV2.kt` (`line 125`), `FocusHyperFocusChip.kt`: replace hardcoded `Color(0xFF0A0B0E)` / `Color(0xFF042F2E)` / `Color(0xFF062318)` / `Color(0xFF06B6D4)` / `Color(0xFFA78BFA)` / `Color(0xFFC4B5FD)` with `NeuroFlowPaletteV2.onAccentColorForTheme(containerAccent)`, `NeuroFlowThemeV2Colors.OnPrimary`, `phaseAccentColor(EnergyPhase.SURGE)`, and `phaseAccentColor(EnergyPhase.INERTIA)`.
4. Check `FlowScreenV2.kt`, `GoalsHubScreenV2.kt`, `SmartTaskComposerSheetV2.kt`, `DailyBlueprintBottomSheet.kt` for filled primary/emerald buttons still forcing `Color.White` on dark accents (`#6B98F8`, `#54A886`) and switch those button `contentColor`s to `NeuroFlowThemeV2Colors.OnPrimary` / `NeuroFlowPaletteV2.onAccentColorForTheme(...)` if needed (list exact modified files in commit).

- [ ] **Step 4: Run audit test and V2 test suite**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.presentation.v2.V2ColorTokenAuditTest" --tests "com.neuroflow.app.presentation.v2.Phase4TriptychViewModelIntegrationTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/neuroflow/app/presentation/v2/ \
  app/src/test/java/com/neuroflow/app/presentation/v2/V2ColorTokenAuditTest.kt
git commit -m "refactor(ui-v2): unify remaining V2 phase graphs and CTA foregrounds onto semantic tokens"
```

---

### Task 5: Legacy Screens, Common Utilities & Note Swatches Migration

**Files:**
- Modify: `app/src/main/java/com/neuroflow/app/presentation/notes/NoteColors.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/common/TimeUtils.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/common/WeeklyPlanUtils.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/common/FrogConfetti.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/analytics/AnalyticsScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/history/HistoryScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/settings/MEQQuizScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/settings/PriorityWeightsScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/settings/SleepLogsScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/settings/SettingsEnergyAndFocusSubPages.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/schedule/ProtectedSlotBottomSheet.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/onboarding/OnboardingScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/onboarding/AppGuideScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/common/theme/Color.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/common/theme/Theme.kt`
- Create: `app/src/test/java/com/neuroflow/app/presentation/common/NoteColorsAndLegacyAuditTest.kt`
- Verify: `app/src/test/java/com/neuroflow/app/adversarial/Milestone1ParityAdversarialTest.kt`

**Interfaces:**
- Consumes: `NeuroFlowThemeV2Colors`, `NeuroFlowPaletteV2`, `LocalNeuroFlowColors`, `LocalNeuroFlowPalette`, `phaseAccentColor`

- [ ] **Step 1: Write failing tests in `NoteColorsAndLegacyAuditTest.kt`**

Test:
1. All `NoteColors.items` dark colors meet luminance `<= 0.05` and WCAG AA `>= 4.5:1` / AAA `>= 7.0:1` across all 3 presets' `textPrimary` & `textSecondary` in Dark & AMOLED; all light colors meet luminance `> 0.50` and `>= 4.5:1` contrast against Light `textPrimary` across all 3 presets.
2. Source audit asserts zero imports or usages of `NeuroFlowColors` across `presentation/` and zero `Color(0x` literals in `AnalyticsScreen.kt`, `HistoryScreen.kt`, `MEQQuizScreen.kt`, `PriorityWeightsScreen.kt`, `SleepLogsScreen.kt`, `SettingsEnergyAndFocusSubPages.kt`, `ProtectedSlotBottomSheet.kt`, `AppGuideScreen.kt`, `TimeUtils.kt`, `WeeklyPlanUtils.kt`, and `FrogConfetti.kt`.

- [ ] **Step 2: Run audit test to verify it fails**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.presentation.common.NoteColorsAndLegacyAuditTest"`
Expected: FAIL (reports `NeuroFlowColors` usages and raw hex literals).

- [ ] **Step 3: Migrate legacy screens, utilities, and refine `NoteColors`**

1. `NoteColors.kt`: update the 9 swatch pairs (`DEFAULT`, `BUTTER`, `PEACH`, `CORAL`, `MINT`, `TEAL`, `SKY`, `LAVENDER`, `ROSE`) to softer editorial tints that satisfy `Milestone1ParityAdversarialTest` (`darkLum <= 0.05`, `lightLum > 0.50`, `>= 7.0:1` primary, `>= 4.5:1` secondary across all presets).
2. `TimeUtils.kt`: update `TagChip` to use `NeuroFlowPaletteV2.SurfaceElevated`, `BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder)`, and `NeuroFlowThemeV2Colors.TextPrimary`.
3. `WeeklyPlanUtils.kt`: map `getQuadrantBgColor` / `getQuadrantTextColor` to `LocalNeuroFlowColors.current` containers & semantic accents (`energyLowContainer`/`energyLow`, `energyPeakContainer`/`energyPeak`, `energyModerateContainer`/`energyModerate`, `surfaceElevated`/`textSecondary`).
4. `FrogConfetti.kt`: read celebratory particle colors from active `NeuroFlowThemeV2Colors` (`BioMint`, `SolarAmber`, `ElectricIndigo`, `DeepViolet`, `PulseCoral`) inside composable scope.
5. Migrate `AnalyticsScreen.kt`, `HistoryScreen.kt`, `MEQQuizScreen.kt`, `PriorityWeightsScreen.kt`, `SleepLogsScreen.kt`, `SettingsEnergyAndFocusSubPages.kt`, `ProtectedSlotBottomSheet.kt`, `OnboardingScreen.kt`, and `AppGuideScreen.kt` away from `NeuroFlowColors` and raw `Color(0x...)` onto `NeuroFlowThemeV2Colors`, `NeuroFlowPaletteV2`, `LocalNeuroFlowColors`, and `phaseAccentColor(...)`.
6. Mark `common/theme/Color.kt` (`NeuroFlowColors`) and `common/theme/Theme.kt` (`NeuroFlowTheme`) `@Deprecated` and delegate `NeuroFlowTheme` to `NeuroFlowThemeV2` so zero un-migrated callers remain.

- [ ] **Step 4: Run tests and `Milestone1ParityAdversarialTest`**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.presentation.common.NoteColorsAndLegacyAuditTest" --tests "com.neuroflow.app.adversarial.Milestone1ParityAdversarialTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/neuroflow/app/presentation/notes/NoteColors.kt \
  app/src/main/java/com/neuroflow/app/presentation/common/ \
  app/src/main/java/com/neuroflow/app/presentation/analytics/AnalyticsScreen.kt \
  app/src/main/java/com/neuroflow/app/presentation/history/HistoryScreen.kt \
  app/src/main/java/com/neuroflow/app/presentation/settings/ \
  app/src/main/java/com/neuroflow/app/presentation/schedule/ProtectedSlotBottomSheet.kt \
  app/src/main/java/com/neuroflow/app/presentation/onboarding/ \
  app/src/test/java/com/neuroflow/app/presentation/common/NoteColorsAndLegacyAuditTest.kt
git commit -m "refactor(ui-legacy): migrate sub-screens, utils, and NoteColors onto active preset tokens"
```

---

### Task 6: HyperFocus Activities, Interceptors & Setup Screens Unification

**Files:**
- Modify: `app/src/main/java/com/neuroflow/app/feature/hyperfocus/HyperFocusActivity.kt`
- Modify: `app/src/main/java/com/neuroflow/app/feature/hyperfocus/home/HyperFocusHomeActivity.kt`
- Modify: `app/src/main/java/com/neuroflow/app/feature/hyperfocus/home/HyperFocusHomeScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/feature/hyperfocus/screens/BlockingOverlayScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/feature/hyperfocus/gate/GateTaskScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/feature/hyperfocus/gate/GatewayScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/feature/hyperfocus/home/EndSessionGateScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/feature/hyperfocus/screens/EmergencyControl.kt`
- Modify: `app/src/main/java/com/neuroflow/app/feature/hyperfocus/screens/HomeRoleSetupScreen.kt`
- Modify: `app/src/main/java/com/neuroflow/app/feature/hyperfocus/screens/PermissionSetupScreen.kt`
- Create: `app/src/test/java/com/neuroflow/app/feature/hyperfocus/HyperFocusThemeBoundaryTest.kt`

**Interfaces:**
- Consumes: `UserPreferencesDataStore`, `NeuroFlowThemeV2`, `NeuroFlowThemeV2Colors`, `NeuroFlowPaletteV2`

- [ ] **Step 1: Write failing boundary & audit test in `HyperFocusThemeBoundaryTest.kt`**

Assert:
1. `HyperFocusActivity.kt` wraps interceptor destinations (`DESTINATION_OVERLAY`, `DESTINATION_GATE`, `DESTINATION_GATEWAY`) with `darkTheme = true` and setup/settings destinations (`DESTINATION_SETUP`, `DESTINATION_REWARDS`, `DESTINATION_PLANNING`) with host `isDark`, passing `colorScheme = prefs.colorScheme`.
2. `HyperFocusHomeActivity.kt` wraps `setContent` in `NeuroFlowThemeV2(darkTheme = true, amoledDark = true, colorScheme = prefs.colorScheme)` while `HyperFocusHomeScreen.kt` preserves `Color(0xFF050505)`.
3. `GateTaskScreen.kt`, `GatewayScreen.kt`, and `EndSessionGateScreen.kt` wrap their root in `Surface(..., color = NeuroFlowThemeV2Colors.Obsidian)` and none of the HyperFocus screen files retain `#80CBC4`, `#1A1A2E`, `#4A90E2`, `#FF6B6B`, `#69F0AE`, `#8C9EFF`, or `Color(0xFF0A0A0A)`.

- [ ] **Step 2: Run audit test to verify it fails**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.feature.hyperfocus.HyperFocusThemeBoundaryTest"`
Expected: FAIL.

- [ ] **Step 3: Theme HyperFocus activities and migrate HyperFocus screens**

1. Inject `UserPreferencesDataStore` (`@Inject lateinit var preferencesDataStore: UserPreferencesDataStore`) into `HyperFocusActivity` and `HyperFocusHomeActivity` (preserving existing ViewModel constructors). Collect `theme`, `amoledDarkEnabled`, and `colorScheme`.
2. In `HyperFocusActivity.kt`: wrap `BlockingOverlayScreen`, `GateTaskScreen`, `GatewayScreen` in `NeuroFlowThemeV2(darkTheme = true, amoledDark = amoledDark, colorScheme = colorScheme)`; wrap `AllowlistSettingsScreen`, `RewardsScreen`, `PlanningPromptScreen`, and `HyperFocusActivationSheet` in `NeuroFlowThemeV2(darkTheme = isDark, amoledDark = amoledDark, colorScheme = colorScheme)`.
3. In `HyperFocusHomeActivity.kt`: wrap `setContent` in `NeuroFlowThemeV2(darkTheme = true, amoledDark = true, colorScheme = colorScheme)`.
4. In `HyperFocusHomeScreen.kt`: keep `#050505` launcher background, replace `#8C9EFF`, `#1A1D26`, `#2D3342`, `#23252C`, `#AAAAAA` with `NeuroFlowThemeV2Colors` / `NeuroFlowPaletteV2`.
5. In `GateTaskScreen.kt`, `GatewayScreen.kt`, `EndSessionGateScreen.kt`, `BlockingOverlayScreen.kt`, `EmergencyControl.kt`: wrap roots in `Surface(color = NeuroFlowThemeV2Colors.Obsidian)` and replace all raw `#80CBC4`, `#333333`, `#444444`, `#AAAAAA`, `#1A1A2E`, `#4A90E2`, `#FF6B6B`, `#69F0AE`, `#0A0A0A` with `NeuroFlowThemeV2Colors` / `NeuroFlowPaletteV2` + `onAccentColorForTheme(...)`.
6. In `HomeRoleSetupScreen.kt` and `PermissionSetupScreen.kt`: replace `Color(0xFF0A0A0A)`, `#80CBC4`, `#AAAAAA`, `#333333` with `NeuroFlowThemeV2Colors` / `NeuroFlowPaletteV2` so they adapt cleanly in Light mode inside `HyperFocusActivationSheet`.

- [ ] **Step 4: Run test to verify pass**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.feature.hyperfocus.HyperFocusThemeBoundaryTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/neuroflow/app/feature/hyperfocus/ \
  app/src/test/java/com/neuroflow/app/feature/hyperfocus/HyperFocusThemeBoundaryTest.kt
git commit -m "feat(hyperfocus): theme activities with AppColorScheme and unify gate/setup tokens"
```

---

### Task 7: Home Widgets Drawables, Layouts & Dynamic Preset Tinting

**Files:**
- Create: `app/src/main/res/drawable/widget_pill_bg.xml`
- Create: `app/src/main/res/drawable/widget_background_nordic.xml`, `widget_background_eucalyptus.xml`, `widget_background_classic.xml`
- Create: `app/src/main/res/drawable/widget_button_bg_nordic.xml`, `widget_button_bg_eucalyptus.xml`, `widget_button_bg_classic.xml`
- Create: `app/src/main/res/drawable/widget_pill_bg_nordic.xml`, `widget_pill_bg_eucalyptus.xml`, `widget_pill_bg_classic.xml`
- Modify: `app/src/main/res/drawable/widget_background.xml`, `app/src/main/res/drawable/widget_button_bg.xml`
- Modify: `app/src/main/res/layout/widget_focus.xml`, `app/src/main/res/layout/widget_next_action.xml`, `app/src/main/res/layout/widget_quick_capture.xml`
- Modify: `app/src/main/java/com/neuroflow/app/worker/FocusWidgetUpdateWorker.kt`
- Modify: `app/src/main/java/com/neuroflow/app/presentation/widget/QuickCaptureWidgetProvider.kt`
- Create: `app/src/test/java/com/neuroflow/app/presentation/widget/WidgetThemeMapperTest.kt`
- Verify: `app/src/test/java/com/neuroflow/app/presentation/widget/FocusWidgetAuditTest.kt`, `app/src/test/java/com/neuroflow/app/e2e/NeuroFlowV2WidgetInteropE2eTest.kt`

**Interfaces:**
- Consumes: `AppColorScheme`, `UserPreferencesDataStore`
- Produces: `internal object WidgetThemeSpec` (`forScheme(scheme: AppColorScheme): WidgetThemeResources`) mapping background/button/pill drawables and ARGB accent text colors (`>= 4.5:1` contrast).

- [ ] **Step 1: Write failing unit tests in `WidgetThemeMapperTest.kt`**

Test:
- `WidgetThemeSpec.forScheme(AppColorScheme.NORDIC_INK)`, `EUCALYPTUS_STONE`, and `CLASSIC` return distinct background, primary-CTA, and pill drawable resource IDs.
- White `#FFFFFF` button label against each CTA drawable fill (`#2356D8`, `#2A7B5B`, `#4F46E5`) meets WCAG AA `>= 4.5:1`; each preset's `energyTextColor`, `scoreTextColor`, and `doneTextColor` against its pill/background fill meets WCAG AA `>= 4.5:1`.
- XML audit asserts `widget_focus.xml`, `widget_next_action.xml`, `widget_quick_capture.xml`, `widget_background.xml`, `widget_button_bg.xml` contain no `#1E1E2E`, `#7C4DFF`, `#6C5CE7`, `#00E5FF`, `#A5A5C7`, or `#00B894`.

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.presentation.widget.WidgetThemeMapperTest"`
Expected: FAIL.

- [ ] **Step 3: Update widget XML drawables/layouts and apply `WidgetThemeSpec` in `FocusWidgetUpdateWorker` & `QuickCaptureWidgetProvider`**

1. Set default `widget_background.xml` (`#171A1F`, `16dp` radius) and `widget_button_bg.xml` (`#2356D8`, `10dp` radius), and add `widget_pill_bg.xml` (`#20242B` fill, `1dp` `#2E343E` stroke, `10dp` radius).
2. Add `_nordic`, `_eucalyptus`, `_classic` drawable variants (`background`: `#171A1F` / `#181E1B` / `#13151B`; `button_bg`: `#2356D8` / `#2A7B5B` / `#4F46E5`; `pill_bg`: `#20242B`+`#2E343E` / `#212925`+`#2E3934` / `#1C2029`+`#2A2E3B`).
3. Update `widget_next_action.xml` so `widget_energy_pill` and `widget_complete_button` use `@drawable/widget_pill_bg` (not `widget_button_bg`), add `android:id="@+id/widget_complete_label"` on the Done `TextView`, and update all 3 layouts' default hexes to Nordic Ink values (`#9AA2AE`, `#6B98F8`, `#42A37C`, `#FFFFFF`).
4. In `FocusWidgetUpdateWorker.kt`: define `WidgetThemeSpec.forScheme(preferences.colorScheme)`, apply `setInt(..., "setBackgroundResource", ...)` on container, primary buttons, energy pill, and complete pill, and apply `setTextColor(...)` on `widget_task_score`, `widget_energy_pill`, and `widget_complete_label`. Also update `widget_quick_capture` widgets via `AppWidgetManager.updateAppWidget(quickCaptureComponent, ...)` inside `FocusWidgetUpdateWorker`, and trigger `FocusWidgetUpdateWorker.enqueueImmediateUpdate(context)` or read EntryPoint safely in `QuickCaptureWidgetProvider.onUpdate(...)`.

- [ ] **Step 4: Run widget tests**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1 --tests "com.neuroflow.app.presentation.widget.WidgetThemeMapperTest" --tests "com.neuroflow.app.presentation.widget.FocusWidgetAuditTest" --tests "com.neuroflow.app.e2e.NeuroFlowV2WidgetInteropE2eTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/res/drawable/widget_*.xml \
  app/src/main/res/layout/widget_*.xml \
  app/src/main/java/com/neuroflow/app/worker/FocusWidgetUpdateWorker.kt \
  app/src/main/java/com/neuroflow/app/presentation/widget/QuickCaptureWidgetProvider.kt \
  app/src/test/java/com/neuroflow/app/presentation/widget/WidgetThemeMapperTest.kt
git commit -m "feat(widgets): separate pill drawables and theme home widgets by AppColorScheme"
```

---

### Task 8: Full Regression Suite & Static Color Audit

**Files:**
- Verify only (fix any remaining issues discovered in audit before completion)

- [ ] **Step 1: Run static color audit across `presentation/`, `feature/hyperfocus/`, and `res/`**

Run:
```bash
grep -rn "NeuroFlowColors" app/src/main/java/
grep -rn "Color(0x" app/src/main/java/com/neuroflow/app/presentation/ app/src/main/java/com/neuroflow/app/feature/hyperfocus/
```
Expected: zero matches for `NeuroFlowColors` outside `common/theme/Color.kt` & `Theme.kt`; zero raw `Color(0x` outside `NeuroFlowThemeV2.kt`, `NoteColors.kt`, `common/theme/`, and intentional `#050505` in `HyperFocusHomeScreen.kt`.

- [ ] **Step 2: Run full unit test suite with constrained Gradle worker & heap (`AGENTS.md`)**

Run: `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1`
Expected: `BUILD SUCCESSFUL` with 100% passing unit tests (zero skipped or broken tests).

- [ ] **Step 3: Check `git status` and commit any final cleanup (including spec/plan docs if untracked)**

Run: `git status -sb`
Ensure `.superpowers/` is absent and working tree is clean.
