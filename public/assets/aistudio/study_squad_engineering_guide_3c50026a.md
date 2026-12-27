# proFlow Study Squad — Full Design, Engineering Plan & Customization Guide

**Target App:** `com.neuroflow.app` (proFlow / NeuroFlow)  
**Scope:** Phase 1 (Live Presence, Invite-Only Squads, In-App Typed Chat/Nudges, Opt-In Time-Usage Recap) + Phase 1.5/2 Extension Paths

---

## 1. System Architecture & Runtime Boundaries

Android's OS constraints dictate where every piece of Study Squad code must live:

| Layer | Component in `proFlow` | Lifespan & OS Behavior | Study Squad Responsibility |
| :--- | :--- | :--- | :--- |
| **UI Pixels** | `@Composable FlowScreenV2`, `VaultTimeUsageTab` | Re-runs on every 16ms frame/recomposition; destroyed on rotation. | Draw presence strip, chat/nudge sheet, recap preview; forward clicks to ViewModel. |
| **UI State** | `FlowViewModelV2` (`ViewModelStore`) | Survives rotation in RAM; cleared when screen is popped or process is killed by `lmkd`. | Collect `SquadRepository` flows into immutable `StateFlow`s; never hold `Activity` `Context`. |
| **Shared Data** | `@Singleton SquadRepository` (`data/squad/`) | Lives for the entire Linux process; shared by UI and background services. | Own `WriteBatch` writes, `callbackFlow` + `awaitClose` listeners, `FirestoreRestClient` fallback, and pure mapping logic. |
| **Background Engine** | `FocusService`, `FocusSessionFinalizer` | Foreground Service (`specialUse\|mediaPlayback`); exempt from Linux cgroup freezer while active. | Publish `isStudying = true`, send `lastHeartbeatAt` every 5–10m, clear status and update `todayMinutes` on end. |
| **Persistent Disk** | `UserPreferencesDataStore` | Survives process death and reboots. | Store `activeSquadId`, privacy defaults, and inbound/outbound notification preferences. |

### Key Design Rules Derived from Constraints
- **Never trust `onDestroy()` for cleanup:** Battery death or force-stop kills the Linux process with zero cleanup. Other clients detect crashed sessions via `lastHeartbeatAt` staleness (15 minutes).
- **Keep `SquadRepository` behind an interface:** `FlowViewModelV2` unit tests use an in-memory `FakeSquadRepository` (no `FirebaseFirestore` mocks), while mapping/staleness/rollover math lives in pure Kotlin functions tested on the JVM.
- **gRPC Stall Resilience:** `addSnapshotListener` uses persistent HTTP/2 streams that can silently stall on mobile NATs. When a listener errors or stalls while `FlowScreenV2` is visible, fall back to `FirestoreRestClient` over HTTPS REST.

---

## 2. Firestore Data Model

Every document is split by **who owns writes** and **what must stay private**.

### 2.1 `invites/{code}` (Public Lookup Ticket)
- **Document ID:** 6-character code from a 32-character alphabet (omitting `0`, `O`, `1`, `I` → $32^6 \approx 1.07\text{B}$ combinations).
- **Purpose:** Lets non-members resolve a code via `get` without granting `list` access to `squads`.

| Field | Type | Required | Purpose |
| :--- | :--- | :--- | :--- |
| `squadId` | `string` | Yes | Target squad document ID. |
| `squadName` | `string` | Yes | Shown in confirmation dialog before joining. |
| `createdBy` | `string` | Yes | Creator UID; authorizes code rotation/deletion. |

### 2.2 `squads/{squadId}` (Squad Metadata)
| Field | Type | Required | Purpose |
| :--- | :--- | :--- | :--- |
| `name` | `string` | Yes | Squad display name (e.g., `"OS Exam"`). |
| `inviteCode` | `string` | Yes | Current active 6-character code. |
| `memberCount` | `int` | Yes | Atomic counter (`1..8`), enforced via `WriteBatch` + `getAfter()`. |
| `createdBy` | `string` | Yes | Creator UID (admin permissions). |
| `createdAt` | `timestamp` | Yes | Server timestamp at creation. |

