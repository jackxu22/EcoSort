# EcoSort handover — 2026-09-22

**2026-09-22: a sixth source, `roboflow_plastic`, is in, and the model was
re-shipped with it — on a tie, not a win.** Added to thicken `plastic_bottle`
and `plastic_bag`; a clean A/B showed it did not move either on the held-out
set, and lifted `plastic_food_container` +0.109. The held-out set holds none of
that source's kind of image, so the question it was added for is still
unanswered. Read "The plastic round" before adding anything else, and do the
first item of "Next up" before the next training run.

**The class cut is done.** 15 classes became 11: plastic_cup,
plastic_bottle_cap, plastic_cutlery and straw are gone, the whole library was
renumbered, the model is retrained and re-shipped, and `make check` is green.
Supervisor-confirmed direction, keep the common classes and drop the rest.

**Read "What the cut actually bought" before quoting any score.** The headline
went 0.614 → 0.667 and almost all of that is arithmetic, not learning.

**2026-09-22: `cardboard_box` was diagnosed, and one fix ruled out.** It is not
mainly missing labels. The model already finds 83% of cardboard in images
holding one box — the app's actual use — and collapses to 28% in warehouse and
moving-house scenes. Dropping those scenes was tried and made cardboard *worse*
(0.686 → 0.638 on identical images), so it was reverted the same day. Open
question 2 has the full account and what is left to try.

What is still open is the second decision: **whether the processed images get
committed to this repo, and in what shape.** The user intends to keep adding
public sources, and some of what is already here cannot be re-fetched. See
"Archiving the data" — the measurements there were taken on 2026-09-21 and one
of the constraints is easy to miss.

Week 9 of 12. Week 1 was Mon 2026-07-27, so:

- **The MVP demo on Fri 2026-09-04 has passed.** Nothing in this repo records
  how it went. Whoever picks this up should find out before planning around it.
- **W12 = Oct 12–18 is the final deliverable and has never moved.** From today
  that is three weeks.

---

## What changed since the last handover (2026-08-27)

Only one person committed: **Xu Jinghao, 2026-09-11 to 09-13, four commits,
69 files, +8,151 / −159.** All of it Android data layer and gamification,
which is his half of the ownership table.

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

### The AI side had not been touched at all, until this round

Between 2026-08-27 and 2026-09-21, `ai/`, `models/` and `docs/` were
byte-identical. The "adding data" round the previous handover pointed at
**never started** — which turned out not to matter, because the class cut made
its headline recommendation moot. The work in this document's next section is
what happened on 2026-09-21 instead.

---

## Where things stand

```
make check            111 passed + `--verify-all ok 0.1.0`   (2026-09-22)
android               testDebugUnitTest 194 passed            (2026-09-21)
held-out mAP50        0.667 (mAP50-95 0.522) over ALL 11 classes
```

| config | version |
|---|---|
| `ai/configs/classes.yaml` | 0.7.0 — 11 classes |
| `ai/configs/label_map.yaml` | 0.12.0 — 6 sources, one per-source filter override; `crowd_limits` present but empty |
| `models/0.1.0/` | 11 classes, overwritten in place; from `yolo26n_320-7` since 2026-09-22 |

Dataset: 19,393 images in `raw/` across six sources, 5,426 dropped as
near-duplicates, 1,053 rejected by hand, 886 held out, **train 7,786 /
val 871**.

⚠ **The near-duplicate pass has not seen `roboflow_plastic`.**
`excluded_duplicates.txt` is still stamped `covered: 18160`, from before the
import; the 1,233 new images were de-duplicated against the library by
`probe_source.py` at import time and never by the central pass. The merge does
not check the stamp and runs anyway; only `06_carve_heldout.py` refuses. First
item of "Next up".

The 2026-09-22 re-ship changed `ecosort.tflite` and `model_card.json` only.
`labels.txt` is byte-identical, so the Android side needs a rebuild and
nothing else.

**Versioning is suspended.** `models/0.1.0` is overwritten on every retrain
while the class list moves, so the version string does not distinguish builds.
Fine while nothing is released and every build stages the model fresh; start
versioning again the moment an APK goes to anyone.

---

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

1. **Run the near-duplicate pass.** `python ai/scripts/review.py
   --near-duplicates`, ~7 min. The stamp still says 18,160 and the library is
   19,393. `probe_source.py` joined copies of the *same* photograph; copies
   *across* photographs — the same bag reshot on five floors — are this pass's
   job, and it has not run. Expect it to drop some of the 1,101. Nothing can be
   carved until it runs.
2. **A test set shot on the target phone.** A few dozen real items, a few
   frames each, different light, labelled. The only way to answer what the
   plastic round could not, and the only held-out set that measures the app
   rather than five public datasets. It must be carved out of nothing — keep it
   separate from `test/`, and never let a fetcher or the merge see it.
3. **Archive what cannot be re-fetched.** See "Archiving the data" below. The
   first ~385 MB of it is a plain `git add`, with no LFS and no tooling needed.
