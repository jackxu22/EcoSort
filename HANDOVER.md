# EcoSort handover — 2026-09-26

**Organic is set aside and `battery` is in, and that is the headline.** Ten
classes now, all ten measured: plastic 0-3, metal 4-5, glass 6, paper 7-8 and
`battery` 9, the ids regrouped by material in the same migration
(`classes.yaml` 0.9.0). `models/0.1.0` is `yolo26n_320-9`: **mAP50 0.880**
standard, **0.811** as the app runs it, `battery` 0.973 / 0.859 on 40 reviewed
held-out images. See "Organic out, battery in".

**The nine old classes read a little lower, and that is measured, not
assumed.** On the 790 held-out images both sets share, 0.849 -> 0.836, mostly
`food_can` -0.07 and `cardboard_box` -0.04. Not battery confusion. One run
cannot say what it is; a second seed can.

**The Android side changed with it, on the user's instruction.** ORGANIC is
gone from `WasteCategory`, `battery` maps to a new E_WASTE category, and Room
went to schema v6 for an `e_waste_count` column. The stale 0.7.0 labels
(`plastic_cup` and three more) came out of the mapping too -- they had kept
`WasteCategoryTest` red on main since 2026-09-21. 322 unit tests pass;
`Migration5To6Test` compiles and has never run on a device. (It ran, and
passed, on the emulator on 2026-10-12; see "On-device" below.)

The rest of this header is from 2026-09-23 and still true.

**The held-out set was rebuilt and hand-reviewed.**
797 images, every one looked at by the user across eight rounds. The set it
replaces — 886 images — had never been reviewed at all, and was measuring
things the app never sees: 43% of its boxes sat in images crowded with their
own class and 7% were specks under 1% of the frame. `models/0.1.0` is
`yolo26n_320-8`, trained on the new split.

**The new headline is mAP50 0.885 over 9 classes. It is not 0.667 plus
anything.** Different images, nine classes instead of eleven, and corrected
`food_can` labels. No clean comparison exists in either direction, because each
model trained on images in the other's held-out set. Read "Current model"
before quoting it anywhere.

**`food_can` was half wrong.** Open Images `Tin can` is not the material name
it looks like: 615 of the ~1,050 images reviewed under it are aluminium drink
cans. They are corrected in `relabel.txt` and the label files are rewritten.
This was a training-set fault, not only a measurement one — the model had been
taught "drink can = food_can" every round until now.

**`fruit` and `food_waste` were in limbo** -- decided 2026-09-26, see above.

**2026-09-22: a sixth source, `roboflow_plastic`.** Added to thicken
`plastic_bottle` and `plastic_bag`; a clean A/B showed it did not move either,
and lifted `plastic_food_container` +0.109. See "The plastic round", which also
carries the most reusable number in this file: how big single-run noise is.

Week 9 of 12. Week 1 was Mon 2026-07-27, so:

- **The MVP demo on Fri 2026-09-04 has passed.** Nothing in this repo records
  how it went. Whoever picks this up should find out before planning around it.
- **W12 = Oct 12–18 is the final deliverable and has never moved.** From
  2026-09-26 that is two and a half weeks.

---

## What changed since the last handover (2026-08-27)

Only one person committed on the Android side: **Xu Jinghao, 2026-09-11 to
09-13, four commits, 69 files, +8,151 / −159.** All of it Android data layer
and gamification, which is his half of the ownership table.

| commit | what landed |
|---|---|
| `8089adc` | Firebase Auth + Firestore wired in |
| `ee86638` | local-first Room writes, Firestore sync engine |
| `43eda9e` | Google Sign-In, login and register screens |
| `beae6e4` | level-up celebration, real-time impact metrics |

The design holds up. `DefaultSyncEngine` imports neither Android nor Firebase,
so it is tested on the JVM; every row is written `is_synced = 0` and flagged
only after the `WriteBatch` commits; conflicts resolve by **per-field maximum**,
which is commutative and idempotent, so it does not matter which phone syncs
first. Room migration 2→3 ships with its own migration test.

**Verified 2026-09-21:** `testDebugUnitTest` → **194 tests, 0 failures,
0 skipped**, BUILD SUCCESSFUL. One warning, in test code only:
`FakeAuthRepository.kt:156` unnecessary safe call.

### Two branches are sitting unmerged

| branch | author | date | state |
|---|---|---|---|
| `feat/scrum-49-iou-tracker` | Hiew | **2026-09-09** | ahead 1, behind 4 |
| `feat/learn-impact-tabs` | Hiew | 2026-08-25 | ahead 1, behind 35 |

The tracker branch is the one that matters: +835 lines, `BoxTracker.kt` (237)
and `BoxTrackerTest.kt` (366), following objects across frames. **It edits
`ScanViewModel.kt`, `ScanScreen.kt` and `strings.xml`, and so does Xu's
`beae6e4`, which landed four days after it.** That is a three-file conflict
that gets worse the longer it waits, on the screen the demo actually shows.

### The AI side, 2026-09-21 to 09-23

Between 2026-08-27 and 2026-09-21, `ai/`, `models/` and `docs/` were
byte-identical. Since then, in order: the 15 → 11 class cut, a refactor of the
whole `ai/` tree, the `cardboard_box` diagnosis, the `roboflow_plastic` source
and its A/B, and then the held-out rebuild that this document now leads with.

---

## Where things stand

```
make check            158 passed + `--verify-all ok 0.1.0`   (2026-09-26)
android               testDebugUnitTest 322 passed            (2026-09-26)
                      assembleDebug + assembleDebugAndroidTest build; lintDebug
                      not run -- offline, and datastore-preferences-jvm 1.1.7
                      is not in the Gradle cache
held-out mAP50        0.880 (mAP50-95 0.740) over all 10 classes, 839 images
                      0.811 as the app runs it (score_litert.py)
```

| config | version |
|---|---|
| `ai/configs/classes.yaml` | 0.9.0 — 10 classes, all measured |
| `ai/configs/label_map.yaml` | 0.14.0 — 7 sources; `class_caps` and `crowd_limits` both empty |
| `models/0.1.0/` | `yolo26n_320-9`, shipped 2026-09-26 |

Dataset: 19,972 images in `raw/` across seven sources, 5,956 dropped as
near-duplicates, 7,099 excluded by hand (5,573 of them the organic set-aside),
839 held out, **train 6,310 / val 733**.

The judgement files, all in git, all keyed on content hashes:

| file | lines | what it holds |
|---|---|---|
| `excluded_manual.txt` | 7,099 | images a person rejected, and since 0.8.0 every image holding an organic box |
| `relabel.txt` | 676 | class corrections, 615 of them `food_can` → `aluminum_can` |
| `test_manifest.txt` | 839 | the held-out set, stamped with the class version and what was not measured (nothing, now) |
| `excluded_duplicates.txt` | 5,956 | derived; regenerate with `review.py --near-duplicates` |
| `roboflow_verdicts.txt`, `roboflow_novelty.txt`, `roboflow_plastic_novelty.txt`, `roboflow_battery_novelty.txt` | — | per-image Roboflow judgements, keyed on `zoo/` hashes |

**Versioning is suspended.** `models/0.1.0` is overwritten on every retrain
while the class list moves, so the version string does not distinguish builds.
Fine while nothing is released and every build stages the model fresh; start
versioning again the moment an APK goes to anyone.

## Organic out, battery in (2026-09-26)

### What was decided, and in what order

Three decisions in one day, and the path matters because two of them were
undone before anything was committed:

1. **Delete `fruit`, keep `food_waste`.** Migrated and verified, then undone.
2. **Fold `fruit` into `food_waste`**, on the user's reasoning that the app only
   has to say "this is food, keep it out of the recycling", so which food is a
   question nobody downstream asks. Migrated from the backup and verified; a
   review of the 543 food images the cap trained on was set up. Then undone.
3. **Set organic aside and add `battery`**, "because I only want to compare
   recyclable against non-recyclable". What that framing does not explain --
   food is as non-recyclable as anything -- the data does: all of it was
   Open Images `Bread`, `Broccoli`, `Carrot`, `Apple`, `Banana`, `Orange`,
   `Tomato`, whole fresh produce on plates, shelves and market stalls, almost
   none of it scraps. If organic comes back, bring it back as one class;
   `classes.yaml` keeps the reasoning.

Each migration started from the same backup,
`~/ecosort-data/labels.backup-before-0.8.0.tar.gz`, restored in place --
`dataset/` hard-links into `raw/`, so a new inode would strand it -- and checked
class by class against it.

### What the migration did

- **Regrouped the ids** by material while every id was moving anyway: plastic
  0-3, metal 4-5, glass 6, paper 7-8. The table is in `classes.yaml`.
- **Organic out.** 5,574 images and 16,296 boxes. Every image holding one went
  to `excluded_manual.txt`, live or not, so a near-duplicate pass cannot bring
  one back with unlabelled food in it. Only 8 held a kept class: 9 boxes lost.
- **`battery` appended** as id 9, from `roboflow_battery`
  (`goeys-workspace/battery-kxr6t-fbbnr`, CC BY 4.0). 999 files, 588 originals
  by `probe_source.py` -- the README said no augmentation, and 394 files were
  copies again. All five source classes map to one: the disposal answer does
  not change with the kind. The roboflow block's area bounds, measured: 13
  images left holding an unlabelled battery under the global bounds, 2 under
  these. 579 imported, 73 rejected by hand (crowded piles, mostly: 31% of the
  boxes in 12.6% of the images), 506 train.
