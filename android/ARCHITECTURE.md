# Android app architecture

MVVM on Jetpack Compose, single `:app` module, three layers. Dependencies
point downward only: UI → data → Room. The UI layer never touches a DAO, and
the data layer never imports anything from `ui/`.

```
ui (Compose screens + ViewModels)
 │   StateFlow down, method calls up
 ▼
data (repositories + ScanLedger — the only write path a saved scan takes)
 │
 ├────────────► data/local  (Room: entities, DAOs, database)
 │                 ▲  the source of truth; every screen reads it through a Flow
 │                 │
 └────────────► data/sync   (SyncEngine, SyncScheduler, SyncWorker)
                   │  reads the unsynced backlog, writes back the synced flag
                   ▼
               data/remote (FirestoreSyncApi, Firebase user identity)

ml/WasteDetector  ── the LiteRT seam, injected wherever detection is needed
di/AppContainer   ── hand-rolled DI, owned by EcoSortApplication
```

## Package map

| Package | Contents |
|---|---|
| `model/` | Plain Kotlin models shared by all layers: `ScanRecord`, `Detection`, `WasteCategory`, plus `DailyStats`, `UserState`, `GamificationTier` and `ImpactFactors`, which hold the aggregation, XP/streak, level-ladder and impact rules as pure functions |
| `ml/` | `WasteDetector` interface + `StubWasteDetector`. The LiteRT implementation replaces the stub in `DefaultAppContainer`. |
| `data/local/` | Room: `ScanRecordEntity` / `DailyStatsEntity` / `UserStateEntity`, their three DAOs, and `EcoSortDatabase` with `MIGRATION_1_2` and `MIGRATION_2_3` |
| `data/` | Repository interfaces (`ScanHistoryRepository`, `StatsRepository`, `UserRepository`) and their Room-backed impls, `ScanLedger` / `RoomScanLedger`, and `LocalMappings.kt`. Entity↔model mapping lives here; entities never leave this layer. |
| `data/sync/` | The cloud sync engine, free of Android and Firebase imports: `SyncEngine` / `DefaultSyncEngine`, `SyncApi`, `UserIdentity`, `SyncScheduler` / `WorkManagerSyncScheduler`, `SyncWorker` |
| `data/remote/` | `FirebaseProvider` (lazy `auth` / `firestore`), `FirestoreSyncApi` (the document layout), `FirebaseUserIdentityProvider` + `GuestIdentityStore`, `FirestoreRecyclePointRepository` (geohash range queries over `recycle_points`) |
| `data/location/` | `LocationProvider` + `FusedLocationProvider` (Play services fused location), the recycle map's "nearest" origin |
| `di/` | `AppContainer` / `DefaultAppContainer`. No Hilt — with AGP 9's built-in Kotlin the KSP/Hilt version matrix is not worth it for one module. |
| `ui/navigation/` | `TopLevelDestination` (route + label + icon) and `EcoSortNavHost` |
| `ui/scan`, `ui/history`, `ui/stats`, `ui/impact`, `ui/learn` | One screen + one ViewModel per feature |
| `ui/map/` | The Map tab: `RecycleMapScreen` + `RecycleMapViewModel`, and `RecycleMapView`, the MapLibre `MapView` wrapped for Compose. Recycle points are read straight from Firestore, not mirrored into Room: they are shared, curated content, and Firestore's cache covers no-signal. See `FIRESTORE.md` |
| `ui/common/` | UI metadata for `WasteCategory` (display name, icon, marker color) and the shared `CategoryDisc` element |
| `ui/theme/` | Hand-tuned Material 3 "forest" color schemes (light + dark), type scale, shapes. Dynamic color is off so demos look identical on every device. |

## Rules the structure encodes

- **ViewModels expose `StateFlow`, screens collect with
  `collectAsStateWithLifecycle()`.** No LiveData, no mutable state exposed.
- **ViewModels get dependencies through their companion `Factory`** (reads
  `AppContainer` from `EcoSortApplication` via `CreationExtras`). Screens call
  `viewModel(factory = XxxViewModel.Factory)`.
- **All DAO functions are `suspend` or return `Flow`** — nothing on the data
  path blocks the main thread, so repositories need no explicit dispatcher.
- **A saved scan goes through `ScanLedger`, never through three repository
  calls.** `RoomScanLedger.recordScanTransaction` writes the `scan_records` row,
  the day's `daily_stats` counters and the `user_state` profile inside one
  `withTransaction`, so History, the day's totals and the streak can never
  disagree about whether a scan happened. All three writes are dated by
  `ScanRecord.capturedAt`, not by the moment the transaction runs.
- **One-time UI events are diffed off the Room stream, not returned from the
  write call.** `ScanViewModel.levelUpEvents` observes
  `UserRepository.observeCurrentUserState()` and emits only when the tier rises
  for the *same* user id, so signing into a higher-level profile sets a baseline
  instead of celebrating someone else's progress. The XP arithmetic still lives
  only in the ledger; the ViewModel never recomputes it.
- **Room is the source of truth; the cloud is a mirror.** No screen reads from
  Firestore, no write path waits on the network, and a scan saved with no signal
  is exactly as saved as one made on wifi.