4. **`class_caps` ceiling.** The shuffle is fixed, so the experiment is clean
   now — but the noise section above says a single run cannot see an effect
   under ~0.06 on fruit or food_waste. Run it with two or three `seed:` values
   per arm (`train_yolo26n.yaml` pins `seed: 0`; pass a copy with
   `08_train.py --config`), or do not bother.
5. **Another source, if one is wanted.** `probe_source.py` first; the rules in
   "Adding data" are unchanged, and `--exclude-source` is how to measure it.

Not on the AI side's plate: the Android work, including the unmerged
`feat/scrum-49-iou-tracker` branch. The teammates own that.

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
`excluded_manual.txt` (1,053), `relabel.txt` (61), `roboflow_verdicts.txt`,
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

Measured 2026-09-21, apparent size:

| tree | apparent size | on-disk cost | files | regenerable? |
|---|---|---|---|---|
| `raw/` | **5.34 GB** | 5.34 GB | 18,160 images + 18,160 labels | only by re-fetching |
| `dataset/` | 1.93 GB | **0** — hard links into `raw/` | 15,207 | **yes**, from `raw/` in about a minute |
| `test/` (held out) | **215 MB** | 215 MB, a real copy | 886 pairs | **no — nothing regenerates this** |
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
`raw/` in the repo puts 18,160 small files on exactly the mount that guard
exists to keep them off. Training reads `dataset/`, not `raw/`, so training
itself survives — but every merge would then read 18,160 files over 9P.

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
| 2 | `test/` held-out | **215 MB** | never | **git, loose files** |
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

### 5. Review before you carve, not after

A rejection made after a carve reaches the training set and nothing else. The
held-out tree is a *copy* the merge never writes to, so a rejected held-out
image stays on disk and the eval keeps scoring it. The merge warns about this
on every run.

The 2026-08-27 carve produced no warning, because the review came first. Do it
in that order and the problem cannot arise.

### 6. Do not subtract the scores

The held-out set has been rebuilt four times since 2026-08-22. Per-class figures
are worse than the overall for this: a carve samples the pool, so when the
pool's composition changes a class is measured on different *kinds* of image.
`cardboard_box`'s held-out set went from 5% Open Images to 92% between the last
two carves.

---

## Current model

`models/0.1.0/`, from `~/ecosort-runs/yolo26n_320-7`, shipped 2026-09-22.
100 epochs, no early stop, 0.50 hours on the RTX 5060. 2,498,594 parameters,
5.3 GFLOPs. Trained with `roboflow_plastic`; see "The plastic round" for why it
replaced `320-4` on a tie.

**mAP50 0.667** (mAP50-95 0.522) over **all 11 classes**, every one of them
above the 30-instance floor.

| class | mAP50 | mAP50-95 | held-out instances |
|---|---|---|---|
| `snack_bag` | **0.965** | 0.865 | 33 |
| `plastic_food_container` | 0.793 | 0.699 | 46 |
| `paper_sheet` | 0.756 | 0.612 | 99 |
| `glass_bottle` | 0.752 | 0.616 | 190 |
| `aluminum_can` | 0.743 | 0.547 | 95 |
| `plastic_bottle` | 0.726 | 0.630 | 155 |
| `food_can` | 0.659 | 0.493 | 260 |
| `cardboard_box` | 0.534 | 0.352 | 250 |
| `fruit` | 0.498 | 0.311 | 257 |
| `food_waste` | 0.466 | 0.321 | 251 |
| **`plastic_bag`** | **0.446** | 0.290 | 148 |

**Do not quote the val number** — the held-out set is the one nothing trains
on, and val now also shares near-copies with train until the near-duplicate
pass runs over `roboflow_plastic`.

`plastic_bag` is now the worst class, despite several hundred more boxes. The
fruit and food_waste gains over the previous model came from the `class_caps`
fix re-drawing which of their images train — a different sample of the same
size, not more or better data. See the noise section of "The plastic round"
before reading a trend into either. `cardboard_box` is
still third worst and still the largest class; Open question 2.

The export probe needed `--probe-image` again (see "Rebuilding"): 19
detections on the 12-can frame, worst same-class IoU 0.167, `nms_required`
false — the graph applies NMS, and the phone must not apply it twice.

---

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

A manual quality pass over all 18,160 images is under way. `review.py` runs it.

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
it should be — or a shorthand in `RELABEL_ALIASES`, currently just
`plastic_container` → `plastic_food_container`. `--relabel` reads the class it
is correcting *off the image* rather than from you, and refuses an image whose
boxes are not all one class rather than guessing.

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

Do **not** start with `make data` — that re-runs all four other fetchers and
invalidates the coverage stamp for nothing. Only re-fetch a source whose mapping
actually changed.