- **Carved battery in.** 40 images, 58 instances, reviewed to the held-out
  standard. The same carve moved 7 of the 797 out and 9 in: a fresh
  near-duplicate pass over the grown library put 5 held-out images in
  clusters, 2 of them with a training image -- a leak the old pass had missed.
  None of the 49 new images was rejected.
- **Android followed**, on the user's instruction: ORGANIC out of
  `WasteCategory`, E_WASTE in for `battery`, the four labels 0.7.0 deleted
  finally out of the mapping, and Room schema v6 adding
  `daily_stats.e_waste_count`. `organic_count` stays as an unwritten column;
  dropping it needs SQLite 3.35 or a table rebuild.

### What it cost the old classes

Scored on the 790 held-out images both sets share, clean for both models:

| | 320-8 | 320-9 |
|---|---|---|
| mean of the 9 old classes, conf 0.001 | 0.849 | 0.836 |
| the same at the app's 0.25 floor | 0.825 | 0.803 |
| `food_can` / `cardboard_box`, conf 0.001 | 0.688 / 0.791 | 0.621 / 0.750 |

Not battery confusion: on those 790 images the new model fires `battery` 4
times, and covers 1 `food_can` and 1 `aluminum_can` box with it. Candidates, and
one run cannot separate them: ~1,100 organic images left training;
`optimizer: auto` picked lr 0.000714 rather than 0.000667, because its formula
depends on the class count; the run went the full 100 epochs where 320-8 stopped
at 96; and a class moves 0.03-0.06 on one run by itself. **Run a second seed,
and do not let its held-out score pick which seed ships.**

### The order of the review tools, which I got wrong once

`review.py --near-duplicates` clusters the FiftyOne review dataset, not `raw/`.
After an import, `--build` first, then `--near-duplicates` -- the other way
round clusters the library as it was, stamps the old coverage, and
`06_carve_heldout.py` refuses (correctly) until it is run again. The rebuild
recipe below already had it right.

## What the cut actually bought

15 classes became 11 on 2026-09-21. Gone: `plastic_cup` (id 1),
`plastic_bottle_cap` (12), `plastic_cutlery` (13), `straw` (14).

**The headline moved 0.614 → 0.667 and almost none of that is learning.** The
old number averaged these same 11 classes plus `plastic_cup` at 0.075. Drop one
0.075 from a 12-way mean and 0.614 becomes 0.663 with no retraining at all. The
retrain then moved 0.663 → 0.667, which is noise.

| class | before | after | delta |
|---|---|---|---|
| `plastic_bag` | 0.401 | 0.487 | **+0.086** |
| `paper_sheet` | 0.720 | 0.793 | +0.073 |
| `food_can` | 0.643 | 0.690 | +0.047 |
| `plastic_bottle` | 0.684 | 0.730 | +0.046 |
| `cardboard_box` | 0.548 | 0.576 | +0.028 |
| `snack_bag` | 0.965 | 0.965 | 0.000 |
| `aluminum_can` | 0.811 | 0.779 | −0.032 |
| `glass_bottle` | 0.755 | 0.717 | −0.038 |
| `food_waste` | 0.470 | 0.428 | −0.042 |
| `fruit` | 0.504 | 0.453 | −0.051 |
| `plastic_food_container` | 0.790 | 0.717 | **−0.073** |

Six up, four down, one flat. This is the closest to like-for-like the project
has ever had — the held-out set is 886 of the same 934 images with identical
labels, a subtraction rather than a re-carve — but `plastic_food_container` and
`snack_bag` still rest on 46 and 33 instances, so do not read a causal story
into either end of that table.

**What the cut did buy is structural.** Every remaining class clears the
30-instance floor, so `heldout_map50` and `heldout_map50_all_classes` are the
same number for the first time since 0.4.0. The headline no longer needs the
footnote it has carried through four rounds.

`nms_required` is also measured now rather than defaulted. The export probe had
been running on an image the model returns nothing on, so the field shipped
unverified; on a 12-can frame it reports 15 detections at a worst same-class
IoU of 0.182, which says the graph already applies NMS and the Android side
must not apply it again.

### What it cost, counted before it was spent

564 boxes left `raw/` and 60 left the held-out tree. 309 raw images held a cut
class: 227 were left with nothing at all, and 82 keep a class that survives —
49 of those are a plastic bottle photographed with its cap.

All 309 went to `excluded_manual.txt`, not just the 227, on the rule this
project has applied since 0.6.0: dropping a whole image is fine, stripping a
label off a kept image is not, because an unlabelled object in a kept image
teaches the detector that the object is background.

That cost the survivors `snack_bag` −12.1% of its boxes, `plastic_bag` −5.7%,
`plastic_bottle` −2.8%, and everything else at or under 1.0%. Worth noting
against the table above: snack_bag lost the most and did not move at all.

### The migration, and how it was checked

Removal is the expensive direction — ids shift, and a stale label file is not
out of range, so nothing raises. It was done because it could be checked:

    ids  0 -> 0   and  2..11 -> 1..10
    19,094 label files rewritten, 624 boxes removed, 11 classes verified equal

Every kept class held exactly the same box count before and after. The label
files were tarred first, to `~/ecosort-data/labels.backup-before-0.7.0.tar.gz`.

The held-out tree cannot be filtered by an exclusion list — the eval reads it
directly — so its 48 were physically moved to
`~/ecosort-data/test.rejected-0.7.0/`, and `test_manifest.txt` was re-stamped
at 886 under classes 0.7.0.

Both of those, and every `test.bak*`, were deleted by the user on 2026-09-22
to make room for the plastic download. `~/ecosort-data/` now holds only
`dataset/`, `raw/`, `test/`, `zoo/` and `.fiftyone/`, and **`test/` is the only
copy of the held-out set.**

### Two things the cut falsified

**TACO's 209 unmapped bottle caps and 157 straws are moot.** They were the
previous handover's headline recommendation, worth eight and five times their
class — and they fed two of the four classes this round deleted. Same lesson as
the Roboflow round, one level up: **a mapping decision is worth nothing until
the class list is settled.**

**The roboflow `min_box_area` override has lost its justification.** It exists
to save "49 of 106 plastic_bottle_cap boxes", and that class is gone. Measured
on the migrated library it now admits 10 boxes across all surviving classes,
0.6% of that source. Left in place deliberately: raising it changes what gets
imported and only means anything before a re-fetch. The number is recorded in
`label_map.yaml` beside the value.

## The held-out rebuild (2026-09-23)

The user's words for why: *"目前的质量参差不齐"* — the quality is uneven. It
was, and measurably so. The 886-image set had never been reviewed, and the
profile said what it was made of:

| | old set (886) | new set (797) |
|---|---|---|
| boxes in images crowded with their own class | **43%** | 0% |
| boxes under 1% of the frame | 7% | 0% |
| boxes per image | 2.0 | 1.2 |
| images reviewed by hand | 0% | **100%** |
| classes measured | 11 | 9 |

`fruit` was the extreme: 257 boxes from 69 images, 74% of them in market stalls
and fruit bowls. `cardboard_box` was 46% crowded, on a class whose recall was
already known to be 83% on single-box images and 28% on four-plus. **The set was
mostly measuring scenes the app never sees.**

### What was wrong with the old carve, and what replaced it

Three faults, all in `06_carve_heldout.py`, now fixed and moved into
`ai/src/ecosort/heldout.py` where they are tested:

1. **It filled a box quota per class**, so one crowded image consumed twenty
   slots. Now the quota is images: 15% of a class's eligible images, at most
   120, at least 40 but never more than a quarter of the class.
2. **Nothing kept crowds or specks out.** Now an image is ineligible if it
   holds four or more boxes of any one class, or any box under 2% of the frame.
   Both disqualify the whole image rather than the offending box, because a
   held-out label file carries every box in its image. **They stay in
   training** — dropping crowds there was tried in the cardboard round and made
   that class worse.
3. **The draw came from one shared RNG stream.** Rejecting one planned image
   re-drew 918 of the other 1,110, measured. No review could ever converge.
   The order is now keyed on each image's own content hash, so a rejection
   replaces that image and nothing else — tested, and the property the whole
   review depends on.

A fourth change makes the undecided classes safe: `--skip-class` leaves a class
out of the set entirely, along with any image holding it, and records that in
the manifest note. `09_eval_heldout.py` reads it back and says "skipped at the
carve" instead of "needs more source data", which is the difference between a
decision and a data problem.

### The review, eight rounds

```
round 1   1,058 planned    143 rejected   52 relabelled
round 2     187 new         47 rejected   45 relabelled
one-pass  890 Open Images food_can images: 518 relabelled, 97 rejected
round 3      42 new         20 rejected
round 4      35 new         27 rejected
round 5      26 new         15 rejected
round 6      13 new          8 rejected
final       25 + 17 + 9 + 4 + 2 + 1, reviewed in batches until none were left
```

Each round: `--dry-run --json` writes the plan, the user tags in FiftyOne,
`review.py --apply` records the rejections, dry-run again. Only the
replacements are new, so the work shrinks instead of restarting.

