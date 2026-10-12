# Firestore deployment, Daily Quiz and recycle map checks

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
- `daily_quiz_leaderboard/{dateKey_uid}` is readable by anyone, signed in or
  not -- a guest can play the quiz, so they can see the board; list queries
  must specify a limit of at most 350 (the Weekly ranking's own query).
  Writing needs a session: a player can only create or update their own row,
  and the document id must match its own `date_key` and `user_id`. An update
  also needs a strictly higher `score` than the stored one, so a replayed day
  keeps that day's best instead of its latest attempt, and the Weekly ranking
  sums those per-day bests.
- `recycle_points/{id}` (the Map tab, `ui/map/`): an `approved` point is
  readable by anyone, like the Daily Quiz. A `pending` point is readable only
  by its author (`created_by`). List queries must filter on one of those two
  and carry a limit of at most 200. Only a permanent account (not a guest,
  not an anonymous session) can create a point, and only as `approved` /
  `community` with exactly the fields `FirestoreRecyclePointRepository`
  writes -- a submission is on everyone's map at once, with no review step.
  No client can update or delete a point -- hiding or removing one is a
  console edit (see below).
- Each user can read and write only their own `users/{uid}` subtree. Other
  collections are denied.

Scores are client-submitted; ownership, type and personal-best validation is
not server-side anti-cheat validation -- a client is still free to post any
score it likes, so long as it beats its own previous one. Signed-out users can play and can read the leaderboard,
but must sign in or choose Continue as Guest to appear on it.

The Multi-Sort Challenge's `leaderboard/{uid}` collection and its rules have
been retired along with the feature; nothing in the current `firestore.rules`
references it.

## Indexes

`daily_quiz_leaderboard` needs one composite index -- `date_key` (equality) +
`score` (descending) -- since a Firestore query combining an equality filter
with an `orderBy` on a different field needs a composite index. Declared in
`firestore.indexes.json`. Fetching "today's" set is a single-document read by
id (`daily_quiz/{dateKey}`), so it needs no index at all.

`recycle_points` needs `status` (equality) + `geohash` (ascending). Firestore
cannot query "within 5 km" directly, so each point stores the geohash of its
position and the app turns a circle into a few geohash prefix ranges
(`GeoFireUtils.getGeoHashQueryBounds`), one `status == approved` + `geohash`
range query each, then drops what falls outside the exact radius. Until the
index is enabled those queries fail with `FAILED_PRECONDITION`, which the Map
tab shows as "The map's database isn't set up yet."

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

Deployment on 2026-10-04: the rules with `recycle_points` and its
`status` + `geohash` index were deployed from the CLI, after the 19 emulator
rules tests passed, and 250 OSM points were seeded. An unauthenticated REST
read of an approved point and of `daily_quiz/2026-09-29` both returned 200
right after.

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
`DailyQuizViewModelTest`, `DailyQuizLeaderboardViewModelTest`,
`FirestoreRecyclePointRepositoryTest`, `RecycleMapViewModelTest` and
`RecyclePointTest`.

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

## Daily Quiz question images

`daily_quiz/{dateKey}` questions reference images by URL rather than storing
image bytes. Cloud Storage for Firebase now requires the Blaze (pay-as-you-go)
plan even at free-tier usage, so images are served instead as static files via
Firebase Hosting -- free on the Spark plan, no billing account needed:

```sh
# One-time setup, from android/:
firebase init hosting   # existing project ecosort-386b1, public dir "public"

# Each time a new batch of images is added to public/daily_quiz_images/:
firebase deploy --only hosting
```

An image then lives at `https://ecosort-386b1.web.app/daily_quiz_images/<file>`
-- URL-encode spaces and special characters in the filename (a space becomes
`%20`). See `public/daily_quiz_images/README.md` for the images' source and
licence.

**Converting a Roboflow annotation to `bounding_box`.** Roboflow's per-image
JSON gives each box as a pixel center and size (`x`, `y`, `width`, `height`)
against the image's own `width`/`height`; Firestore's `bounding_box` wants
normalized corners:

```
left   = (x - width / 2)  / image_width
top    = (y - height / 2) / image_height
right  = (x + width / 2)  / image_width
bottom = (y + height / 2) / image_height
```

A source image can carry more than one annotated box; a Daily Quiz question
needs exactly one, so pick the largest box (or re-pick a cleaner image with
only one annotated object) rather than including more than one.

## Daily Quiz question pool

`daily_quiz_pool/{id}` is the curated bank the daily draw samples 5-10
questions from each day into `daily_quiz/{dateKey}`, replacing hand-inserted
questions. `firestore.rules` denies all client access to it, same as
`daily_quiz` denies client writes -- it's seeded and re-seeded with the
Admin SDK only.

**Seeding.** `android/firestore-seed/seed-daily-quiz-pool.cjs` reads
`daily_quiz_pool_manifest.json` (built by a one-off selection script against
two Roboflow exports -- see `public/daily_quiz_images/README.md` for what
each image is and its licence) and upserts one document per entry:

```sh
cd firestore-seed
npm install
node seed-daily-quiz-pool.cjs            # dry run, prints a per-category summary
GOOGLE_APPLICATION_CREDENTIALS=/path/to/service-account.json \
  node seed-daily-quiz-pool.cjs --write  # upsert into ecosort-386b1
```

Deploy the images to Hosting first (`firebase deploy --only hosting`, from
`android/`) so each `image_url` the script writes already resolves. Re-running
is safe: ids are stable (`metal_01`, `e_waste_07`, ...) and each run overwrites
exactly the rows its manifest describes.

**Daily draw.** `android/firestore-seed/draw-daily-quiz.cjs` samples 5-10
questions at random from `daily_quiz_pool` and overwrites
`daily_quiz/{dateKey}` for a given UTC date (default: today):

```sh
cd firestore-seed
node draw-daily-quiz.cjs                 # dry run, prints the chosen questions
GOOGLE_APPLICATION_CREDENTIALS=/path/to/service-account.json \
  node draw-daily-quiz.cjs --write       # overwrite today's daily_quiz doc
node draw-daily-quiz.cjs --write --date 2026-10-15   # draw for a specific date
COUNT=8 node draw-daily-quiz.cjs --write             # fixed count instead of random 5-10
```

Re-running for the same date is safe -- it replaces that day's draw with a
fresh random sample, it does not append to it.

This runs automatically every day via the `Daily Quiz draw` GitHub Actions
workflow (`.github/workflows/daily-quiz-draw.yml`), scheduled for 00:05 UTC
so it lands just after the UTC day the next `dateKey` is keyed to. The
workflow needs a repo secret, `FIREBASE_SERVICE_ACCOUNT_KEY`, holding a
base64-encoded service-account JSON key for `ecosort-386b1` (the same kind of
key used to run these scripts locally) -- it isn't set yet, so until someone
adds it the scheduled runs will fail; `draw-daily-quiz.cjs --write` run
locally works regardless. It can also be triggered manually from the
Actions tab (`workflow_dispatch`).

## Recycle map points

**Seeding.** `firestore-seed/seed-recycle-points.cjs` imports every
`amenity=recycling` in Malaysia from OpenStreetMap (about 250 in October
2026: 119 centres, 131 bins, more than half without any `recycling:*` tag)
as `approved` rows with ids `osm_<type>_<id>`:

```sh
cd firestore-seed
npm install
node seed-recycle-points.cjs            # dry run, writes osm-preview.json
GOOGLE_APPLICATION_CREDENTIALS=/path/to/service-account.json \
  node seed-recycle-points.cjs --write  # upsert into ecosort-386b1
```

The Admin SDK bypasses the rules. That same service-account key cannot
*deploy* rules or indexes, though (`firebaserules` answers 403): deploy with a
personal `firebase login` as above. Re-running overwrites `osm_` rows (fix
OSM data on openstreetmap.org, not in the console) and never touches
community rows. OSM data is ODbL; the Map tab carries the attribution line
under the map, and the base map's own attribution sits behind its (i)
button.

**Moderating a community point.** Submissions are written as `approved` and
need no action to appear. To take one down, open `recycle_points/<id>` in the
console and either change `status` to `pending` -- it disappears for everyone
but its author, who sees it marked "Pending review", and changing it back
restores it -- or delete the document. There is no in-app moderation screen.

Points submitted before 2026-10-12, when new points still waited for a manual
approval, are `pending` until someone changes them to `approved` the same way.

**Base map.** Tiles come from OpenFreeMap's `liberty` style: no API key, no
account, no billing. Google Maps would have needed a billing account, which
the Spark plan avoids (the same reason images are on Hosting, above).
Directions are handed to Google Maps through its keyless
`https://www.google.com/maps/dir/?api=1` URL.