### 2.3 `squads/{squadId}/members/{uid}` (Per-Member Live State)
| Field | Type | Required | Purpose |
| :--- | :--- | :--- | :--- |
| `displayName` | `string` | Yes | Friend's display name. |
| `isStudying` | `bool` | Yes | Whether a focus session is currently active. |
| `sessionStartedAt` | `timestamp?` | No | Server timestamp when session started (`null` when idle). |
| `lastHeartbeatAt` | `timestamp?` | No | Refreshed every 5–10m by `FocusService`; used for 15m staleness check. |
| `currentTopic` | `string?` | No | `null` (default/private), `"Studying"` (generic), or opted-in task title. |
| `todayMinutes` | `int` | Yes | Deep focus minutes logged on `todayEpochDay` from `TimeUsageReport`. |
| `todayEpochDay` | `int` | Yes | `LocalDate.toEpochDay()` of `todayMinutes` (prevents yesterday's minutes leaking into today). |
| `lastUpdatedAt` | `timestamp` | Yes | Server timestamp of last write. |

### 2.4 `squads/{squadId}/messages/{msgId}` (Typed Stream + 7-Day TTL)
| Field | Type | Required | Purpose |
| :--- | :--- | :--- | :--- |
| `uid` | `string` | Yes | Must equal `request.auth.uid`. |
| `displayName` | `string` | Yes | Sender's display name. |
| `type` | `string` | Yes | `"TEXT"` \| `"NUDGE"` \| `"USAGE_RECAP"` (unknown types ignored via `else ->` in Kotlin). |
| `text` | `string` | No | Message body or nudge label (capped at 500 chars). |
| `recapPayload` | `map?` | No | Sanitized daily usage summary (only for `"USAGE_RECAP"`). |
| `createdAt` | `timestamp` | Yes | Must equal `request.time`. |
| `expiresAt` | `timestamp` | Yes | Set to `now + 7 days`; enables free Firestore TTL auto-deletion. |

#### Sanitized `recapPayload` Shape
Projected strictly from `TimeUsageReport` in `VaultTimeUsageTab`:
```json
{
  "epochDay": 20798,
  "deepFocusMin": 145,
  "wastedLeakMin": 62,
  "lifeRoutineMin": 90,
  "sleepRecoveryMin": 420,
  "topLeaks": [
    { "label": "YouTube", "minutes": 38 },
    { "label": "Instagram", "minutes": 24 }
  ],
  "dangerHour": "10 PM - 11 PM"
}
```
**Privacy guarantee:** `topLeaks` includes **only** apps explicitly classified as `TimeBucket.WASTED_LEAK` in `AppCategoryRuleDao` (capped at top 3). `UNCLASSIFIED` and `IGNORED` apps never leave the device.

---

## 3. Security Rules (`firestore.rules`)

Author all rule updates alongside `firestore.test.js` verification.

```js
function isSquadMember(squadId) {
  return isAuthenticated()
    && exists(/databases/$(database)/documents/squads/$(squadId)/members/$(request.auth.uid));
}

function isSquadCreator(squadId) {
  return isAuthenticated()
    && get(/databases/$(database)/documents/squads/$(squadId)).data.createdBy == request.auth.uid;
}

match /invites/{code} {
  allow get: if isAuthenticated();
  allow list: if false;
  allow create: if isAuthenticated()
    && request.resource.data.createdBy == request.auth.uid;
  allow delete: if isAuthenticated()
    && resource.data.createdBy == request.auth.uid;
  allow update: if false;
}

match /squads/{squadId} {
  allow get: if isSquadMember(squadId);
  allow list: if false;
  allow create: if isAuthenticated()
    && request.resource.data.createdBy == request.auth.uid
    && request.resource.data.memberCount == 1;

  // Split updates by role and exact mutated keys
  allow update: if
    // 1. Joiner incrementing memberCount (1..8) with matching member doc create
    (isAuthenticated()
      && request.resource.data.diff(resource.data).affectedKeys().hasOnly(['memberCount'])
      && request.resource.data.memberCount == resource.data.memberCount + 1
      && request.resource.data.memberCount <= 8
      && !exists(/databases/$(database)/documents/squads/$(squadId)/members/$(request.auth.uid))
      && existsAfter(/databases/$(database)/documents/squads/$(squadId)/members/$(request.auth.uid)))
    ||
    // 2. Member leaving or creator removing a member
    (isSquadMember(squadId)
      && request.resource.data.diff(resource.data).affectedKeys().hasOnly(['memberCount'])
      && request.resource.data.memberCount == resource.data.memberCount - 1
      && request.resource.data.memberCount >= 0)
    ||
    // 3. Creator updating squad customization (name, inviteCode, optional settings)
    (isSquadCreator(squadId)
      && request.resource.data.diff(resource.data).affectedKeys().hasOnly(['name', 'inviteCode', 'dailyGoalMin', 'chatLink']));

  allow delete: if isSquadCreator(squadId) && resource.data.memberCount <= 1;

  match /members/{uid} {
    allow read: if isSquadMember(squadId);
    allow create: if isOwner(uid)
      && getAfter(/databases/$(database)/documents/squads/$(squadId)).data.memberCount
         == get(/databases/$(database)/documents/squads/$(squadId)).data.memberCount + 1;
    allow update: if isOwner(uid);
    allow delete: if (isOwner(uid) || isSquadCreator(squadId))
      && getAfter(/databases/$(database)/documents/squads/$(squadId)).data.memberCount
         == get(/databases/$(database)/documents/squads/$(squadId)).data.memberCount - 1;
  }

  match /messages/{msgId} {
    allow read: if isSquadMember(squadId);
    allow create: if isSquadMember(squadId)
      && request.resource.data.uid == request.auth.uid
      && request.resource.data.createdAt == request.time
      && (!('text' in request.resource.data) || request.resource.data.text.size() <= 500);
    allow update, delete: if false;
  }
}
```

---

## 4. Pure Mapping & Edge-Case Rules (`SquadRepository`)

Keep all presence interpretation in a pure, JVM-testable mapper taking `(raw, nowMillis, currentEpochDay, isFromCache)`:

1. **Staleness:** `isHeartbeatFresh = lastHeartbeat != null && (nowMillis - lastHeartbeat) < 15 * 60_000L`
2. **Offline cache guard:** `isLive = isStudyingFlag && isHeartbeatFresh && !isFromCache` (if `isFromCache == true`, dim the row as offline/cached).
3. **Negative clock skew:** `elapsedMinutes = ((nowMillis - startedAt).coerceAtLeast(0L) / 60_000L).toInt()`. If `isStudyingFlag && startedAt == null` (pending local `serverTimestamp()`), treat elapsed as `0m`.
4. **Timezone-safe day rollover:** `todayMinutes = if (memberEpochDay == currentEpochDay) rawTodayMinutes else 0`.
5. **Membership removal:** If the listener for `members/{myUid}` observes deletion while `activeSquadId != null`, clear `activeSquadId` in `UserPreferencesDataStore` cleanly.

---

## 5. Engineering Build Plan & Verification Milestones

| Milestone | Files Touched | Key Implementation Tasks | Done Check |
| :--- | :--- | :--- | :--- |
| **1. Rules & Tests** | `firestore.rules`, `firestore.test.js` | Add `invites`, `squads`, `members`, `messages` rules; write failing tests for non-member read, `invites` `list`, 9th-member race, and `uid` spoofing. | Emulator rules test suite passes 100%. |
| **2. Prefs & Repo** | `UserPreferencesDataStore.kt`, `data/squad/*` | Store `activeSquadId` & privacy prefs; implement `SquadRepository` + `SquadRepositoryImpl` (`WriteBatch`, `callbackFlow`, `FirestoreRestClient` fallback, pure mapper). | `./gradlew testDebugUnitTest --no-daemon -Dorg.gradle.workers.max=1` passes mapper + `FakeSquadRepository` tests. |
| **3. Focus Hooks** | `FocusService.kt`, `FocusSessionFinalizer.kt`, `NeuroFlowAppV2.kt` | Support 0-task `"Squad Study"` fallback on `focus_v2/{taskId}?mode=JUST_5_MIN`; send 5–10m heartbeats; sync `todayMinutes` from `TimeUsageReport` on finish. | Starting/ending a 5-min session updates Firestore member doc accurately. |
| **4. Squad UI & Recap** | `FlowScreenV2.kt`, `FlowViewModelV2.kt`, `VaultTimeUsageTab.kt` | Render presence strip + `"Join for 5 min"` CTA + Create/Join/Leave sheet; add typed chat/nudge stream and `"Share today's recap"` preview dialog. | Two test accounts sync live status, chat, and share a sanitized recap card. |

---

## 6. Future Customization & Extension Architecture

To evolve Study Squad without breaking older app versions or rewriting `firestore.rules`:

### Bucket 1: Local-Only Preferences (Zero Firestore Changes)
Store in `UserPreferencesDataStore`:
- Outbound sharing level (`INVISIBLE`, `GENERIC`, `TASK_TITLE`) and per-task/category overrides.
- Inbound notification filters, quiet hours, and cooldowns.
- App classifications (`WASTED_LEAK` vs `IGNORED`) in `AppCategoryRuleDao`.

### Bucket 2: Squad-Wide Customizations (`squads/{squadId}`)
Add optional fields (e.g., `dailyGoalMin`, `chatLink` for external WhatsApp/Telegram groups, `squadTheme`) to the creator's `affectedKeys().hasOnly([...])` allowlist in `firestore.rules`. Kotlin treats `null` as "not configured."

### Bucket 3: Stream & Calendar Extensions
- **New message card types:** Add new `type` strings (e.g., `"MILESTONE"`, `"STREAK"`) in `messages/{msgId}`. Older clients ignore unknown types via an `else ->` branch.
- **Multi-day Squad Calendar:** Rather than overloading `members/{uid}`, add a subcollection `squads/{squadId}/dailyStats/{epochDay}_{uid}` written once per day when `todayMinutes` updates.
- **Creator Leave / Orphan Cleanup:** If `createdBy` leaves while `memberCount > 1`, transfer `createdBy` in the leave `WriteBatch` (or allow `memberCount == 0` deletion when the last member leaves).

### Bucket 4: Phase 1.5 Background Push Notifications (Optional)
In-app listeners stop when Android freezes the app in the background. To wake locked devices without exposing the FCM Service Account Private Key inside the APK:
1. Save each user's FCM Registration Token in `users/{uid}/private/fcm` (readable only by the owner/server).
2. Choose one off-device relay:
   - **Option A ($0, no billing card):** ~50-line **Cloudflare Worker** that verifies the caller's Firebase Auth JWT, checks `members/{uid}` via Firestore REST, and sends a **data-only** FCM HTTP v1 payload to non-studying squadmates.
   - **Option B (Firebase Blaze):** 1 `onDocumentCreated` Cloud Function on `squads/{squadId}/messages/{msgId}` (and `members/{uid}` `isStudying` transitions).
3. Handle `onMessageReceived()` in `proFlow` to respect local quiet hours and suppress banners during active `FocusService` sessions.