**The rule the reviewer applied, which is stricter than for training data:**
reject an image if any object of the 11 classes is unlabelled, if a box has the
wrong class, or if a box is badly placed. A missing label in the held-out set
turns a correct detection into a false positive, so it costs twice.

The rule that had to be said out loud: **reject what is wrong, not what is
hard.** Dark, blurry, half-occluded and cluttered images stay, as long as the
labels are right. Rejecting hard images makes the set easier and the score
higher for no reason.

### The `food_can` discovery, which was the bigger find

Round 1 turned up drink cans labelled `food_can` — Open Images maps `Tin can`
to it, and its `Tin can` is not a material name in practice. Two rounds
measured the rate: 50 of 85, then 43 of 58. That pointed at the training set,
not the held-out set, so the review widened: **all 890 remaining Open Images
`food_can` images in one pass.**

```
518  drink cans, relabelled food_can -> aluminum_can
 97  rejected
275  left as real food tins
```

58% of the class. The effect on the library:

| class | eligible images before | after |
|---|---|---|
| `food_can` | 1,133 | 558 |
| `aluminum_can` | 462 | 1,025 |

**So expect `food_can` to look worse in future rounds and `aluminum_can`
better, and neither to mean what it looks like.** `food_can` lost half its data
and kept only the hard half; `aluminum_can` more than doubled. The old
`food_can` score was partly the reward for calling a Coca-Cola can a tin.

CLIP was tried as a way to sort the 890 by how drink-can-like they looked, to
make bulk tagging safe. It does not work here: scored against the user's own
verdicts, the best of six prompt-and-crop variants reached AUC 0.69, where 0.5
is random. The ordering was kept, the bulk selection was not. Four automated
shortcuts have now been measured on this project and none has replaced looking:
the washed-out detector found 6 of 110, the near-duplicate pass caught 90.4% of
augmented copies, `min_box_area` cannot see a mislabel, and this.

### What it cost, and what it did not

The set is smaller (797 vs 886) and narrower (9 classes vs 11), and every
number from before it is now historical. What it buys is a measurement that
means something: the classes are scored on single objects, correctly labelled,
big enough to see — which is what the app does.

It does **not** fix the sources. `cardboard_box` is still 85% Open Images,
`snack_bag` still 100% Roboflow, and no held-out image was ever shot on the
target phone.

## The plastic round (2026-09-22)

A Roboflow export the user found and downloaded,
`goeys-workspace/plastic-jsgxs-b58ov`, CC BY 4.0, named `roboflow_plastic`.
Single objects on floors, tables and plain backgrounds, shot on phones — the
closest thing in the library to how the app is actually used.

### What 8,468 files turned out to be

**1,811 photographs.** The export's README says "no augmentation", which is
true of the export and not of the images: they were rotated, re-lit and
re-cropped upstream, several copies per photograph. `probe_source.py` — new
this round, and the generalisation of the Roboflow probe whose build steps
were never written down — joins copies on embedding distance **and** on
Roboflow's `<stem>.rf.<hash>` filename stem, per original rather than
transitively. (Transitive joining was tried first and chained 145 photographs
into one cluster.)

```
8,468 files -> 8,466 distinct   -> 1,811 originals
            -> 1,695 new, 116 already in the library      ai/data/roboflow_plastic_novelty.txt
            -> 1,233 imported, 1,468 boxes                  after the class map and area bounds
            -> 1,101 train on it                            after 132 rejected by hand
```

Mapped: `plastic bottle`, `plastic bag`, `plastic container`. Dropped: cup,
straw and utensil (their classes are gone) and `object`. The reasons for each
are in `label_map.yaml`.

**Every container and every bottle/bag image was looked at by the user**, in
`review.py`: 22 containers rejected (marketplace listings with dimensions drawn
on, a catalog grid, a blank frame) and 110 bottles and bags (washed out to
near-white, or not what the box claims). An automated washed-out detector —
pixel spread inside the boxes, calibrated on the container verdicts — was
tried alongside and found 6 of the 110. Do not rely on it.

### The A/B, and why it had to wait for a fix

`class_caps` used to shuffle list positions, so adding a source with **no fruit
in it at all** re-drew which fruit and food_waste images trained, and an A/B on
any source was confounded by it. Fixed first (`f07430c`): the draw is now keyed
on each image's own hash. Then `07_merge_split.py --exclude-source` (`be2df64`)
built the baseline from the same tree. The two datasets differ by exactly the
1,101 images and nothing else — checked, not assumed.

Scored in one process, on the same 886 held-out images, with the shipped head
(`one2many+nms`, IoU 0.6):

| class | held-out | shipped before `320-4` | baseline `320-6` | with new `320-7` | new data |
|---|---|---|---|---|---|
| `plastic_bottle` | 155 | 0.730 | 0.735 | 0.726 | −0.009 |
| `plastic_bag` | 148 | 0.487 | 0.467 | 0.446 | −0.021 |
| `aluminum_can` | 95 | 0.779 | 0.763 | 0.743 | −0.020 |
| `food_can` | 260 | 0.690 | 0.668 | 0.659 | −0.009 |
| `glass_bottle` | 190 | 0.717 | 0.748 | 0.752 | +0.004 |
| `cardboard_box` | 250 | 0.576 | 0.575 | 0.534 | −0.041 |
| `paper_sheet` | 99 | 0.793 | 0.765 | 0.756 | −0.009 |
| `fruit` | 257 | 0.453 | 0.513 | 0.498 | −0.015 |
| `food_waste` | 251 | 0.428 | 0.473 | 0.466 | −0.007 |
| `plastic_food_container` | 46 | 0.717 | 0.684 | **0.793** | **+0.109** |
| `snack_bag` | 33 | 0.965 | 0.965 | 0.965 | 0.000 |
| **mAP50** | | 0.667 | 0.669 | 0.667 | |
| **mAP50-95** | | 0.516 | 0.516 | 0.522 | |

### How big noise is here — the most reusable number in this file

`320-4` → `320-6` changed **only which fruit and food_waste images the caps
drew** (the train/val split is hash-keyed, so nothing else moved). Classes whose
data did not change at all still moved by up to 0.033 — `plastic_food_container`
−0.033, `glass_bottle` +0.031, `paper_sheet` −0.028 — and fruit and food_waste
moved +0.060 and +0.045 on a redraw of equal size.

**So a single training run swings a class by 0.03–0.06 on its own.** Any
per-class difference smaller than that, from any experiment, is not evidence.
Against that yardstick the new source did one thing: `plastic_food_container`
+0.109, on 46 instances. The two classes it was added for, bottle and bag, did
not move.

### What this did not measure

The held-out set was deliberately **not** re-carved, so the comparison stayed
like-for-like. That means it holds **none** of `roboflow_plastic`'s kind of
image. What was measured is whether single-object phone photos help on the
other five sources' kind of image — warehouse shelves, beach litter, cluttered
Open Images scenes. They do not. **Whether they help the app — one object held
in front of a POCO F6 — nothing in this repo can measure.** The held-out set
has never contained a frame from the target phone.

Shipped anyway, as `yolo26n_320-7`: nothing fell outside noise, mAP50-95 is
the highest of the three, and it carries the one real gain. That is "did not
lose", not "won", and the commit message says so.

## Next up

In the order that avoids rework:

1. **A second seed of `yolo26n_320-9`'s config**, to find out whether the
   old classes' drop is noise. ~25 minutes. The nano-baseline comparison
   wants the same (docs/benchmarks/nano-baselines.md), so do both together.
2. **Tell Xu and Haruto about E_WASTE**, and run `connectedDebugAndroidTest`
   once on the POCO F6: it is the only way `Migration5To6Test` -- and every
   other migration test -- has ever run.
3. **A test set shot on the target phone.** Still the highest-value thing on
   the data side and still not started. Every held-out image comes from a
   public dataset; nothing here measures a POCO F6 in a kitchen. A few dozen
   real items, a few frames each, labelled, kept apart from `test/` and never
   shown to a fetcher or the merge.
4. **Open Images `cardboard_box`, in one pass.** The same shape the `food_can`
   round took, and the same reason: 85% of the class is Open Images `Box`, the
   review kept finding wooden crates and puzzle boxes under it, and fixing only
   the held-out images leaves the training set teaching the mistake. About
   1,600 images, roughly twice the `food_can` pass.
5. **Archive what cannot be re-fetched.** See "Archiving the data". The first
   ~385 MB is a plain `git add`, no LFS and no tooling -- plus
   `raw/roboflow_battery` now; the original zip is in the user's Downloads.

Not on the AI side's plate: the rest of the Android work, including the
unmerged `feat/scrum-49-iou-tracker` branch. The WasteCategory/E_WASTE change
was made from this side on the user's instruction; the teammates own
everything around it.

## Archiving the data

The user wants the already-fetched, already-remapped images to live in this
repo, so the dataset stops depending on fetchers that can rot, and intends to
keep adding public sources on top. The risk is real. **Four of the six
sources cannot be reproduced by `make data` alone:**

