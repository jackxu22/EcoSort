# Firestore deployment and leaderboard checks

Project: `ecosort-386b1`, database: `(default)`.

The former test-mode rule expired at **2026-09-27 00:00 UTC**, rejecting all
client reads and writes. A signed-in device reproduced `PERMISSION_DENIED`
for Daily, Weekly, and All-time. Retries and indexes cannot fix this rejection.

## Access rules

`firestore.rules` has no expiration date. Authenticated users, including Firebase
anonymous users, can read leaderboard rows; list queries must specify a limit
of at most 50. Each user can write only their own valid personal-best row and
access only their own `users/{uid}` subtree. Other collections are denied.
Scores are client-submitted; ownership/type validation is not server-side
anti-cheat validation. Signed-out users must sign in or choose Continue as Guest.

## Indexes and periods

Daily and Weekly use `[startInclusive, endExclusive)` UTC epoch-millisecond
windows, with weeks starting Monday. They rank by `best_score DESC`, then
`achieved_at_ms DESC`, before applying the top-50 limit. The matching composite
index is declared in `firestore.indexes.json`; the legacy index remains for older
clients. All-time uses the automatic descending `best_score` index.

These periods select users whose **personal best was set in that window**;
they do not sum daily XP or remember every attempt. An empty Daily ranking is
valid when no personal best has been set today, even if All-time has entries.

From `android/`, use an authenticated Firebase CLI with project access:

```sh
firebase deploy --only firestore:rules,firestore:indexes --project ecosort-386b1
```

Review access changes before deploying. Wait until the new index is enabled.
Do not restore unrestricted test-mode rules or extend their deadline.

## Verification

Deployment on 2026-09-27: the console confirmed the new rules version at
17:48 Asia/Shanghai, and the score/time composite index is enabled. The 24
targeted Android unit tests and 10 emulator rules tests passed. The user also
confirmed that post-deployment verification on the phone passed.

Local rule tests use only a demo emulator project and require Java:

```sh
cd firestore-tests
npm ci
npm test
```

Android regression suites: `FirestoreLeaderboardRepositoryTest`,
`LeaderboardTimeWindowsTest`, and `LeaderboardViewModelTest`.

The opt-in device test reads the real backend with the existing Firebase
session, without changing accounts or scores. Install matching debug and test
APKs first, then run:

```sh
adb shell am instrument -w -r -e class com.ecosort.app.data.remote.LeaderboardCloudSmokeTest -e cloudLeaderboard true com.ecosort.app.test/androidx.test.runner.AndroidJUnitRunner
```

Run `com.ecosort.app.ui.leaderboard.LeaderboardCloudUiTest` with the same
arguments to verify switching between all three tabs and displaying the
podium or the appropriate empty state against the real backend.

Logs tagged `LeaderboardSmoke` report counts or actual failures. Normal device
test runs skip this cloud test.