```bash
python ai/scripts/05_fetch_roboflow.py --dry-run   # full funnel, ~45s, writes nothing
python ai/scripts/05_fetch_roboflow.py             # ~1m50s; --source roboflow_plastic for the other

python ai/scripts/review.py --build                # ~1m
python ai/scripts/review.py --near-duplicates      # ~7m, GPU

make carve                                         # refuses if test.bak exists
python ai/scripts/07_merge_split.py                # NOT `make data`

make train                                         # ~30m
make export WEIGHTS=~/ecosort-runs/<run>/weights/best.pt VERSION=0.1.0
python ai/scripts/09_eval_heldout.py <weights> --write-card 0.1.0
make check
```

**Read the export's `nms_required` line.** The probe defaults to the first
held-out image in sort order, which since the 0.7.0 migration is one the model
finds nothing in, and then prints `NOT MEASURED`. Both 2026-09 ships hit it.
Re-run step 10 on a frame with plenty in it, then re-run the eval — the export
rewrites the card and clears its metrics:

```bash
CUDA_VISIBLE_DEVICES= ~/ecosort-venv-export/bin/python ai/scripts/10_export_litert.py \
  <weights> --version 0.1.0 \
  --probe-image ~/ecosort-data/test/images/IMG_1277_Original_jpeg.rf.ZlIweDPXv1rxM3nas3fn.jpg
```

`make carve` moves the previous held-out set to `test.bak` and refuses if one is
already there. Archive it as `test.bak.<date>` rather than deleting — the
held-out set is the one artifact no script and config can regenerate. **As of
2026-09-22 there are no older copies left**, so the first re-carve is the one
that makes a backup matter.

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

### 1. `class_caps` — the order is fixed, the ceiling is not

**Update 2026-09-22.** The shuffle described at the end of this section is
fixed (`f07430c`), and fixing it re-drew fruit and food_waste: 0.453 → 0.513
and 0.428 → 0.473 on a same-sized different sample. So the numbers below are
the old model's, and — more usefully — that jump is the measured size of noise
on these two classes. A ceiling experiment has to beat ~0.06 to mean anything,
which one run per arm cannot show. "Next up" item 4.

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

### 2. `cardboard_box` — diagnosed on 2026-09-22, and one fix already ruled out

0.576 on the full held-out set with `320-4`; the recall table below is that
model's. `320-7`, shipped since, reads 0.534 — −0.041 against its own
baseline, inside the noise band, from a source with no cardboard in it. Five
things have now been tried and none moved it: 122 material-named Roboflow boxes, a hand review rejecting 482
boxes as product photography, a recarve (0.643 → 0.548), the 0.7.0 cut
(→ 0.576, noise) and — new — excluding crowded scenes, which made it worse.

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
3. **Narrow Open Images `Box`**, 0002's standing recommendation. It is 92% of
   the class and the source of the wooden crates. The largest change and the
   one most likely to cost volume; measure before and after on images it does
   not touch.

Side finding, not acted on: in the same audit, a row of energy-drink cans was
ground truth `food_can`. Open Images `Tin can` → `food_can` is probably
sweeping in drink cans, the same shape-labelling problem one class over.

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
Still open there: the preview rate, a sustained run to expose thermal
throttling, and a latency figure for *this* model. ADR 0004's 7.32 → 8.38 ms is
a desktop CPU through XNNPACK.

`connectedDebugAndroidTest` has never run. It is the cheapest route to a real
number, since it already loads the shipped model, and with three weeks left it
is the one thing that could still surprise the final demo. The Android side is
the teammates' now, but the model it would measure is this one.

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
  not real space. The store is `ext4.vhdx` and C: had **35 GB free at 93%
  used** on 2026-09-22, down from 58 GB. The vhdx only grows — deleting inside
  WSL frees space *within* it and returns nothing to Windows without
  `wsl --shutdown` plus a compact. Delete before writing something large so the
  new data reuses the freed blocks.
- **No held-out backups remain.** `test.bak*`, `test.rejected-0.7.0/` and the
  pre-0.7.0 label tarball were deleted on 2026-09-22. `~/ecosort-data/test/` is
  the only copy.
- The FiftyOne `ecosort-review` dataset carries three saved views from the
  plastic round — `roboflow_plastic_containers`, `roboflow_plastic_bottles`,
  `roboflow_plastic_bags` — and a `box_spread` field. Both are gone on the next
  `review.py --build`, which is fine: the verdicts are in `excluded_manual.txt`.
- **The Roboflow zip was deleted**; the unpacked tree at
  `~/ecosort-data/zoo/roboflow/` (16 GB) is the only copy and must stay. The
  probe dataset's 31,338 filepaths point into it, the verdicts are keyed on its
  bytes, and re-importing with different filters needs it. Re-downloadable from
  Roboflow Universe if lost.
- `~/ecosort-data/zoo/roboflow_plastic/` holds the unpacked plastic export and
  is what `roboflow_plastic_novelty.txt` is keyed on. The `Zone.Identifier`
  files Windows left in it were deleted; if it is ever re-copied from Windows,
  delete them again before probing.