| # | source | arrives how | reproducible? |
|---|---|---|---|
| 01 | Open Images V7 | FiftyOne Zoo | **yes, automatic** |
| 02 | TACO | annotations from GitHub, images from **Flickr URLs inside them** | annotations yes, images rot |
| 03 | HF garbage | public parquet, no auth | **yes, automatic** |
| 04 | Drinking Waste | Kaggle; the fetcher does **not** download, it raises and tells you to run `kaggle datasets download` after `kaggle auth login` | manual step |
| 05 | Roboflow | expects an already-unpacked export under `<zoo>/roboflow/`; **the zip was deleted and the 16 GB tree is the only copy** | manual, and fragile |
| 05 | Roboflow `--source roboflow_plastic` | same, under `<zoo>/roboflow_plastic/`; added 2026-09-22 | manual; check whether the zip survived |

**And the images are not the fragile part — the judgements are.**
`excluded_manual.txt` (1,453), `relabel.txt` (676), `roboflow_verdicts.txt`,
`roboflow_novelty.txt`, `roboflow_plastic_novelty.txt` and
`test_manifest.txt` (886) are all keyed on the sha256 of specific bytes,
and re-running a fetcher is not guaranteed to reproduce the same bytes. Re-fetch
TACO and every judgement that no longer matches goes **silently** back into the
training set.

That is already half-solved and worth knowing about before designing anything:
`excluded_manual.txt` carries a per-source fingerprint of `raw/` in its header,
and `compare_raw_fingerprint()` reports drift. **Git already holds the proof of
what the data is. What it does not hold is the bytes.**

### What there actually is

Measured 2026-09-21 and updated for `roboflow_plastic` and the
2026-09-23 carve; apparent size:

| tree | apparent size | on-disk cost | files | regenerable? |
|---|---|---|---|---|
| `raw/` | **5.38 GB** | 5.38 GB | 19,393 images + 19,393 labels | only by re-fetching |
| `dataset/` | 1.93 GB | **0** — hard links into `raw/` | 15,207 | **yes**, from `raw/` in about a minute |
| `test/` (held out) | **~195 MB** | a real copy | 797 pairs | rebuildable from `raw/` + the manifest, while `raw/` holds the same bytes |
| `zoo/` | 26 GB | 26 GB | download cache | irrelevant, never commit |

`raw/` by source: `openimages` 2.6 GB, `taco` 1.6 GB, `drinking_waste` 775 MB,
`roboflow` 127 MB, `hf_garbage` 120 MB. Since then, `roboflow_plastic`: 1,233
images, ~43 MB — the fetcher resizes on the way in, as it does for `roboflow`.

**`du -sh *` misreports these**, which is worth knowing before quoting a number
from it. 15,204 of `raw/`'s files are hard-linked into `dataset/`, and du counts
a shared inode once, under whichever sibling it walks first — alphabetically
that is `dataset`, so `dataset` appears to hold 1.9 GB and `raw` only 3.3 GB.
Resolved by inode, `dataset/` costs nothing and `raw/` holds all 5.34 GB.

For a commit that matters twice over. Git is content-addressed, so committing
both trees would store one blob per distinct file, roughly 5.34 GB — but git
does not write hard links, so a **checkout would materialise 7.27 GB**. Only
`raw/` is worth committing; `dataset/` is a build product of it.

### GitHub's limits

- **100 MB per file** — hard block. Images average ~290 KB. Not a problem.
- **2 GB per push** — hard block. **3.3 GB cannot be pushed in one go.** It
  would have to be committed and pushed source by source.
- **Repo size** — under 1 GB is GitHub's stated ideal, under 5 GB is "strongly
  recommended". Soft, but this lands at the edge of it.
- **Git LFS free tier** — 1 GB storage and 1 GB/month bandwidth. 3.3 GB needs
  paid data packs ($5/month per 50 GB), and *bandwidth* is the worse half:
  four teammates cloning once is ~13 GB.

Re-check these before relying on them; they change.

### The constraint that actually blocks it

**`ai/src/ecosort/paths.py` refuses any data path starting with `/mnt/`**, and
raises with the reason: reading small images over the 9P mount is an order of
magnitude slower than ext4. That guard was written deliberately.

The repo is at `D:\Documents\EcoSort`, which is `/mnt/d/...` from WSL. Putting
`raw/` in the repo puts 19,393 small files on exactly the mount that guard
exists to keep them off. Training reads `dataset/`, not `raw/`, so training
itself survives — but every merge would then read 19,393 files over 9P.

And the second one, from the environment notes: **the WSL clone's copy lands on
the `ext4.vhdx`, which is on C:, which had 58 GB free at 88% used, and which
only ever grows.** Deleting inside WSL does not give the space back. Committing
5.34 GB costs the WSL side ~8.6 GB that is hard to reclaim.

### Do not zip it and push

The obvious move is to zip `raw/` and commit the zip. It is the worst of the
options and it does not even reach the server:

- **100 MB per file is a hard block.** A 5.34 GB zip is rejected. It would have
  to be split into roughly 55 parts.
- **2 GB per push is a hard block.** Even split, the first push is rejected.
- **JPEGs do not compress.** A zip of this saves single-digit percent.
- **A zip is one opaque blob, which is the real cost.** Git deduplicates by
  content, so loose files mean adding a sixth source adds only that source's
  blobs. Inside a zip, changing one image makes the entire archive a new blob,
  stored forever. Two more rounds of adding data is +10 GB of history that
  cannot be pruned without every clone being rewritten.

Zipping removes the only advantage git has here.

### Sort by "irreplaceable × small", not by size

The useful accident is that **the least reproducible piece is also the
smallest**:

| tier | what | size | reproducible? | where |
|---|---|---|---|---|
| 1 | the judgement files in `ai/data/` | ~1.7 MB | **never** | **already in git** |
| 2 | `test/` held-out | **~195 MB** | only while `raw/` is unchanged | **git, loose files** |
| 2 | `raw/roboflow` | **127 MB** | no, the zip is gone | **git, loose files** |
| 2 | `raw/roboflow_plastic` | **~43 MB** | only while the zip or `zoo/` tree survives | **git, loose files** |
| 3 | `raw/taco` + `raw/drinking_waste` | 2.4 GB | Flickr rot / Kaggle login | Release assets |
| 4 | `raw/openimages` + `raw/hf_garbage` | 2.7 GB | **yes, one command** | do not archive |

**~385 MB buys every irreplaceable piece**, needs no LFS, no split pushes and
no tooling. That is the step worth taking first and it is a plain `git add`.

Loose files rather than an archive, so that a future re-carve of `test/` adds
only the images that actually changed — it has been rebuilt five times already
and that difference compounds.

Tier 3 belongs in **GitHub Releases**: files attached to a tag, stored by GitHub
but not part of the repository, 2 GB per file, free, and **`git clone` does not
fetch them**. Compare the three routes, because the middle one is the trap:

| | lives where | does `clone` pull it? | history | free allowance |
|---|---|---|---|---|
| committed to git | in the repo | **yes, all of it** | **every version, forever** | soft: under 1 GB ideal |
| Git LFS | pointers in git, blobs on an LFS server | **yes, by default** | every version | **1 GB storage + 1 GB/month** |
| Release asset | only on GitHub, outside git | **no** | delete and it is gone | 2 GB per file |

With four people on the team, one clone each of a 5 GB tree is 20 GB of
transfer, against an LFS allowance of 1 GB a month. Releases keep the clone at
a few MB. They are also the only one of the three that can be *undone* — useful
for a dataset that is going to be experimented with.

`gh` is not installed on either clone, so this is either `sudo apt install gh`
in WSL or drag-and-drop in the browser under Releases. The repo is private, so
assets need repo access to download, which the team has.

### One boundary worth stating

Keeping `raw/roboflow` (127 MB) preserves **what was imported**. It does not
preserve **the ability to import it differently** — the verdicts are keyed on
`zoo/roboflow` bytes, before the fetcher resizes, and that tree is 16 GB and
archivable nowhere. The environment note about keeping it still stands.

### The ordering that matters more than any of the above

**Git history is permanent. Settle the class list first, then archive.** Commit
images and then cut a class, and every image belonging to it stays in history,
reachable by every clone, removable only by a rewrite across four checkouts.

The 0.7.0 cut has now made this concrete twice over: it deleted 309 images'
worth of relevance, and it made TACO's 366 unmapped boxes moot. Both would have
been archived for nothing.

It is the same shape of mistake this project keeps meeting, and the earlier
two are written down elsewhere in this file: map the classes before measuring
redundancy and most of the mapping is wasted; import first and dedupe after
and 399 redundant images stay. **Git is the strongest version of "you cannot
clean it up afterwards" in the whole pipeline.**

Licensing is worth one look before anything is published: TACO's annotations
are MIT but its images are Flickr-hosted under assorted licences, and Open
Images carries its own terms. **This repo is private, which makes it a
non-issue today** and a real one the moment it is not.

### When a new source arrives

Two habits, both cheap at the time and expensive later:

1. **Cluster it against the library before mapping anything.** The rule this
   project keeps re-learning. `python ai/scripts/probe_source.py <source>`
   does it for any tree under `zoo/`.
2. **Record whether it can be re-fetched automatically**, while you still
   remember. That one fact decides whether it needs archiving at all, and it is
   far cheaper to write down on import day than to excavate six months later.

---

## The fetch / processing split already exists

The user asked to separate fetching from image processing. It is already
separated, and the seam is `raw/`:

