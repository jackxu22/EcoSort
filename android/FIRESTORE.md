# Firestore deployment and Daily Quiz checks

Project: `ecosort-386b1`, database: `(default)`.

The former test-mode rule expired at **2026-09-27 00:00 UTC**, rejecting all
client reads and writes. A signed-in device reproduced `PERMISSION_DENIED`
for Daily, Weekly, and All-time on the Multi-Sort Challenge leaderboard that
existed at the time. Retries and indexes cannot fix this rejection.

## Access rules

`firestore.rules` has no expiration date.

- `daily_quiz/{dateKey}` (WBS 2.4.4, SCRUM-60) is public curated content, not
  user-specific: readable by anyone, including a signed-out client and the
  device-local guest identity (which has no Firebase session at all). No
  client can write it -- it's populated out of band by whatever curates the
  question set, never by the app.
- `daily_quiz_leaderboard/{dateKey_uid}` requires sign-in to read; list
  queries must specify a limit of at most 50. A player can only create or
  update their own row, and the document id must match its own `date_key` and
  `user_id` -- there is no personal-best gate, since there's exactly one
  attempt worth showing per day and every completed run overwrites it.
- Each user can read and write only their own `users/{uid}` subtree. Other
  collections are denied.

Scores are client-submitted; ownership/type validation is not server-side
anti-cheat validation. Signed-out users must sign in or choose Continue as
Guest to appear on the leaderboard, though they can still play.

The Multi-Sort Challenge's `leaderboard/{uid}` collection and its rules have
been retired along with the feature; nothing in the current `firestore.rules`
references it.

## Indexes

`daily_quiz_leaderboard` needs one composite index -- `date_key` (equality) +
`score` (descending) -- since a Firestore query combining an equality filter
with an `orderBy` on a different field needs a composite index. Declared in
`firestore.indexes.json`. Fetching "today's" set is a single-document read by
id (`daily_quiz/{dateKey}`), so it needs no index at all.

The retired leaderboard's two `best_score`/`achieved_at_ms` composite indexes
are gone with the collection they served.

From `android/`, use an authenticated Firebase CLI with project access:

```sh
firebase deploy --only firestore:rules,firestore:indexes --project ecosort-386b1
```

Review access changes before deploying. Wait until the new index is enabled.
Do not restore unrestricted test-mode rules or extend their deadline.

## Verification

Deployment on 2026-09-27: the console confirmed the new rules version at
17:48 Asia/Shanghai, and the score/time composite index is enabled for the
Multi-Sort Challenge leaderboard that existed at the time. The 24 targeted
Android unit tests and 10 emulator rules tests passed. The user also
confirmed that post-deployment verification on the phone passed.

The rules and indexes have since been replaced for the Daily Quiz
(WBS 2.4.4, SCRUM-60); re-run both checks below and redeploy before relying
on them again.

Local rule tests use only a demo emulator project and require Java:

```sh
cd firestore-tests
npm ci
npm test
```

`npm ci` downloads `firebase-tools` and can take a while on a slow
connection; let it finish rather than re-running it if it looks stuck --
`npm ci` wipes `node_modules` and starts over on every invocation, so
interrupting and re-running it loses whatever it already fetched instead of
resuming.

Android regression suites: `FirestoreDailyQuizRepositoryTest`,
`DailyQuizViewModelTest`, and `DailyQuizLeaderboardViewModelTest`.

The opt-in device test reads the real backend with the existing Firebase
session, without changing accounts or scores. Install matching debug and test
APKs first, then run:

```sh
adb shell am instrument -w -r -e class com.ecosort.app.data.remote.DailyQuizCloudSmokeTest -e cloudDailyQuiz true com.ecosort.app.test/androidx.test.runner.AndroidJUnitRunner
```

Run `com.ecosort.app.ui.dailyquiz.DailyQuizCloudUiTest` with the same
arguments to verify the leaderboard renders and shows either the podium or
the appropriate empty state against the real backend.

Logs tagged `DailyQuizSmoke` report counts or actual failures. Normal device
test runs skip this cloud test.
