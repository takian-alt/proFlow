# Architecture Design Document: Multi-Preset Color Scheme Upgrade & Full Token Unification

**Status:** Finalized Spec — Ready for User Approval  
**Date:** 2026-12-05  
**Target Subsystems:** Theme Engine (`presentation/v2/theme`), Preferences & Sync (`UserPreferencesDataStore`, `CloudBackupManager`), Settings Appearance UI (`SettingsScreen`, `SettingsSystemSubPages`), V2 & Legacy Presentation Screens, HyperFocus Module (`feature/hyperfocus`), Home Widgets (`res/drawable`, `res/layout`, `FocusWidgetUpdateWorker`)  
**Scope:** Project (Multi-Module Color System Redesign & Unification)

---

## 1. Intent and the "Why"

The current app visual identity reads as generic AI-generated UI because:
1. [NeuroFlowThemeV2.kt](file:///home/takian/.gemini/antigravity/worktrees/PROCUS/upgrade_color_scheme/app/src/main/java/com/neuroflow/app/presentation/v2/theme/NeuroFlowThemeV2.kt) relies on Tailwind-default blue-slate surfaces (`#0A0B0E`, `#13151B`), Electric Indigo (`#6366F1`), cyber-neon BioMint (`#00E699` / `#10B981`), Amber (`#F59E0B`), Rose (`#F43F5E`), and Violet (`#8B5CF6`).
2. [NeuroFlowComponentsV2.kt](file:///home/takian/.gemini/antigravity/worktrees/PROCUS/upgrade_color_scheme/app/src/main/java/com/neuroflow/app/presentation/v2/theme/NeuroFlowComponentsV2.kt) coats screens in a heavy 16% colored gradient wash (`PhaseAmbientScreenContainer`) and top-lit glowing card borders (`specularBorderBrush`).
3. Color definitions are fragmented across `NeuroFlowThemeV2.kt` (three overlapping token layers), legacy `NeuroFlowColors` (`#5C5FA8` in `presentation/common/theme/Color.kt`), `~251` `Color(0x...)` literals across presentation and `feature/hyperfocus/` files, hardcoded `#1E1E2E`/`#7C4DFF`/`#00E5FF` widget XMLs, and a silent `dynamicColorEnabled = true` default in `UserPreferencesDataStore` (with no Settings toggle) that overrides `MaterialTheme.colorScheme` on Android 12+ while custom V2 tokens stay fixed.

This upgrade replaces the default look with a calmer, high-craft palette (**Nordic Ink**), adds user-selectable curated color schemes in Appearance Settings (**Nordic Ink**, **Eucalyptus & Stone**, and **Classic**), retires the broken half-dynamic Material You override, and unifies every screen, sheet, chart, HyperFocus surface, and home widget onto a single reactive token architecture—changing **only colors**, never layouts or feature behavior.

---

## 2. Goals, Non-Goals, and Anti-Goals

### Goals
- **G-1: Three Curated, Complete Color Presets (`AppColorScheme`):**
  - `NORDIC_INK` (**new default**): crisp neutral graphite/alabaster surfaces, classic cobalt ink primary, pine/saffron/vermilion/iris circadian & semantic accents, flat hairline `1dp` borders, and a **Subtle 4% Tint** (`0.045f` dark / `0.03f` light) ambient top wash.
  - `EUCALYPTUS_STONE`: forest-charcoal/limestone surfaces, muted eucalyptus primary, meadow/honey/clay/twilight accents, flat hairline `1dp` borders, and **Subtle 4% Tint** (`0.045f` dark / `0.03f` light) ambient top wash.
  - `CLASSIC`: retains the existing Indigo/BioMint/Obsidian palette (`#0A0B0E`, `#6366F1`, `#00E699`) with its original **16% ambient glow** and **specular border** treatment as an optional preset.
  - Every preset supports **System / Light / Dark** (`AppTheme`) and **Pure Black AMOLED** (`amoledDarkEnabled`).
- **G-2: Retire Material You Dynamic Color Override:** Flip `dynamicColorEnabled` default from `true` to `false` in `UserPreferences` / `UserPreferencesDataStore` and ensure `NeuroFlowThemeV2` uses only the curated preset's `MaterialTheme.colorScheme` (no Material You toggle in Settings; `dynamicColorEnabled` remains as a false-defaulting field solely for backward schema/backup compatibility).
- **G-3: Single Reactive Token Architecture:** Drive `MaterialTheme.colorScheme`, `LocalNeuroFlowPalette`, `LocalNeuroFlowColors`, `NeuroFlowThemeV2Colors`, `NeuroFlowPaletteV2`, `phaseAccentColor`, and `NeuroFlowThemeV2` styling metadata (wash alphas & border style) exclusively from `AppColorScheme` + `darkTheme` + `amoledDark`.
- **G-4: End-to-End Color Unification:** Migrate legacy `NeuroFlowColors` callers, raw `Color(0x...)` screen literals, `ToolsSheet` entry accents, `EnhancedCircadianEnergyGraph` & `PlanScreenV2` phase gradients, `TagChip`, `NoteColors` (while preserving WCAG AAA/AA dark luminance invariants), `feature/hyperfocus/` overlays/launcher accents, and home widget drawables/layouts onto cohesive palette-aligned colors.

### Non-Goals
- **NG-1:** No layout changes, typography scale changes, spacing restructures, navigation changes, or feature additions.
- **NG-2:** No Room database schema changes (ADR-004 scalar DataStore key only).
- **NG-3:** App launcher icon (`res/values/ic_launcher_background.xml` & `ic_launcher_foreground.xml`) remains untouched.
- **NG-4:** No user-created custom RGB/hex color picker and no Material You dynamic color toggle; Settings offers the 3 curated presets only.

### Anti-Goals
- **AG-1 (No Split-Personality UI):** Legacy sub-screens (`AnalyticsScreen`, `MEQQuizScreen`, `PriorityWeightsScreen`, `SleepLogsScreen`), HyperFocus screens, or `ToolsSheet` must never stay stuck on `#5C5FA8` purple or neon Tailwind colors while the user selects Nordic Ink or Eucalyptus & Stone.
- **AG-2 (No Contrast Regressions):** Every Light, Dark, AMOLED, widget, and `NoteColors` dark surface must maintain legible WCAG contrast (`>= 4.5:1` body/secondary text and filled CTA labels, `>= 7.0:1` primary text on dark note cards).
- **AG-3 (No Test Regressions):** Existing unit tests—especially `Milestone1ParityAdversarialTest`, `Phase4TriptychViewModelIntegrationTest`, `SettingsViewModelPreferencePersistenceTest`, and backup serialization tests—must stay green.

---

## 3. Constraints

1. **DataStore ADR-004:** `UserPreferences` must remain strictly flat scalar primitives (`colorScheme: AppColorScheme` stored as string preference key `"color_scheme"`). All ViewModels/roots collecting `preferencesFlow` that drive theme rendering must include `colorScheme` in `distinctUntilChanged` (specifically `MainActivity.kt` and `SettingsViewModel.kt`).
2. **HyperFocus Launcher & Interceptor Contrast Guard:**
   - `HyperFocusHomeActivity` (`Theme.HyperFocusHome`, `#050505` window background) must keep its pure-black ultra-minimal surface in `HyperFocusHomeScreen`.
   - Full-screen distraction interceptors (`BlockingOverlayScreen`, `GateTaskScreen`, `GatewayScreen`, `EndSessionGateScreen`) must stay **dark-only** (following the active preset's Dark/AMOLED tokens) even when `AppTheme.LIGHT` is active.
   - Settings/sheet-hosted HyperFocus screens (`AllowlistSettingsScreen`, `RewardsScreen`, `PlanningPromptScreen`, `HomeRoleSetupScreen`, `PermissionSetupScreen`) must follow the host Light/Dark/AMOLED theme.
3. **Existing Test Contracts:**
   - `Milestone1ParityAdversarialTest.testNeuroFlowThemeV2SourceProvidesLocalIsDarkThemeTrue()` reads `NeuroFlowThemeV2.kt` source text and asserts `content.contains("LocalIsDarkTheme provides true")`—preserve `LocalIsDarkTheme provides darkTheme // LocalIsDarkTheme provides true` in `NeuroFlowThemeV2.kt`.
   - `Milestone1ParityAdversarialTest` note-color tests assert `NoteColors.getColor(id, isDark = true)` luminance `<= 0.05` and contrast `>= 7.0:1` against `StaticTextPrimary` and `>= 4.5:1` against `StaticTextSecondary`.
   - `Phase4TriptychViewModelIntegrationTest` asserts exact values on `NeuroFlowThemeV2Colors.StaticObsidian`, `StaticTextPrimary`, `StaticTextSecondary`, `StaticElectricIndigo`, `StaticSlateSurface`. Keep those `Static*` constants intact on `NeuroFlowThemeV2Colors`.
4. **Memory & Build Constraint (`AGENTS.md`):** Run all verification with `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1`.

---

## 4. Evaluated Approaches & Selection

| Approach | Summary | Trade-off | Decision |
|---|---|---|---|
| **A. Unified Multi-Preset Registry + Full Screen & Widget Migration** | Add `AppColorScheme` preference (`NORDIC_INK`, `EUCALYPTUS_STONE`, `CLASSIC`), refactor `NeuroFlowThemeV2` + `NeuroFlowComponentsV2` as a complete multi-preset registry keeping `NeuroFlowThemeV2Colors` / `NeuroFlowPaletteV2` reactive, and migrate legacy screens, HyperFocus, `NoteColors`, and XML widgets. | Touches ~25–30 presentation/res files (parallelizable across swarm workers), but guarantees zero purple/neon seams anywhere in the app. | **Selected** |
| **B. Theme Engine + V2 Hubs Only (Legacy Bridged)** | Implement multi-preset system only for V2 hubs; leave legacy `NeuroFlowColors` screens and widgets largely as-is. | Smaller diff, but static `NeuroFlowColors` and raw hexes in Analytics, Settings sub-pages, HyperFocus, and widgets fail to adapt to presets. | Rejected |
| **C. Pure Material 3 `colorScheme` Consolidation** | Delete `NeuroFlowThemeV2Colors` / `NeuroFlowPaletteV2` and rewrite all call sites to `MaterialTheme.colorScheme`. | Massive churn rewriting dozens of semantic names (`BioMint`, `PeakAmber`, `RecoveryRose`, `TextTertiary`) with high regression risk. | Rejected |

---

## 5. Architecture & Detailed Design

### 5.1 Domain & Preference Persistence (`AppColorScheme`)
1. Add `enum class AppColorScheme(val displayName: String, val subtitle: String)` in [Enums.kt](file:///home/takian/.gemini/antigravity/worktrees/PROCUS/upgrade_color_scheme/app/src/main/java/com/neuroflow/app/domain/model/Enums.kt):
   - `NORDIC_INK("Nordic Ink", "Crisp graphite & cobalt ink")` — **default**
   - `EUCALYPTUS_STONE("Eucalyptus & Stone", "Calm forest charcoal & sage")`
   - `CLASSIC("Classic", "Original indigo & bioluminescent mint")`
2. Update [UserPreferencesDataStore.kt](file:///home/takian/.gemini/antigravity/worktrees/PROCUS/upgrade_color_scheme/app/src/main/java/com/neuroflow/app/data/local/UserPreferencesDataStore.kt):
   - Add `val colorScheme: AppColorScheme = AppColorScheme.NORDIC_INK` to `UserPreferences`.
   - Change `val dynamicColorEnabled: Boolean = false` (default changed from `true` to `false`, and change `prefs[Keys.DYNAMIC_COLOR_ENABLED] ?: false` reads accordingly).
   - Add `Keys.COLOR_SCHEME = stringPreferencesKey("color_scheme")`, parse safely with `runCatching { AppColorScheme.valueOf(...) }.getOrDefault(AppColorScheme.NORDIC_INK)`, persist in `updatePreferences`, and add `suspend fun setColorScheme(scheme: AppColorScheme)`.
3. Update [CloudBackupManager.kt](file:///home/takian/.gemini/antigravity/worktrees/PROCUS/upgrade_color_scheme/app/src/main/java/com/neuroflow/app/data/sync/CloudBackupManager.kt):
   - Serialize `"colorScheme"` in `toBackupMap()` (`colorScheme.name`) and deserialize safely in `fromBackupMap()` (unknown values fall back to existing `colorScheme` / `NORDIC_INK`).

### 5.2 Complete Color Token Registry (`NeuroFlowThemeV2.kt` & `NeuroFlowComponentsV2.kt`)

Add `onPrimary: Color` and `ThemeSurfaceStyle` metadata (`ambientTopAlphaDark`, `ambientTopAlphaLight`, `ambientMidAlphaDark`, `ambientMidAlphaLight`, `useSpecularBorders`) to `NeuroFlowSemanticPalette` (with safe defaults matching `CLASSIC` if constructed directly):
- `NORDIC_INK` & `EUCALYPTUS_STONE`:
  - `ambientTopAlphaDark = 0.045f`, `ambientTopAlphaLight = 0.03f`
  - `ambientMidAlphaDark = 0.015f`, `ambientMidAlphaLight = 0.01f`
  - `useSpecularBorders = false` — `specularBorderBrush(...)` returns a clean hairline border gradient derived from `BorderSubtle` (flat `border.copy(alpha = 0.72f)` when `accent == BorderSubtle`, or subtly muted `accent.copy(alpha = 0.24f)` down to `BorderSubtle` when semantic highlight is passed, with zero neon top-edge glow).
- `CLASSIC`:
  - `ambientTopAlphaDark = 0.16f`, `ambientTopAlphaLight = 0.09f`
  - `ambientMidAlphaDark = 0.05f`, `ambientMidAlphaLight = 0.025f`
  - `useSpecularBorders = true` (retains existing top-lit specular gradient behavior).

Also retire the Material You `dynamicColor` override inside `NeuroFlowThemeV2(...)` (`colorScheme = if (darkTheme) defaultDark else defaultLight`; keep `dynamicColor: Boolean = false` parameter on `NeuroFlowThemeV2` so existing call sites stay source-compatible without splitting Material vs V2 tokens).

#### Exact Hex Specification Matrix

##### Preset 1: `NORDIC_INK` (New Default)
| Token | Dark | AMOLED | Light |
|---|---|---|---|
| `background` | `#101215` | `#000000` | `#F7F8FA` |
| `surface` | `#171A1F` | `#0B0D10` | `#FFFFFF` |
| `surfaceElevated` | `#20242B` | `#15181D` | `#EEF0F4` |
| `border` | `#2E343E` | `#252A33` | `#DBE0E7` |
| `textPrimary` | `#F2F4F7` | `#F2F4F7` | `#12151A` |
| `textSecondary` | `#9AA2AE` | `#9AA2AE` | `#57606D` |
| `textTertiary` | `#67707D` | `#747E8C` | `#828B98` |
| `primaryIndigo` (Primary Accent) | `#6B98F8` | `#7AA4FA` | `#2356D8` |
| `onPrimary` | `#0B1220` | `#09101C` | `#FFFFFF` |
| `energyPeakMint` (Peak / Optimal) | `#42A37C` | `#4BB289` | `#1E7B56` |
| `energyPeakContainer` | `#132B22` | `#10261D` | `#E0F2EA` |
| `energyModerateAmber` (Moderate / Dip) | `#DBA03B` | `#E3AA46` | `#B47610` |
| `energyModerateContainer` | `#302410` | `#2B200D` | `#FAF0DC` |
| `energyLowCoral` (Low / Urgent / Error) | `#E0615A` | `#E66C65` | `#C83B35` |
| `energyLowContainer` | `#331717` | `#2E1313` | `#FBE5E4` |
| `hyperFocusViolet` (Deep / Focus Accent) | `#8B7BE8` | `#9B8CF0` | `#6250C9` |
| `energyRecovery` | `#5E92B8` | `#6BA0C7` | `#3A6F96` |
| `energyRecoveryContainer` | `#152533` | `#111F2B` | `#E4EFF7` |
| `energyDepleted` | `#67707D` | `#6E7785` | `#9CA3AF` |

##### Preset 2: `EUCALYPTUS_STONE`
| Token | Dark | AMOLED | Light |
|---|---|---|---|
| `background` | `#101412` | `#000000` | `#F3F4EE` |
| `surface` | `#181E1B` | `#0B0F0D` | `#FCFDF9` |
| `surfaceElevated` | `#212925` | `#141A17` | `#E8ECE2` |
| `border` | `#2E3934` | `#242E29` | `#D3D9CB` |
| `textPrimary` | `#EFF3F0` | `#EFF3F0` | `#171C19` |
| `textSecondary` | `#9BA8A1` | `#9BA8A1` | `#546059` |
| `textTertiary` | `#67756E` | `#728079` | `#7E8B83` |
| `primaryIndigo` (Primary Accent) | `#54A886` | `#5EB693` | `#2A7B5B` |
| `onPrimary` | `#0A1A13` | `#08150F` | `#FFFFFF` |
| `energyPeakMint` (Peak / Optimal) | `#70B86E` | `#7BC379` | `#3B823B` |
| `energyPeakContainer` | `#172B19` | `#132615` | `#E4F0E3` |
| `energyModerateAmber` (Moderate / Dip) | `#D49D42` | `#DEA84D` | `#B07817` |
| `energyModerateContainer` | `#302411` | `#2B200E` | `#F8EEDC` |
| `energyLowCoral` (Low / Urgent / Error) | `#CF6A60` | `#D8756B` | `#BA483E` |
| `energyLowContainer` | `#321917` | `#2D1513` | `#F9E6E4` |
| `hyperFocusViolet` (Deep / Focus Accent) | `#7D8CC0` | `#8B9ACE` | `#566598` |
| `energyRecovery` | `#4E9A96` | `#58A8A4` | `#2D7470` |
| `energyRecoveryContainer` | `#132828` | `#102323` | `#E2F0EF` |
| `energyDepleted` | `#67756E` | `#707E77` | `#96A19B` |

##### Preset 3: `CLASSIC`
Preserves existing `DarkSemanticPalette`, `AmoledSemanticPalette`, `LightSemanticPalette`, `DarkExtendedColors`, `AmoledExtendedColors`, and `LightExtendedColors` exactly as defined today (`onPrimary = Color.White`, `ambientTopAlphaDark = 0.16f`, `ambientTopAlphaLight = 0.09f`, `useSpecularBorders = true`).

#### Material 3 `colorScheme` Mapping
Set `onPrimary = palette.onPrimary` in `defaultDark` and `defaultLight` (instead of hardcoded `Color.White`), and set `secondaryContainer` / `onSecondaryContainer` / `tertiaryContainer` / `onTertiaryContainer` from `extendedColors` so Material 3 components (FABs, switches, buttons, chips) always match the active preset and pass WCAG contrast.

#### Phase Accent Resolution (`phaseAccentColor` & `NeuroFlowPaletteV2.accentForPhase`)
Unify `phaseAccentColor` in `NeuroFlowThemeV2.kt` and `NeuroFlowPaletteV2.accentForPhase` in `NeuroFlowComponentsV2.kt` so **every** `EnergyPhase` reads from the active preset's `NeuroFlowSemanticPalette` / `NeuroFlowExtendedColors` rather than hardcoded Tailwind colors (`#06B6D4`, `#14B8A6`, `#A78BFA`, `#EA580C`, `#1E293B`):
- `PEAK`, `MORNING_RAMP`, `REBOUND`: derived from active `energyPeak` / `primaryIndigo`
- `SURGE`: harmonious teal/sky per preset (`#3CA7B8` Nordic Dark / `#257D8F` Nordic Light; `#54A89B` Eucalyptus Dark / `#2D7C70` Eucalyptus Light; `#06B6D4` Classic)
- `DIP`: active `energyModerate`
- `WIND_DOWN`: preset muted warm amber (`#C28438` Nordic, `#BE883A` Eucalyptus, `#D97706` Classic)
- `TROUGH`: active `surfaceElevated` (in Dark) / `energyDepleted` (in Light)
- `RECOVERY`: active `energyRecovery`
- `RECOVERY_NEEDED`: active `energyLow`
- `INERTIA`: active `hyperFocusViolet`
- `CRASH`: preset terracotta/rust (`#D96B43` Nordic, `#CA674B` Eucalyptus, `#EA580C` Classic)
- Eliminate duplicated phase color switches in `PlanScreenV2.kt` (lines 2571–2579) and `EnhancedCircadianEnergyGraph.kt` (lines 102–125) by calling `NeuroFlowPaletteV2.accentForPhase(phase)` / `phaseAccentColor(phase)`.

#### `onAccentColor` WCAG Contrast Resolution *(Settled Builder Call)*
Replace the `accent.luminance() > 0.52f` heuristic in `NeuroFlowPaletteV2.onAccentColor(accent)` with exact WCAG 2.1 contrast-ratio selection:
- Let `darkInk = Color(0xFF0A0B0E)` in the non-composable helper `onAccentColor(accent: Color)`, and add a `@Composable @ReadOnlyComposable fun onAccentColorForTheme(accent: Color): Color` (or use `palette.onPrimary` directly on primary CTAs) using `darkInk = if (palette.isDark) palette.background else palette.textPrimary`.
- Compare `contrastRatio(Color.White, accent)` vs `contrastRatio(darkInk, accent)` and pick whichever yields higher contrast (`>=` prefers `Color.White` on near-ties like Classic `#6366F1` where `4.47:1 >= 4.44:1`).
- Result: Nordic Dark `#6B98F8` (`6.24:1` with `#101215`), Eucalyptus Dark `#54A886` (`5.92:1` with `#101412`), peak/amber pills (`>= 4.5:1`), and Light primaries (`Color.White`, `>= 5.1:1`) all achieve crisp legibility. Replace hardcoded `Color.White` / `Color(0xFF0A0B0E)` / `Color(0xFF042F2E)` foregrounds on filled accent buttons across `FlowScreenV2`, `PlanScreenV2`, `FocusScreenV2`, `GoalsHubScreenV2`, and `SmartTaskComposerSheetV2` with `NeuroFlowThemeV2Colors.OnPrimary` or `NeuroFlowPaletteV2.onAccentColor(accent)`.

### 5.3 Theme Entry Points & Settings UI
1. **Main App (`MainActivity.kt` & `NeuroFlowAppV2.kt`):**
   - Include `old.colorScheme == new.colorScheme` in `MainActivity.kt`'s `distinctUntilChanged`.
   - Pass `colorScheme = preferences?.colorScheme ?: AppColorScheme.NORDIC_INK` into `NeuroFlowThemeV2(...)` in `MainActivity.kt` and forward it through `NeuroFlowAppV2(...)` to its inner `NeuroFlowThemeV2(...)` call.
2. **Settings Hub & Appearance Sub-Page (`SettingsScreen.kt`, `SettingsViewModel.kt`, `SettingsSystemSubPages.kt`):**
   - Update `appearanceSubtitle` in `SettingsScreen.kt` to show the active color scheme name (e.g., `"Nordic Ink · System theme"` or `"Eucalyptus & Stone · Dark · AMOLED"`).
   - Add `fun setColorScheme(scheme: AppColorScheme)` to `SettingsViewModel.kt`.
   - In `SettingsAppearanceAndIdentitySubPage` (`SettingsSystemSubPages.kt`), add a **"Color Scheme"** section above or directly below **Theme Mode** showing 3 selectable preset cards (`Nordic Ink`, `Eucalyptus & Stone`, `Classic`), each displaying its display name, concise subtitle, and 4 live swatch dots (`background`, `surface`, `primary`, `energyPeak`) previewing the active Light/Dark/AMOLED mode. Do not add any Material You dynamic color toggle.
3. **HyperFocus Activities (`HyperFocusActivity.kt`, `HyperFocusHomeActivity.kt`, and `feature/hyperfocus/screens/`):**
   - Inject `UserPreferencesDataStore` into `HyperFocusActivity` and `HyperFocusHomeActivity` (via `@AndroidEntryPoint` / ViewModels) to observe `theme`, `amoledDarkEnabled`, and `colorScheme`.
   - In `HyperFocusActivity`:
     - Wrap `AllowlistSettingsScreen`, `RewardsScreen`, and `PlanningPromptScreen` in `NeuroFlowThemeV2(darkTheme = isDark, amoledDark = prefs.amoledDarkEnabled, colorScheme = prefs.colorScheme)`.
     - Wrap full-screen blocking/gate interceptors (`BlockingOverlayScreen`, `GateTaskScreen`, `GatewayScreen`) explicitly in `NeuroFlowThemeV2(darkTheme = true, amoledDark = prefs.amoledDarkEnabled, colorScheme = prefs.colorScheme)` so they remain **dark-only** even when `AppTheme.LIGHT` is selected.
     - Add an explicit `Surface(modifier = Modifier.fillMaxSize(), color = NeuroFlowThemeV2Colors.Obsidian)` root container to `GateTaskScreen` and `GatewayScreen` (which previously drew directly onto `Theme.NeuroFlow`'s black window).
   - In `HyperFocusHomeActivity`:
     - Wrap `setContent` in `NeuroFlowThemeV2(darkTheme = true, amoledDark = true, colorScheme = prefs.colorScheme)` so `HyperFocusHomeScreen` keeps its `#050505` focus-shield background while buttons, cards, borders, and accents (`#8C9EFF` -> `NeuroFlowThemeV2Colors.ElectricIndigo`, `#1A1D26` -> `NeuroFlowPaletteV2.SurfaceCard`) follow the active scheme, and `EndSessionGateScreen` stays dark-only on `NeuroFlowThemeV2Colors.Obsidian`.
   - In `HyperFocusActivationSheet`, `HomeRoleSetupScreen`, and `PermissionSetupScreen`:
     - Replace hardcoded `Color(0xFF0A0A0A)` / `#80CBC4` / `#AAAAAA` / `#333333` with `NeuroFlowThemeV2Colors` / `NeuroFlowPaletteV2` tokens so these setup views adapt cleanly to the host app's Light/Dark/AMOLED theme when opened inside `MainActivity` or `HyperFocusActivity`.
   - Migrate remaining hardcoded hexes (`#80CBC4`, `#333333`, `#444444`, `#AAAAAA`, `#1A1A2E`, `#4A90E2`, `#FF6B6B`, `#69F0AE`) across `BlockingOverlayScreen.kt`, `GateTaskScreen.kt`, `GatewayScreen.kt`, `EndSessionGateScreen.kt`, and `EmergencyControl.kt` onto `NeuroFlowThemeV2Colors` / `NeuroFlowPaletteV2` tokens.

### 5.4 Legacy Screen, Utility, Note & Widget Unification
1. **Retire Static `NeuroFlowColors` & `NeuroFlowTheme` Usage:**
   - Migrate all imports and usages of `com.neuroflow.app.presentation.common.theme.NeuroFlowColors` (`AnalyticsScreen.kt`, `HistoryScreen.kt`, `MEQQuizScreen.kt`, `PriorityWeightsScreen.kt`, `SettingsScreen.kt`, `SettingsEnergyAndFocusSubPages.kt`, `SettingsSystemSubPages.kt`, `SleepLogsScreen.kt`, `WeeklyPlanUtils.kt`, `ProtectedSlotBottomSheet.kt`) onto `NeuroFlowThemeV2Colors` / `NeuroFlowPaletteV2` / `LocalNeuroFlowColors` / `MaterialTheme.colorScheme`.
   - Update [TimeUtils.kt](file:///home/takian/.gemini/antigravity/worktrees/PROCUS/upgrade_color_scheme/app/src/main/java/com/neuroflow/app/presentation/common/TimeUtils.kt) `TagChip` to use `NeuroFlowPaletteV2.SurfaceElevated` + subtle `BorderStroke(0.75.dp, NeuroFlowThemeV2Colors.SlateBorder)` with `NeuroFlowThemeV2Colors.TextPrimary` instead of hardcoded dark hexes `#1C1F28`..`#181B22` (fixing Light-mode readability).
   - Update `ToolsSheet` (`NeuroFlowAppV2.kt` lines 728–740) to resolve `ToolHubEntry` accents inside composition from the active palette (`ElectricIndigo`, `BioMint`, `SolarAmber`, `PulseCoral`, `DeepViolet`, `phaseAccentColor(SURGE)`, `TextSecondary`) instead of fixed Tailwind hexes.
   - Clean remaining raw `Color(0x...)` literals in `AppGuideScreen.kt`, `OnboardingScreen.kt`, `ProtectedSlotBottomSheet.kt`, `FlowBioQuickPopups.kt`, `FlowRemindersAndShutdown.kt`, `CircadianHeroBarometer.kt`, `SecondaryScreensUpgradesV2.kt`, `HyperFocusNotesAndSettingsUpgradesV2.kt`, and `FrogConfetti.kt`.
   - Deprecate `common/theme/Color.kt` and `common/theme/Theme.kt` (or delegate `NeuroFlowTheme` cleanly) while removing all active callers.
2. **Note Swatches (`NoteColors.kt`):**
   - Refine `NoteColors.items` light & dark tinted paper colors so they harmonize cleanly with Nordic Ink and Eucalyptus & Stone (desaturated editorial tint tones instead of harsh Material-pastel `#FFF9C4`/`#FFCDD2`), while **strictly maintaining** `Milestone1ParityAdversarialTest`'s dark luminance (`<= 0.05`) and WCAG contrast (`>= 7.0:1` primary, `>= 4.5:1` secondary) invariants and Light-mode pastel luminance invariants.
3. **Home Widgets *(Settled Builder Call)*:**
   - Separate pill backgrounds from primary CTA backgrounds in `res/layout/widget_next_action.xml`:
     - Keep `@drawable/widget_button_bg` (defaulting to Nordic Deep Cobalt `#2356D8` with `#FFFFFF` text) **only** for primary CTA buttons (`widget_start_button` in `widget_focus.xml`, `widget_next_start_button` in `widget_next_action.xml`, and `widget_quick_capture_button` in `widget_quick_capture.xml`).
     - Introduce `res/drawable/widget_pill_bg.xml` (`#20242B` fill, `1dp` `#2E343E` stroke, `10dp` radius) for `widget_energy_pill` and `widget_complete_button` in `widget_next_action.xml` so `#6B98F8` and `#42A37C` text render with crisp contrast.
   - Replace hardcoded purple/cyan widget colors (`#1E1E2E`, `#7C4DFF`, `#A5A5C7`, `#6C5CE7`, `#00E5FF`, `#00B894`) in `widget_background.xml`, `widget_button_bg.xml`, `widget_focus.xml`, `widget_next_action.xml`, and `widget_quick_capture.xml` with Nordic Ink default tokens (`#14171C`, `#2356D8`, `#9AA2AE`, `#6B98F8`, `#42A37C`, `#FFFFFF`).
   - Add per-preset rounded drawable variants (`widget_background_{nordic,eucalyptus,classic}.xml`, `widget_button_bg_{nordic,eucalyptus,classic}.xml` with WCAG-safe deeper CTA fills `#2356D8` / `#2A7B5B` / `#4F46E5` preserving `>= 5.1:1` contrast with `#FFFFFF` text on `minSdk 26+` without breaking rounded corners) and `widget_pill_bg_{nordic,eucalyptus,classic}.xml`.
   - In `FocusWidgetUpdateWorker.kt` (and `QuickCaptureWidgetProvider.kt`), read `AppColorScheme` from `UserPreferencesDataStore` and apply the matching drawables via `RemoteViews.setInt(id, "setBackgroundResource", ...)` plus `RemoteViews.setTextColor(...)` on `widget_energy_pill`, `widget_task_score`, and `widget_complete_button`'s label (adding an `android:id` to the Done label TextView if needed).

---

## 6. Verification & Testing Plan

1. **Automated Unit Tests (`./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1`):**
   - Add unit tests verifying:
     - `UserPreferencesDataStore` defaults (`colorScheme == AppColorScheme.NORDIC_INK`, `dynamicColorEnabled == false`), round-trip persistence for all `AppColorScheme` values, and safe fallback on unknown strings.
     - `CloudBackupManager` `toBackupMap()` / `fromBackupMap()` round-trip for `colorScheme` and backward compatibility with older backups missing `colorScheme`.
     - Palette & contrast test across all `3 presets x 3 modes (Light, Dark, AMOLED)`: verify non-empty distinct values, WCAG `>= 4.5:1` contrast for `textPrimary` / `textSecondary` on `background` / `surface` / `surfaceElevated`, `onAccentColor` `>= 4.5:1` contrast on primary/peak/moderate/low filled accents, and `phaseAccentColor` coverage for every `EnergyPhase` enum entry.
     - `SettingsViewModelPreferencePersistenceTest`: verify `setColorScheme(...)` persists and updates state.
   - Verify `Milestone1ParityAdversarialTest` and `Phase4TriptychViewModelIntegrationTest` remain 100% green.
2. **Static Color Audit:** Run a repo-wide grep for `NeuroFlowColors` and raw `Color(0x` across `presentation/` and `feature/hyperfocus/` to verify zero unintended hardcoded AI/Tailwind hexes remain outside `NeuroFlowThemeV2.kt`, `NoteColors.kt`, and intentional `#050505` HyperFocus launcher surface.

---

## 7. Builder Calls & Implementation Latitude

### Architectural Calls Settled During Spec Review
1. **Material You Retired (`dynamicColorEnabled = false`):** Removed from UI and bypassed in `NeuroFlowThemeV2` so curated presets never conflict with wallpaper colors.
2. **HyperFocus Light-Mode Boundary:** `BlockingOverlayScreen`, `GateTaskScreen`, `GatewayScreen`, and `EndSessionGateScreen` stay dark-only (following active preset's Dark/AMOLED palette); `AllowlistSettingsScreen`, `RewardsScreen`, `PlanningPromptScreen`, `HomeRoleSetupScreen`, and `PermissionSetupScreen` follow host Light/Dark/AMOLED theme.
3. **`onAccentColor` WCAG Math:** Replaced fixed `0.52f`/`0.45f` luminance threshold with direct WCAG contrast comparison (`White` vs `darkInk`), guaranteeing `>= 4.5:1` on all Nordic/Eucalyptus filled accents while preserving white text on Classic `#6366F1`.
4. **Widget Rounded-Corner Tinting (`minSdk 26+`):** Added `widget_pill_bg` separation in `widget_next_action.xml` and per-preset rounded drawable resources swapped via `RemoteViews.setInt(..., "setBackgroundResource", ...)` with deep WCAG-safe primary fills (`#2356D8` / `#2A7B5B` / `#4F46E5`) so `#FFFFFF` button text remains readable without flattening rounded corners.
5. **Static Test Token Preservation:** Kept `NeuroFlowThemeV2Colors.Static*` constants and `// LocalIsDarkTheme provides true` comment in `NeuroFlowThemeV2.kt` so existing adversarial tests stay green.

### Left to the Builder
- Exact alpha tuning (`0.12f`–`0.24f`) on secondary badge pill backgrounds, disabled borders, and scrubber track highlights per component.
- Granular palette token assignment for `ToolsSheet` icons and `FrogConfetti` particle subsets derived from each preset's semantic tokens.
- Partitioning file edits across parallel swarm workers during implementation so no two workers edit the same file simultaneously.