```
ai/scripts/0N_fetch_*.py     46-71 lines: parse args, resolve paths, call the source
ai/src/ecosort/sources/*.py  fetch + map + export a YOLO tree into raw/<source>/
        ---- raw/ ----       the boundary: per-source, already remapped to EcoSort ids
ai/src/ecosort/merge.py      reads raw/, writes dataset/  (dedupe, split, relabel, caps)
```

The decisive detail is that **`find_export_dirs` discovers sources by looking
for an `images/` directory and never reads a per-source `dataset.yaml`.**
Nothing downstream of `raw/` knows or cares how `raw/` was produced. Delete
every fetcher and the merge, carve, train and export path still runs unchanged.

So committing `raw/` does not require restructuring anything. The only thing
that would actually need changing is `paths.yaml`'s `data_root` — and that runs
straight into the `/mnt/` guard described above.

---

## Six things to know before touching anything

### 1. The pipeline scripts are numbered, and 05 is the Roboflow fetcher

```
01 fetch_openimages       05 fetch_roboflow    09 eval_heldout
02 fetch_taco             06 carve_heldout     10 export_litert
03 fetch_hf_garbage       07 merge_split       11 gen_labels_txt
04 fetch_drinking_waste   08 train
```

`review.py`, `roboflow_review.py` and `probe_source.py` carry no number on
purpose: they are not pipeline steps. Adding a step means renumbering again,
not a letter suffix. `05` fetches both Roboflow exports, picked with
`--source`.

The bracketed prefix a script prints (`[09]`, `[review]`) is derived from its
own filename by `_bootstrap.tag()`, so a renumber cannot leave it stale again.

### 2. Three hash spaces, and mixing them fails silently

```
zoo/ hashes  ->  roboflow_verdicts.txt, roboflow_novelty.txt,
                 roboflow_plastic_novelty.txt
                 read BEFORE the fetcher touches the image
raw/ hashes  ->  relabel.txt, excluded_*.txt, test_manifest.txt, coverage stamps
                 computed AFTER the import, on what the merge reads
```

The Roboflow fetcher resizes on the way in, which changes the bytes. Look a
resized image up in a zoo-keyed file and every lookup misses without raising.

Every one of those files needs an explicit negation in `.gitignore` — `ai/data/*`
is excluded wholesale; `probe_source.py --write` checks for it. Forgetting one costs everyone except the person who
added it. That has happened once already.

### 3. Appending a class is cheap; deleting one is not

Ids 0–12 survived the 13 → 18 growth untouched, because the new classes were
appended. **Nothing in `raw/` had to be re-exported** — verified three ways:
every existing label file used ids in range, `find_export_dirs` discovers
sources by looking for an `images/` directory and never reads a per-source
`dataset.yaml`, and `label_map.yaml` changed only by addition.

Deleting is the other case, and it is the one the next round is about. See
"Deleting from the middle is the expensive direction" above.

### 4. Growing the library makes `06_carve_heldout.py` refuse to run

`excluded_duplicates.txt` carries a coverage stamp. If the library no longer
matches it, carve stops and tells you to run `review.py --near-duplicates`
first. Deliberate: 6,356 Open Images once entered training having never been
clustered, because no such check existed.

### 5. Review the PLAN, then carve

A rejection made after a carve reaches the training set and nothing else. The
held-out tree is a *copy* the merge never writes to, so a rejected held-out
image stays on disk and the eval keeps scoring it. The merge warns about this
on every run, and undoing it means moving files by hand and re-stamping the
manifest, which is what the 0.7.0 migration had to do.

Since 2026-09-23 there is no reason to get this wrong: `--dry-run --json`
writes the plan before anything is copied, and the draw is keyed on image
hashes, so rejecting a planned image replaces that one and leaves the rest of
the plan alone. Review the plan, `review.py --apply`, dry-run again, repeat
until nothing new appears, then carve.

### 6. Do not subtract the scores

The held-out set has been rebuilt six times since 2026-08-22, most recently on
2026-09-23 with different rules, a hand review and two fewer classes. Per-class
figures are worse than the overall for this: a carve samples the pool, so when
the pool's composition changes a class is measured on different *kinds* of
image. `cardboard_box`'s held-out set went from 5% Open Images to 92% between
two carves, and its score moved 0.534 → 0.824 across the last one without the
model getting better at anything.

And it is not only the ruler: a model trained after a carve has seen images the
previous held-out set was protecting, so **old weights cannot be re-scored on
the new set either**. There is no way to compare across a carve in either
direction.

---

## Current model

`models/0.1.0/`, from `~/ecosort-runs/yolo26n_320-9`, shipped 2026-09-26 on
`classes.yaml` 0.9.0. 100 epochs, best weights from epoch 82, 0.41 hours on the
RTX 5060. 2,376,786 parameters fused, 5.3 GFLOPs. train 6,310 / val 733.

**mAP50 0.880** (mAP50-95 0.740) over **all 10 classes**, 839 held-out images;
**0.811** (0.679) as the app runs it.

| class | mAP50 | mAP50-95 | app mAP50 | held-out images | instances |
|---|---|---|---|---|---|
| `snack_bag` | 0.973 | 0.787 | 0.995 | 40 | 43 |
| **`battery`** | **0.973** | 0.832 | 0.859 | 40 | 58 |
| `plastic_bottle` | 0.951 | 0.851 | 0.925 | 121 | 125 |
| `glass_bottle` | 0.934 | 0.820 | 0.894 | 114 | 135 |
| `plastic_food_container` | 0.899 | 0.815 | 0.785 | 47 | 51 |
| `paper_sheet` | 0.888 | 0.725 | 0.826 | 68 | 70 |
| `aluminum_can` | 0.845 | 0.695 | 0.766 | 120 | 141 |
| `plastic_bag` | 0.842 | 0.628 | 0.769 | 98 | 110 |
| `food_can` | 0.755 | 0.684 | 0.597 | 78 | 95 |
| `cardboard_box` | 0.743 | 0.560 | 0.691 | 120 | 167 |

**Do not read 0.885 -> 0.880 as "about the same".** A different ten classes,
7 held-out images swapped, and on the images the two sets share the old nine
went down, not sideways; see "Organic out, battery in". `battery`'s 0.973 is on
40 images from a single Roboflow export.

What it supports saying: on one object, correctly labelled, large enough to
see, eight of ten classes are above 0.84. What it does not support: any claim
about crowded scenes, tiny objects, organic waste, or improvement over any
earlier model.

Val split for reference: **do not quote it.** It is easier than the held-out
set by construction, and some val images share a near-duplicate cluster with
training ones by design of the split.

## Adding data, if a new source is still wanted

### Read this before choosing a source

**Cluster the candidate against the library before spending any effort on its
class list.** The Roboflow set looked like 14,466 images and was 86% redundant:
4,718 byte-identical to Drinking Waste, 7,552 its own augmentations, 1,992 new.
The class-mapping review happened before that was measured, and most of it was
work on images that were never going to be imported.