- **Rules live in `model/`, orchestration lives in `data/`.** XP, level, streak,
  per-day aggregation and the CO2/water/tree factors are pure functions on
  `UserState` / `DailyStats` / `GamificationTier` / `ImpactFactors`, which is why
  they are tested on the JVM. `DefaultSyncEngine` imports neither Android nor
  Firebase for the same reason.
- **Anything the rules can be recomputed from stays a derived property.**
  `UserState.tier`, `levelProgress`, `xpIntoCurrentLevel`, `xpToNextLevel` and
  `totalTreesSaved` are `get()`s over the stored columns, never columns
  themselves. Retuning the tier ladder or an EPA coefficient is therefore a
  `model/` change with no migration, and a row written under the old ladder
  self-corrects on read — the UI derives the tier from XP rather than trusting
  the stored `currentLevel`.
- **The raw model label string is what gets persisted.** `WasteCategory` is
  display metadata resolved at render time via `WasteCategory.fromLabel()`,
  with `UNKNOWN` as the fallback. The class list's source of truth stays
  `models/<version>/labels.txt` (root invariant #1); never treat the enum as a
  class-index table.
- **Room schema history is committed** under `app/schemas/` (configured via
  the `androidx.room` Gradle plugin). Bumping `@Database(version = …)` without
  a migration will fail review because the schema diff makes it visible. The
  plugin also copies that directory into the androidTest APK's assets, which is
  where `MigrationTestHelper` reads the old schemas from.

## Local-first write path and cloud sync

**Write.** `ScanViewModel` → `ScanHistoryRepository.record()` →
`ScanLedger.recordScanTransaction()` → one Room transaction over three tables →
`SyncScheduler.requestSync()` → return. The row is durable before the enqueue
happens, so the enqueue is a latency optimisation and not the thing that makes
an upload happen: every row is written with `is_synced = 0`, and the periodic
worker finds whatever a dropped request left behind.

**Sync.** `SyncWorker` (a `CoroutineWorker` constrained to
`NetworkType.CONNECTED`) runs one `SyncEngine.synchronize()` pass, which is
downstream-then-upstream. That order is what makes two devices converge instead
of ping-pong: pulling folds the other device's totals into the local rows, and
pushing afterwards sends the *merged* numbers up.

**The first sync on an install is a restore.** Every later run reconciles the
profile and the last thirty days; the first one for an account on an install
(`RestoreLog`, kept in preferences so an uninstall resets it) also pulls every
stored day and the newest 500 scans, so a reinstall or a second phone shows the
History its totals describe. Restored scans are inserted directly and flagged
synced: they were counted when they were made, and the XP and day totals they
earned arrive with the profile and the day rows, so they never go through the
ledger.

**A scan's cloud document is keyed by the scan, not by its row.**
`ScanRecord.syncKey` is its capture time, label and confidence -- the fields
that survive the round trip -- so an upload, the restore of it elsewhere and
its deletion all name the same document. The local row id was the key before,
and it restarts at 1 on every install, which let a reinstall overwrite the
history it had just lost. Deleting or undoing a scan asks the cloud to drop its
copy too (`SyncApi.requestScanDeletion`, not awaited; Firestore queues it
offline), or the next restore would bring it back.

**Conflict resolution is a per-field maximum**, on both `UserState` and
`DailyStats`. Every stored number is a lifetime or per-day cumulative total, so
the larger value is the copy that had seen more; summing would double-count the
scans both devices share, and last-write-wins would drop a week of progress
whenever the older phone synced second. `max` is commutative and idempotent,
which is what lets an at-least-once worker be safe. `currentLevel` is
*recomputed* from the merged XP rather than maxed, so level and XP can never
disagree after a merge.

**Failure handling.** `FirestoreSyncApi` classifies a `FirebaseFirestoreException`
into transient (`UNAVAILABLE`, `DEADLINE_EXCEEDED`, `ABORTED`, `CANCELLED`,
`RESOURCE_EXHAUSTED`, `INTERNAL`) and everything else, and the worker turns that
into `Result.retry()` with exponential backoff or `Result.failure()`. Scans are
flagged `is_synced = 1` only *after* the `WriteBatch` commits, so a crash in
between resends them — a duplicate document keyed by the same id, never a gap.

**Identity.** `UserIdentity` is sealed: only `Firebase` may reach the cloud, so
the guest short-circuit is enforced by a type check rather than by remembering
to compare a boolean.

**Every user row has an owner.** `scan_records`, `daily_stats` and `user_state`
are all keyed by the id of whoever made the row (schema v10; before that only
`user_state` was), and every DAO read names the owner it wants. The
repositories follow `UserIdentityProvider.observeIdentity()`, so a sign-out
swaps History, the totals and the level together, and the sync engine reads and
uploads only the signed-in user's rows -- one account's backlog never goes up
under the next. Nothing is deleted on sign-out; an account's rows wait for it.

`LocalDataOwnership` is the `UserIdentityProvider` the container hands out. It
wraps the Firebase-backed one and, before it reports an identity, moves the
rows that should follow it there: rows from before v10 (owner `''`) go to
whoever holds the device at the upgrade, the device guest's rows go to the
account that signs in, and an anonymous session's rows go to whoever replaces
it. Those are sums, not maxima -- unlike two copies of one profile, a guest and
an account share no scans (`UserState.absorbing`). A guest's or an anonymous
session's row is flagged unsynced again on the way, so it is uploaded under its
new owner; rows claimed at the upgrade keep the flag they had.

**Scheduling.** One-off work uses `ExistingWorkPolicy.APPEND_OR_REPLACE` (`KEEP`
would drop a request made during a run, `REPLACE` would cancel that run
mid-batch); the twelve-hourly catch-up uses `ExistingPeriodicWorkPolicy.KEEP` so
relaunching the app does not push the next run out by another full period.

## The two seams the M1 slice fills in

1. **Camera** (`ui/scan`): replace the placeholder `Box` in `ScanScreen` with
   a CameraX `PreviewView` + overlay. The analyzer calls
   `WasteDetector.detect(bitmap)` off the main thread and pushes results into
   `ScanViewModel.onDetections()`. The save path (`saveDetection` → Room row)
   already works end-to-end — the "Simulate detection" button exercises it.
2. **Model** (`ml/`): implement `WasteDetector` on LiteRT, reading
   `ecosort.tflite` + `labels.txt` + `model_card.json` from `models/<version>/`
   (input layout and NMS behavior come from the model card, not from
   assumptions). Swap it for `StubWasteDetector` in `DefaultAppContainer` —
   that one line is the only app change.

## Adding a screen

1. Create `ui/<feature>/` with `<Feature>Screen.kt` and `<Feature>ViewModel.kt`
   (copy the History pair — list + delete covers most shapes).
2. Add a route: entry in `TopLevelDestination` for a bottom tab, or a plain
   `composable(...)` in `EcoSortNavHost` for a detail screen.
3. New dependency? Add it to `AppContainer`, construct it in
   `DefaultAppContainer`, inject it in the ViewModel's `Factory`.

## Testing pattern

- **ViewModels** — JVM tests with `FakeScanHistoryRepository`,
  `FakeUserRepository` and `MainDispatcherRule` (see `HistoryViewModelTest`,
  `ScanViewModelTest`). No Robolectric. Wiring `FakeUserRepository.foldScan` to
  the history fake's `onRecorded` hook reproduces the ledger's profile write, so
  a level-up event is assertable without a database.
- **Domain rules** — JVM tests on the pure functions: `UserStateTest` (streak
  day boundaries, XP, level rollover, merge), `GamificationEngineTest` (the
  published tier boundaries, timezone jumps, the read-time streak grace window
  and the EPA 2023 conversions) and `DailyStatsTest` (bucketing, accuracy,
  local-day keys, merge). All three pin `Asia/Kuala_Lumpur` and a fixed instant
  so a day boundary means the same thing on every machine.
- **Sync engine** — `DefaultSyncEngineTest` on the JVM against `FakeSyncApi`,
  `FakeUserIdentityProvider` and the in-memory DAO fakes in `FakeRoomDaos.kt`.
  Covers the guest short-circuit, batch limits, the thirty-day window, conflict
  resolution, retry classification and two-device convergence. The fake
  *overwrites* on upload the way `SetOptions.merge()` does, so a stale push
  regresses the cloud in the test exactly as it would in production.
- **DAO / queries** — instrumented tests on an in-memory database (see
  `ScanRecordDaoTest`, `DailyStatsDaoTest`, `UserStateDaoTest`), run with
  `gradlew connectedDebugAndroidTest` on an emulator or device.
- **The write transaction** — `RoomScanLedgerTest` (instrumented), because
  "all three tables move together" is a property of Room's transaction and of
  the SQL, not of the Kotlin around it. It also proves rollback by handing the
  ledger a `DailyStatsDao` that throws.
- **Migrations** — `Migration2To3Test` (instrumented) applies the migration with
  `MigrationTestHelper.runMigrationsAndValidate`, which checks the result against
  the committed `app/schemas/…/3.json`. This is the test that fails first if the
  hand-written DDL and the schema Room generates for a fresh install drift
  apart — a mismatch otherwise only surfaces on an existing user's device.
- **The `kotlinx-serialization` BOM in `app/build.gradle.kts` is load-bearing.**
  `MigrationTestHelper` reads `app/schemas/*.json` through `room-migration`'s
  `serialization-json` 1.8.1, while `savedstate` drags `serialization-core` in at
  1.7.3. AGP resolves the androidTest classpath under *consistent resolution*,
  which copies the app's 1.7.3 down as a strict constraint, and the mismatched
  pair dies with `AbstractMethodError` inside `SchemaBundle.deserialize` — before
  one line of migration SQL runs, which is what makes it look like a broken
  migration. Aligning the BOM on `implementation` rather than only on
  `androidTestImplementation` is what makes the copied-down version the right one.
- Repositories are thin mapping layers; they're covered through the DAO and
  ledger tests and not tested separately until they grow logic.