`ecosort-roboflow-probe` is the FiftyOne dataset that pass produced. **Its build
steps are not in the repo** — `roboflow_review.py` only loads it, and if it is
missing the entire rebuild instruction is one line of stderr ("cluster
zoo/roboflow against raw/"). Check it still exists before planning around it.

**For any new source, use `probe_source.py` instead**, which is that pass
written down and generalised. It clusters `zoo/<source>` against all of
`raw/`, groups Roboflow augmentations by filename stem as well as by embedding,
and with `--write` records one verdict per file in
`ai/data/<source>_novelty.txt`. The plastic round was its first use.

**And measure the source, do not assume it.** `07_merge_split.py
--exclude-source <source>` builds the same dataset without it; train both and
score them in one process. The plastic round is the worked example, and its
result — the two classes it was bought for did not move — is the reason.

**And do not trust the clustering to clean up after an import.** Threshold 0.2
catches byte-identical copies completely and augmented copies only 90.4%. If a
candidate is mostly redundant, filter at import time the way
`05_fetch_roboflow.py` does, using a recorded verdict file — not afterwards.

### Four ways a source arrives, and which to copy

| source | mechanism | copy it when |
|---|---|---|
| `openimages`, `coco` | `foz.load_zoo_dataset` | the set is in the FiftyOne Zoo |
| `taco` | annotations from GitHub, images from Flickr URLs | the set is a JSON manifest plus remote images |
| `hf_garbage` | `pd.read_parquet` off the Hub | the set is a HuggingFace parquet |
| `drinking_waste` | manual download, then read YOLO `.txt` | the set needs a login and ships YOLO already |
| `roboflow`, `roboflow_plastic` | manual download, read files directly, **no FiftyOne** | the set is a Roboflow YOLO export — add an `Export` entry to `roboflow.py` rather than a new module |

The first four all end the same way: build a FiftyOne dataset, filter it with
views, `export(dataset_type=fo.types.YOLOv5Dataset)`. Copy `drinking_waste.py`
for a YOLO-format download and `hf_garbage.py` for anything else.

`roboflow.py` is the exception: 16.5 GB unpacked with a 108 MP image in it,
which would not fit through a FiftyOne export at full size on a 24 GB WSL
instance. It resizes on the way in, which is why it also has to read its
verdict files on the *source* bytes. Each export it handles is one `Export`
entry — workspace, expected class list, novelty file, verdict file — so a
third Roboflow download is a data change, not a code change.

### More Open Images

`01_fetch_openimages.py` already runs; the limit is `label_map.yaml`, not the
fetcher. 0002 cut this source down to `Box` plus the organic categories because
its classes describe shape and ours describe material — `Bottle` is roughly half
glass, and no mapping can split it.

So "more Open Images" means one of:

- **more of what is already mapped** — raise `--max-samples`, but `fruit` and
  `food_waste` are already at their `class_caps` ceiling, so more of those
  changes nothing
- **a new Open Images class that is material-unambiguous by name** — the bar
  0002 set, and the reason `Tin can` and `Plastic bag` were later allowed back
- **a shape-labelled class plus per-image review** — the `can` / `plastic_box`
  pattern from Roboflow: map nothing by name, decide by eye, record the verdicts
  keyed by hash

The third is the one that would open up `Bottle`. It is also the most work, and
`roboflow_verdicts.txt` plus `read_verdicts()` are the machinery for it.

### COCO by hand

COCO is `enabled: false`, not deleted, precisely so this stays possible. Its
`cup` mixes ceramic, glass, paper and plastic, and ceramic is not a class we
have — which is the per-image review case again.

`make data-coco` runs its fetcher alone. Note that after any COCO import the
near-duplicate pass must re-run before a carve, and that COCO overlaps Open
Images more than either overlaps the material-aware sources.

### The order that avoids rework

1. `probe_source.py` the candidate. Count what is actually new.
2. Decide the class mapping — that is a taxonomy call and belongs to the user.
3. Import. If the source is mostly redundant, filter at import.
4. `review.py --near-duplicates` — the library grew, so the coverage stamp is
   stale and `06_carve_heldout.py` will refuse until this runs.
5. **Review by hand now, before carving.** A rejection made after a carve
   reaches training and nothing else.
6. `make carve` → `07_merge_split.py` → `make train` → export.

Steps 4 and 5 in the other order is what left 53 rejections unable to take
effect in the 2026-08-27 round.

### Things that will bite

- **A new file keyed by hash needs its own `.gitignore` negation.** `ai/data/*`
  is excluded wholesale and there are seven negations already.
- **Which hash space.** Read the file before the fetcher touches the image and
  it is a zoo hash; read it after and it is a raw hash. Mixing them misses every
  lookup without raising.
- **"No augmentation" in a Roboflow README describes the export, not the
  images.** `roboflow_plastic` said it and was 8,468 files of 1,811 photographs.
- **Automatic quality filters found 6 of 110.** The user's hand review of the
  plastic bottles and bags rejected 110; a pixel-spread detector calibrated on
  the container review found 6. Budget for looking.

---

## The review tooling

`review.py` runs every hand review: the rolling quality pass over the library,
and the held-out plan review that produced the current set.

```bash
source ~/ecosort-venv/bin/activate && cd /mnt/d/Documents/EcoSort

python ai/scripts/review.py --build            # rebuild the dataset from raw/
python ai/scripts/review.py --launch           # the undecided queue, :5151
python ai/scripts/review.py --relabel          # class tags -> relabel.txt, applied
python ai/scripts/review.py --apply            # reject tags -> excluded_manual.txt
python ai/scripts/review.py --near-duplicates  # ~7 min, GPU, rewrites the dup list
```

**Tag `reject` as a SAMPLE tag, not a label tag.** `--apply` reads
`match_tags`, which only sees sample tags. This is the opposite of
`roboflow_review.py`, where the verdicts are label tags.

**To correct a class rather than reject the image**, tag it with the class name
it should be — or a shorthand in `RELABEL_ALIASES`: `plastic_container` →
`plastic_food_container`, `aluminium_can` → `aluminum_can`. `--relabel` reads
the class it is correcting *off the image* rather than from you, and refuses an
image whose boxes are not all one class rather than guessing. For those, write
the correction in full: a tag of the form `food_can=aluminium_can` names both
sides and needs nothing inferred.

**`--relabel` adds to `relabel.txt`, it does not rewrite it.** It used to
rewrite, which was a trap: `--build` does not carry class tags over, so after a
rebuild the file was the only record of every earlier correction and the next
round would have replaced all 61 of them with its own. An image already
corrected one way and tagged another is refused rather than stacked.

`--build` recreates the dataset from scratch, so **anything tagged and not yet
applied is lost**. It re-tags rejects from `excluded_manual.txt`, and it tags
every sample with the split it lands in:

| tag | meaning |
|---|---|
| `in_train` / `in_val` | reaches the model |
| `heldout` | reaches the score |
| `dropped_manual` | you rejected it |
| `dropped_duplicate` | the clustering pass did |
| `dropped_capped` | lost its place to a `class_caps` ceiling |

Reviewing anything in the last three changes nothing. That is roughly half the
library, so filter before you start.

### Reviewing a held-out plan

The loop that built the 797-image set, and the one to repeat for `fruit` and
`food_waste` if they are kept:

```bash
python ai/scripts/06_carve_heldout.py --dry-run --json plan.json   # writes nothing
#   build a FiftyOne view of plan.json minus what was reviewed already,
#   tag `reject` (and class tags) in the app
python ai/scripts/review.py --apply
python ai/scripts/review.py --relabel
python ai/scripts/06_carve_heldout.py --dry-run --json plan2.json  # only replacements are new
```

The scripts that built the per-class views are in the session scratchpad rather
than the repo: they are 30 lines of `ds.match(F("filepath").is_in(...))` and a
`save_view`, and writing them again is cheaper than maintaining them. What
matters is kept: the plan files are at
`~/ecosort-data/heldout-review/round*.json` and `final*.json`, with
`seen_heldout.json` holding everything reviewed to the held-out standard, so a
later round does not re-show images that were already looked at.

Two things about that state file. The Open Images `food_can` pass judged class
only, not label completeness, so its images are deliberately NOT in
`seen_heldout.json` — if one is drawn into a future plan it gets a proper
held-out review. And if these files are lost, the rejections survive in
`excluded_manual.txt`; only the "already looked at" bookkeeping goes, which
costs review time and nothing else.

⚠️ **FiftyOne tag edits can replace rather than append.** One round wiped
`roboflow` and `new_candidate` off 170 samples. Apply in batches, and note that
`roboflow_review.py --export-novelty` selects by *path* rather than by tag for
exactly this reason.

---

## How the Roboflow source works

It is the only source that does not go through FiftyOne, and the only one that
filters before importing. Both are forced.

### Three files carry the human judgement

| file | keyed on | what it decides |
|---|---|---|
| `roboflow_novelty.txt` | zoo hash | which images carry anything new |
| `roboflow_verdicts.txt` | zoo hash | what `can` / `plastic_box` mean per image |
| `label_map.yaml` roboflow block | class name | the other 13 source classes |

`roboflow_plastic` goes through the same code with a novelty file of its own
(`roboflow_plastic_novelty.txt`, from `probe_source.py`) and no verdict file —
its three mapped classes are unambiguous by name.

### Why it filters on novelty rather than trusting the dedupe pass

Importing whole and letting `review.py` sort it out is what every other fetcher
does. It was tried and measured:

```
9,036 images reached raw/, 7,748 of them already known to be redundant
the near-duplicate pass at threshold 0.2 then let 399 of them through
```

Byte-identical copies it caught completely. **Augmented copies it caught at
90.4%** — augmentation moves an image further from its original in embedding
space than the threshold reaches. With the novelty filter, `raw/roboflow` went
from 9,036 images and 1.5 GB to **1,288 and 127 MB**, and the
`drinking_waste`/`roboflow` duplicate pairs went from 3,667 to **0** — not
caught, never arrived.

This is specific to this source. The other four are mostly novel and the central
dedupe is right for them.

### Two shapes the export actually has

- **6.3% of its 20,262 annotation lines are segmentation polygons**, not
  5-column boxes, mixed into the same files. The fetcher reduces a polygon to
  its axis-aligned bounding box.
- `data.yaml`'s class order is compared against a hardcoded list on every run
  and raises on any change. Every label id indexes that list.

### It has its own area bounds

`min_box_area: 0.000625` (one 8px stride cell at imgsz 320) and
`max_box_area: 0.98`. The global 0.005 was removing 49 of 106
`plastic_bottle_cap` boxes, because that class's median area is 0.00556 — and
an area bound drops the box while keeping the image, which is exactly the
"unlabelled object teaches background" failure the small classes exist to
prevent. Kept images left holding an unlabelled object: **194 → 26**.

⚠ That is history, not justification: 0.7.0 deleted `plastic_bottle_cap`. The
override is still in place and now admits 10 boxes across all surviving
classes, 0.6% of the source. See Open question 4 before changing it.

---

## Rebuilding

Do **not** start with `make data` — that re-runs every other fetcher and
invalidates the coverage stamp for nothing. Only re-fetch a source whose mapping
actually changed.

```bash
python ai/scripts/05_fetch_roboflow.py --dry-run   # full funnel, ~45s, writes nothing
python ai/scripts/05_fetch_roboflow.py             # ~1m50s; --source roboflow_plastic for the other

python ai/scripts/review.py --build                # ~1m
python ai/scripts/review.py --near-duplicates      # ~7m, GPU; the carve refuses without it

python ai/scripts/06_carve_heldout.py --dry-run --json plan.json   # review it first
python ai/scripts/06_carve_heldout.py
python ai/scripts/07_merge_split.py                # NOT `make data`

make train                                         # ~30m, early stop around 96 epochs
make export WEIGHTS=~/ecosort-runs/<run>/weights/best.pt VERSION=0.1.0
python ai/scripts/09_eval_heldout.py <weights> --write-card 0.1.0
make check
```

`--skip-class` is not needed any more: nothing is left unmeasured on purpose.

**Read the export's `nms_required` line anyway.** The probe now defaults to the
busiest held-out image rather than the first in sort order, which is what made
it land twice on a frame the model finds nothing in and ship the field
unmeasured. If it still prints `NOT MEASURED`, the set has no busy frames left;
point it at one from `raw/` and re-run the eval afterwards, because the export
rewrites the card and clears its metrics:

```bash
CUDA_VISIBLE_DEVICES= ~/ecosort-venv-export/bin/python ai/scripts/10_export_litert.py   <weights> --version 0.1.0 --probe-image <a frame with plenty in it>
```

`make carve` moves the previous held-out set to `test.bak` and refuses if one is
already there. `~/ecosort-data/test.bak` currently holds the 886-image set from
2026-09-21; archive it as `test.bak.<date>` rather than deleting if another
carve is coming. The held-out images themselves are all in `raw/` and the
manifest is in git, so a set can be rebuilt from those two — but only while
`raw/` still holds the same bytes.

If `classes.yaml` changed, `assert_test_set_current` will refuse the merge until
the held-out labels match the new list. Re-carve, or migrate and re-stamp.

### Android

```bash
JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:\nonexistent" \
  ./android/gradlew.bat -p android --offline testDebugUnitTest lintDebug assembleDebug
```

Windows only — WSL cannot execute `.exe` here. `build.gradle.kts` stages
`models/0.1.0/` into assets at build time. `testDebugUnitTest` reads
`models/0.1.0/labels.txt` **directly** rather than the staged asset, so it can
be green while the staged assets are stale; `assembleDebug` re-stages them.

**The class cut changes `labels.txt`**, so the Android side has to be rebuilt
and re-tested with it — and `WasteCategory` needs a mapping entry removed for
every class that goes.

---

## Open questions, in the order they matter

### 1. `class_caps` — moot since 2026-09-26

`class_caps` is empty: organic, the only thing it ever capped, is set aside.
The history below stays for the next source generous enough to need a cap,
and for its noise measurement, which is still the most reusable number here.


**Update 2026-09-23.** Two things have changed since this was written.

The shuffle described at the end of this section is fixed (`f07430c`), and
fixing it re-drew fruit and food_waste: 0.453 → 0.513 and 0.428 → 0.473 on a
same-sized different sample. That jump is the measured size of single-run noise
on these two classes, and it is the most reusable number in this file: **a
ceiling experiment has to beat about 0.06 to mean anything**, which one run per
arm cannot show.

And the two capped classes are exactly the two the 2026-09-23 carve skipped, so
**there is currently no way to measure a caps change at all**. This question is
blocked behind the fruit/food_waste decision in Open question 7.

The numbers below are from the model of 2026-09-21; the reasoning still holds.

The original note, kept for the reasoning:

`fruit` and `food_waste` are the two worst classes at 0.453 and 0.428, and both
are the only capped ones. 1500 was chosen to put them level with
`plastic_bottle`, `glass_bottle` and `plastic_bag` — which were 1135, 1082 and
1088 at the time and are smaller now. So the two weakest classes are also the
two being held at roughly twice the size of the classes they were meant to
match, and they are eating capacity at that size.

The merge reports what it cut: `food_waste` 4235 → 1500, `fruit` 8314 → 1500.

It wanted lowering to about 800 before the cut, and the cut moved the
arithmetic again. It was deliberately not touched during the cut so that the
before/after in "What the cut actually bought" stayed clean. **That reason has
now expired.** One config line, one merge, one retrain — about 30 minutes for a
clean A/B on the two worst classes.

**Fix the shuffle before running that A/B, or any other.** `apply_class_caps`
shuffles `range(len(unique))` — list positions, not images. Change anything
else about the candidate list, even in an unrelated class, and the same seed
now picks a *different* set of fruit and food_waste images to drop. Their box
counts still land on 1500, so nothing looks wrong, but the training set behind
those two classes has quietly changed. Found on 2026-09-22: excluding cardboard
scenes moved train+val by 50 more images than the exclusion itself accounted
for. It confounds every experiment until the order is keyed on the image hash
instead of the list index.

### 2. `cardboard_box` — diagnosed, and the untried fix is a review pass

It reads **0.824** on the 2026-09-23 set, up from 0.534, and almost none of
that is the model: the new set excludes images holding four or more boxes of a
class, which is exactly where this class fails. The recall table below is the
measurement that matters and it has not been re-run.

Six things have now been tried and none moved it: 122 material-named Roboflow
boxes, a hand review rejecting 482 boxes as product photography, a recarve
(0.643 → 0.548), the 0.7.0 cut (→ 0.576, noise), excluding crowded scenes from
training (worse, reverted), and `roboflow_plastic` (−0.041, noise, and it holds
no cardboard).

**What it actually is, measured on the held-out set with the shipped model:**

| cardboard boxes in the image | recall |
|---|---|
| 1 | **83%** |
| 2–3 | 55% |
| 4–9 | 28% |
| 10+ | 28% |

The model is already good at the case the app has — one item held up to a
phone. The score is dragged down by Open Images scenes of warehouses,
moving-house rooms and shelving. 125 of 250 held-out cardboard boxes were
missed, and 83 of those misses sit in images holding four or more.

Looked at by eye, image by image, the other two suspected causes are both real
and both smaller:

- **Missing labels.** Of the 24 highest-confidence cardboard predictions that
  matched no ground truth, about 8 were genuine unlabelled boxes — typically a
  shelf of boxes behind a labelled foreground object, which Open Images left
  unannotated. The hypothesis the user started from; true, but it explains a
  slice of the false positives and none of the 50% recall.
- **Wrong labels.** A plywood film-promo crate, a wooden instrument case, one
  box drawn on a man's jumper — all ground truth `cardboard_box`. And the model
  has learned the same lesson: it fires on box-SHAPED things, a toaster, a
  nightstand, a window frame. That is 0002's shape-vs-material problem, still
  visible in the predictions.

**Ruled out: dropping the crowded scenes.** Tried as `crowd_limits:
cardboard_box: 4` and reverted the same day — the full record, with numbers,
is in `label_map.yaml` beside the now-empty setting. On identical held-out
images, cardboard went 0.686 → 0.638. The crowds are messy, but they are still
where most of the cardboard examples are.

**The definition is now settled, by the user:** `cardboard_box` is a
**material**, not a shape. Shipping boxes, pizza boxes, printed product
boxes, flat cardboard and gift boxes are all in; wood, plastic and metal are
out however box-shaped. Not narrowed, because narrowing would thin the class
and the bin only cares about material anyway. Record this in `classes.yaml`
the next time that file changes.

What that leaves, in order of cost:

1. **Remove the wrong labels.** Few, cheap, and they are actively teaching
   "box-shaped = cardboard". Needs a mechanism that does not exist yet:
   `relabel.txt` can change a box's class but cannot delete one box and keep
   the image. Build it keyed on the raw hash, like `relabel.txt`.
2. **Add the clearly missing labels** in non-crowded images, model-proposed
   and confirmed by hand in FiftyOne. Same mechanism, adding instead of
   removing. Held-out first — 112 images, and it sets every score.
3. **Review every Open Images `cardboard_box` image in one pass**, about
   1,600 of them, rejecting the wood and the box-shaped non-cardboard as it
   goes. This is the shape the `food_can` round took and it is now the
   recommended route: it fixes the training set rather than the held-out
   sample, and the held-out review stops turning up the same wooden crates
   round after round. "Next up" item 3.
4. **Narrow Open Images `Box`** in the mapping itself, 0002's standing
   recommendation. Larger, and it costs volume; do it only if 3 shows the
   class is unsalvageable by rejection alone.

The side finding from the same audit — a row of energy-drink cans as ground
truth `food_can` — turned out to be the bigger problem of the two and is now
closed: 615 drink cans corrected, see "The held-out rebuild".

### 3. What TACO still has, now that two of the four are moot

`label_map.yaml`'s "deliberately NOT mapped" block held four entries worth
revisiting. The 0.7.0 cut killed the two big ones — 209 bottle caps and 157
straws fed classes that no longer exist. What is left is smaller and still
real:

| class | training boxes | unmapped in TACO |
|---|---|---|
| `snack_bag` | 248 | 39 |
| `plastic_food_container` | 308 | 57 |

Both are taxonomy calls, and both are recorded in the block: whether TACO's
`Crisp packet` is the printed multi-layer film `snack_bag` is defined on, and
whether its tubs are the rigid PP/PET boxes `plastic_food_container` means
rather than foam.

Worth noting what these two classes are: 0.965 and 0.717 on 33 and 46 held-out
instances. They are the two thinnest measurements in the model, so feeding them
buys confidence in the number as much as accuracy.

### 4. The roboflow `min_box_area` override outlived its reason

It drops from the global 0.005 to 0.000625 to save "49 of 106
`plastic_bottle_cap` boxes", and that class is gone. On the migrated library it
now admits **10 boxes across all surviving classes, 0.6% of that source** — 7
`plastic_bottle`, 2 `plastic_bag`, 1 `aluminum_can`.

Left in place on purpose. Raising it is a change to what gets imported and only
means anything before a re-fetch of that source, and the sub-pixel argument in
the comment still stands on its own. Decide it the next time roboflow is
fetched, with that number in hand.

### 5. Smaller, still open

- **`snack_bag` vs `plastic_bag`** are split on appearance and construction.
  Whether local recyclers treat them differently is NOT verified, and
  `classes.yaml` says not to write disposal advice on the strength of it. Now
  more pointed: snack_bag is the best class at 0.965 and plastic_bag the
  second worst at 0.487, on a distinction nobody has confirmed matters.
- **147 images whose entire near-duplicate cluster was excluded** by the old
  `excluded.txt`, so the objects left the dataset entirely. The current
  mechanism cannot produce that any more; those 147 were never recovered.
- **`output.format` in the model card is still human-supplied**, and the export
  says so on every run. It is the one handoff field nothing verifies. Walk it
  through with the Android side. `nms_required` was in the same state until
  2026-09-21 and turned out to be correct; that is not evidence about this one.

### 6. On-device

`docs/hardware-requirements.md` names the reference device (POCO F6, Snapdragon
8s Gen 3) and records inference at ~15 FPS against NFR2 — met, with no margin.

**This model now has a latency figure from that device** (2026-10-12): one
`detect()` call takes 36 ms at the median and 43 ms at p99, a little over half
of the 66.7 ms that 15 FPS allows; loading the model and the first call cost
245 ms together. `docs/benchmarks/on-device-latency.md` has the record and how
to repeat it (`InferenceLatencyBenchmark`, an instrumented test run through
`adb shell am instrument`). ADR 0004's 7.32 → 8.38 ms is a desktop CPU through
XNNPACK and is not comparable.

Read it as a clean-room number: one 12-second run, debug build, CPU with four
threads, no camera running beside it. Still open: the preview rate, a
sustained run to expose thermal throttling, a release build, and the GPU
delegate.

The instrumented data tests (DAOs, the scan ledger, every Room migration) also
ran for the first time that day, on the `Pixel_9` emulator. The camera and
anything that needs a signed-in account still have only unit tests behind
them.

### 7. `fruit` and `food_waste` — closed 2026-09-26: set aside

Decided; see "Organic out, battery in". What bore on it is kept below, for the
day organic comes back.

What bears on it:

- They are the **largest** classes in the pool: 1,933 and 1,857 eligible
  images, and `class_caps` throws away four-fifths of their boxes (8,508 → 1500
  and 4,435 → 1500).
- They were the **worst two scores** on the last ruler that measured them,
  0.498 and 0.466, and the two before that as well.
- They are **100% Open Images**, the most single-sourced classes in the set,
  and Open Images labels them sparsely: a bowl with one apple boxed, a market
  stall with one box in it. That is also why they were never reviewed — it is
  the most work per image of any class.
- Cutting them removes **organic waste from the app entirely**. That is a
  product decision, not a model one, and `WasteCategory` on the Android side
  has an ORGANIC family that would go empty.
- Cutting is a 0.7.0-style migration and cheap now: **no held-out image holds
  either class**, so the 797 are untouched and the other nine classes' scores
  stay comparable across the cut. That is the rare case where a class change
  does not reset the ruler.

### 8. Open Images `Tin can` is a trap for the next fetch

`relabel.txt` corrects 615 drink cans that Open Images filed as `Tin can` and
the mapping sent to `food_can`. The corrections are keyed on `raw/` hashes and
the label files are rewritten, so **today's library is correct**.

Re-run `01_fetch_openimages.py` and the same images come back under `Tin can`
again. `relabel.txt` re-corrects the ones already judged, because a re-fetch of
the same bytes hashes the same — but anything new arrives mislabelled, and
nothing raises. Before the next Open Images fetch: review what comes in, or
split the mapping by looking, the way `roboflow_verdicts.txt` handles
Roboflow's `can`. The comment in `label_map.yaml` says this beside the mapping.

### Closed on 2026-09-26

- **`fruit` and `food_waste`** — set aside with `classes.yaml` 0.8.0.
- **`WasteCategoryTest` was red on main** since the 0.7.0 cut left four dead
  labels in the mapping. Fixed with the E_WASTE change.

### Closed on 2026-09-23

- **The held-out set is reviewed** — 797 images, all of them, over eight
  rounds. See "The held-out rebuild".
- **`food_can` was half drink cans** — 615 corrected, in `relabel.txt`.
- **The near-duplicate pass covers `roboflow_plastic`** — 5,426 → 5,807, and
  the carve's coverage check passes again.
- **`class_caps` no longer re-draws itself** — keyed on image hash (`f07430c`).
- **`--relabel` no longer rewrites `relabel.txt` from scratch**, which would
  have dropped 61 earlier corrections the first time it ran after a `--build`.
- **The export probe no longer defaults to a frame the model ignores** — it
  takes the busiest held-out image. Both 2026-09 ships had to fix
  `nms_required` by hand.

### Closed on 2026-09-21

- **`plastic_cup` at 0.075** — the class was cut. The lid experiment
  `label_map.yaml` called for ("if it still does not learn after the retrain,
  the lids are the first thing to pull") was never run, and the note is kept in
  that file for anyone reviving a cup class.
- **"53 held-out rejections never took effect"** — this was in the previous
  handover and **was not true**. Checked against `HEAD~1`: the 934-hash manifest
  had zero overlap with either exclusion list. The 2026-08-27 re-carve had
  already absorbed them and the note outlived the problem.
- **`straw` → `PLASTIC` in `WasteCategory` was a guess** — moot, `straw` is
  gone.

---

## Environment notes

- Train venv `~/ecosort-venv`; export venv `~/ecosort-venv-export`. They must
  stay separate — the dependencies conflict.
- Export requires `CUDA_VISIBLE_DEVICES=""`.
- `batch: 128`, `workers: 4`. Do not add `compile`.
- Launch the FiftyOne app with `session.wait(-1)`; plain `wait()` exits when a
  browser tab closes.
- **`paths.py` rejects any data path under `/mnt/`.** Reading small images over
  the 9P mount is an order of magnitude slower than ext4. This is the guard the
  "commit the images" plan has to get past.
- **WSL disk lives on C:.** `df` inside WSL reports the virtual disk's maximum,
  not real space. The store is `ext4.vhdx` and C: had **31.6 GB free** on
  2026-09-26, down from 46 GB three days earlier -- a battery export, two
  baseline runs and a retrain between them. The vhdx only grows — deleting inside
  WSL frees space *within* it and returns nothing to Windows without
  `wsl --shutdown` plus a compact. Delete before writing something large so the
  new data reuses the freed blocks.
- **Held-out backups:** `~/ecosort-data/test.bak` is the 797-image set of
  2026-09-23, moved there by the 2026-09-26 carve, and
  `test.bak.2026-09-21` the 886-image set before it. The current set is
  `~/ecosort-data/test/` and its manifest is in git. A carve refuses while
  `test.bak` exists; rename it to `test.bak.<date>`, do not delete it.
- **`~/ecosort-data/labels.backup-before-0.8.0.tar.gz`** holds every label
  file in `raw/` and `test/` as it was under classes 0.7.0, organic boxes
  included. It is what undoing the 0.8.0 migration starts from.
- `~/ecosort-data/heldout-review/` holds the plan files from the held-out
  review — `round1..6.json`, `final*.json`, `foodcan_oi.json`,
  `battery_round1*.json` and `seen_heldout.json` (1,474 images).
  `~/ecosort-data/foodwaste-review/round1.json` is the frozen list of an
  organic review abandoned when organic was set aside. Not in git, and not regenerable: they record which
  images a person has already looked at. Losing them costs review time, not
  judgements, which live in `excluded_manual.txt`.
- The FiftyOne `ecosort-review` dataset carries saved views and fields left
  over from those rounds (`heldout_plan_*`, `foodcan_oi_review`,
  `drink_can_score`, `box_spread`). All of them disappear on the next
  `review.py --build`, which is fine — the verdicts are applied and committed.
  The dataset itself is persistent and holds 19,393 samples.
- **CLIP is downloaded.** `clip-vit-base32-torch` (~340 MB) sits in the
  FiftyOne model zoo directory from the drink-can sorting experiment. It scored
  AUC 0.69 at telling a drink can from a food tin, which was not good enough to
  bulk-tag with; keep it only if something else wants embeddings.
- **The Roboflow zip was deleted**; the unpacked tree at
  `~/ecosort-data/zoo/roboflow/` (16 GB) is the only copy and must stay. The
  probe dataset's 31,338 filepaths point into it, the verdicts are keyed on its
  bytes, and re-importing with different filters needs it. Re-downloadable from
  Roboflow Universe if lost.
- `~/ecosort-data/zoo/roboflow_plastic/` holds the unpacked plastic export and
  is what `roboflow_plastic_novelty.txt` is keyed on. The `Zone.Identifier`
  files Windows left in it were deleted; if it is ever re-copied from Windows,
  delete them again before probing.
