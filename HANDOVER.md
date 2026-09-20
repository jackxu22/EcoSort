# EcoSort handover — 2026-09-21

The class list is 15 and about to be cut. The supervisor has confirmed the
direction: **keep only the common classes, drop the rest.** That decision is
the next round, and it gates everything else in this document — including a
second decision, whether the processed images get committed to this repo.

**Start at "Next up: cutting the class list."** The section after it,
"Under consideration: committing the processed images," has measurements that
were taken on 2026-09-21 and a constraint that is easy to miss.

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

### The AI side has not been touched at all

`ai/`, `models/` and `docs/` are byte-identical to 2026-08-27. The "adding
data" round the previous handover pointed at **never started**. `plastic_cup`
is still 0.075 and the small classes are still small.

---

## Where things stand

```
make check            102 passed + `--verify-all ok 0.1.0`   (as of 2026-08-27)
android               testDebugUnitTest 194 passed            (re-run 2026-09-21)
held-out mAP50        0.614 over the 12 measurable classes
```

| config | version |
|---|---|
| `ai/configs/classes.yaml` | 0.6.0 — 15 classes |
| `ai/configs/label_map.yaml` | 0.8.0 — 5 sources, one per-source filter override |
| `models/0.1.0/` | 15 classes, overwritten in place |

Dataset: 18,160 images in `raw/` across five sources, 5,426 dropped as
near-duplicates, 641 rejected by hand, 934 held out, **train 7,026 / val 767**.

**Versioning is suspended.** `models/0.1.0` is overwritten on every retrain
while the class list moves, so the version string does not distinguish builds.
Fine while nothing is released and every build stages the model fresh; start
versioning again the moment an APK goes to anyone.

---

## Next up: cutting the class list

The supervisor has confirmed cutting to the common classes. The call on *which*
ones is the user's; this section is the arithmetic it should be made on.

Sorted by training boxes, smallest first — the bottom of this table is what a
cut is for:

| class | train boxes | held-out | mAP50 | measurable? |
|---|---|---|---|---|
| `plastic_bottle_cap` | **25** | 7 | 0.145 | no |
| `straw` | **29** | 5 | 0.102 | no |
| `plastic_cutlery` | **50** | 10 | 0.699 | no |
| `snack_bag` | 170 | 33 | 0.965 | yes |
| `plastic_cup` | 201 | 38 | **0.075** | yes |
| `plastic_food_container` | 240 | 46 | 0.790 | yes |
| `aluminum_can` | 460 | 98 | 0.811 | yes |
| `paper_sheet` | 518 | 102 | 0.720 | yes |
| `plastic_bag` | 732 | 153 | 0.401 | yes |
| `plastic_bottle` | 823 | 160 | 0.684 | yes |
| `glass_bottle` | 946 | 194 | 0.755 | yes |
| `food_waste` | 1363 | 251 | 0.470 | yes |
| `fruit` | 1412 | 257 | 0.504 | yes |
| `food_can` | 2246 | 260 | 0.643 | yes |
| `cardboard_box` | 3786 | 251 | 0.548 | yes |

"Measurable" means ≥30 held-out instances. The three unmeasurable classes are
the obvious cut. `plastic_cup` is the interesting one: it has enough data to be
measured and still scores 0.075, so it is a *quality* problem, not a volume one
— see Open question 1, which names a one-hour experiment that has never been
run. Cutting it and running that experiment are both defensible; doing neither
is not.

### The cut cancels the TACO work, so decide it first

The previous handover's headline recommendation was to map TACO's 209
unmapped bottle caps and 157 straws, because that would multiply
`plastic_bottle_cap` by eight and `straw` by five for the cost of one edit.

**Those are two of the three classes most likely to be cut.** If they go, that
work evaporates. Do not touch `label_map.yaml`'s SUPERSEDED blocks until the
cut is decided — it is the same trap as mapping Roboflow's classes before
measuring that 86% of them were redundant.

### Deleting from the middle is the expensive direction

Appending a class touches nothing. **Removing one shifts every id after it, and
every label file in `raw/` and in the held-out tree has to be renumbered** —
18,160 label files plus 934. It has been done once (0.6.0, 18 → 15) and the
migration verified that every kept class held the same box count before and
after, so the procedure exists. Budget a day's care, not an edit.

`assert_test_set_current` will refuse the merge until the held-out labels match
the new list, so this cannot be half-done silently.

### Broadening and cutting are not in conflict

The user is still weighing whether to add a new source to widen coverage. That
does not fight the cut: **the cut decides which classes exist, a new source
decides how much data they get.** Both serve the same goal, which is making the
survivors learnable.

If a new source is wanted, the rules in "Adding data" below still hold
unchanged — in particular, cluster it against the library *before* spending any
effort on its class list.

---

## Under consideration: committing the processed images

The user wants the already-fetched, already-remapped images to live in this
repo, so the dataset stops depending on fetchers that can rot. That is a real
risk — TACO pulls its images from Flickr URLs, Kaggle needs OAuth, and the
Roboflow set is a manual download — but the measurements below decide the shape
of it, and one of them is a hard blocker.

### What there actually is

Measured 2026-09-21, apparent size:

| tree | size | files | regenerable? |
|---|---|---|---|
| `raw/` | **5.34 GB** | 18,160 images + 18,160 labels | only by re-fetching |
| `dataset/` | 1.95 GB | ~7,800 pairs | **yes**, from `raw/` in about a minute |
| `test/` (held out) | **293 MB** | 934 | **no — nothing regenerates this** |
| `zoo/` | 26 GB | download cache | irrelevant, never commit |

`raw/` by source: `openimages` 2.6 GB, `taco` 1.6 GB, `drinking_waste` 775 MB,
`roboflow` 127 MB, `hf_garbage` 120 MB.

`raw/` occupies 3.3 GB on disk rather than 5.34 GB because `openimages` uses
hardlinks. Git is content-addressed, so it would also store roughly 3.3 GB of
unique blobs — but it checks out all 5.34 GB, because git does not write
hardlinks. **A clone would cost about 8.6 GB.**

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

### The ordering that matters more than any of the above

**Git history is permanent. Cut the classes first, then archive.**

Commit the images now and cut afterwards, and every image belonging to a
deleted class stays in the history forever, reachable by every clone, and the
only way out is a history rewrite across four people's checkouts.

This is the third time the same shape of mistake has shown up in this project,
and the previous two are already written down two sections apart: map the
classes before measuring redundancy and most of the mapping is wasted; import
first and dedupe after and 399 redundant images stay. **Git is the strongest
version of "you cannot clean it up afterwards" in the whole pipeline.**

### What is worth doing regardless

**Commit `test/` — 293 MB, 934 images.** It is the one artifact no script and
no config can regenerate; the rest of the tree can be rebuilt from `raw/` and
`raw/` can be re-fetched. It fits under every limit named above without LFS,
and losing it would mean every score in this document becomes incomparable.

For the rest, **GitHub Releases assets** fit better than git tracking: 2 GB per
file, free, versioned by tag, and they do not enter anyone's clone. Tar each
source separately (`openimages` needs splitting at 2.6 GB) and attach them to a
tag once the class list has stopped moving.

Licensing is worth one look before anything is published: TACO's annotations
are MIT but its images are Flickr-hosted under assorted licences, and Open
Images carries its own terms. **This repo is private, which makes it a
non-issue today** and a real one the moment it is not.

---

## The fetch / processing split already exists

The user asked to separate fetching from image processing. It is already
separated, and the seam is `raw/`:

```
ai/scripts/0N_fetch_*.py     52-72 lines: parse args, resolve paths, call the source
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

`review.py` and `roboflow_review.py` carry no number on purpose: they are not
pipeline steps. Adding a step means renumbering again, not a letter suffix.

The bracketed prefixes scripts print (`[09]`, `[03]`, …) are a fossil of an
older numbering and mostly do not match their own file. Nothing depends on them.

### 2. Three hash spaces, and mixing them fails silently

```
zoo/ hashes  ->  roboflow_verdicts.txt, roboflow_novelty.txt
                 read BEFORE the fetcher touches the image
raw/ hashes  ->  relabel.txt, excluded_*.txt, test_manifest.txt, coverage stamps
                 computed AFTER the import, on what the merge reads
```

The Roboflow fetcher resizes on the way in, which changes the bytes. Look a
resized image up in a zoo-keyed file and every lookup misses without raising.

All four of those files need an explicit negation in `.gitignore` — `ai/data/*`
is excluded wholesale. Forgetting one costs everyone except the person who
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

`models/0.1.0/`, from `~/ecosort-runs/yolo26n_320-3`. 85 epochs, early stopped
on patience 30, 22 minutes on the RTX 5060.

**mAP50 0.614** (mAP50-95 0.470) over the 12 classes with ≥30 held-out
instances. Averaging the other three in gives 0.554 — **do not quote that**.

| class | mAP50 | precision | recall | train | held-out |
|---|---|---|---|---|---|
| `snack_bag` | **0.965** | 0.960 | 0.970 | 170 | 33 |
| `aluminum_can` | 0.811 | 0.802 | 0.735 | 460 | 98 |
| `plastic_food_container` | 0.790 | 0.646 | 0.761 | 240 | 46 |
| `glass_bottle` | 0.755 | 0.852 | 0.675 | 946 | 194 |
| `paper_sheet` | 0.720 | 0.763 | 0.632 | 518 | 102 |
| `plastic_bottle` | 0.684 | 0.758 | 0.588 | 823 | 160 |
| `food_can` | 0.643 | 0.644 | 0.692 | 2246 | 260 |
| `cardboard_box` | 0.548 | 0.609 | 0.550 | 3786 | 251 |
| `fruit` | 0.504 | 0.524 | 0.482 | 1412 | 257 |
| `food_waste` | 0.470 | 0.511 | 0.494 | 1363 | 251 |
| `plastic_bag` | 0.401 | 0.555 | 0.416 | 732 | 153 |
| **`plastic_cup`** | **0.075** | 0.314 | **0.053** | 201 | 38 |
| *`plastic_cutlery`* | *0.699* | *1.000* | *0.484* | 50 | 10 |
| *`plastic_bottle_cap`* | *0.145* | *0.631* | *0.143* | 25 | 7 |
| *`straw`* | *0.102* | *1.000* | *0.000* | 29 | 5 |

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
zoo/roboflow against raw/"). Check it still exists before planning around it,
and write the build down if it is going to be used again.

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
| `roboflow` | manual download, read files directly, **no FiftyOne** | the set is too big to hold in a FiftyOne dataset at full size |

The first four all end the same way: build a FiftyOne dataset, filter it with
views, `export(dataset_type=fo.types.YOLOv5Dataset)`. Copy `drinking_waste.py`
for a YOLO-format download and `hf_garbage.py` for anything else.

`roboflow.py` is the exception and only worth copying if the same constraint
applies: 16.5 GB unpacked with a 108 MP image in it, which would not fit through
a FiftyOne export at full size on a 24 GB WSL instance. It resizes on the way
in, which is why it also has to read its verdict files on the *source* bytes.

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

1. Probe and cluster the candidate. Count what is actually new.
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
  is excluded wholesale and there are four negations already.
- **Which hash space.** Read the file before the fetcher touches the image and
  it is a zoo hash; read it after and it is a raw hash. Mixing them misses every
  lookup without raising.
- **`class_caps` is due a change anyway.** 1500 was set to match classes that
  are now 823, 946 and 732. Any new data changes that arithmetic again, and so
  does the class cut.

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

---

## Rebuilding

Do **not** start with `make data` — that re-runs all four other fetchers and
invalidates the coverage stamp for nothing. Only re-fetch a source whose mapping
actually changed.

```bash
python ai/scripts/05_fetch_roboflow.py --dry-run   # full funnel, ~45s, writes nothing
python ai/scripts/05_fetch_roboflow.py             # ~1m50s

python ai/scripts/review.py --build                # ~1m
python ai/scripts/review.py --near-duplicates      # ~7m, GPU

make carve                                         # refuses if test.bak exists
python ai/scripts/07_merge_split.py                # NOT `make data`

make train                                         # ~25m
make export WEIGHTS=~/ecosort-runs/<run>/weights/best.pt VERSION=0.1.0
python ai/scripts/09_eval_heldout.py <weights> --write-card 0.1.0
make check
```

`make carve` moves the previous held-out set to `test.bak` and refuses if one is
already there. Archive it as `test.bak.<date>` rather than deleting — the
held-out set is the one artifact no script and config can regenerate.

If `classes.yaml` changed, `assert_test_set_current` will refuse the merge until
the held-out labels match the new list. Re-carve, or migrate and re-stamp.
**The class cut will trigger this.**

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

### 1. `plastic_cup` at 0.075 — the lid decision is overdue, or the class goes

Precision 0.314, recall 0.053. The worst measurable class on both axes, and it
went **down** from 0.202 on the round that cleaned its data and corrected 50
mislabelled boxes out of it.

`label_map.yaml` records the condition in place: 67 of its 289 source boxes are
cup lids, and measurement says only 30% of those lids sit inside a cup box —
54% overlap one by under a tenth, and 23 of 60 lid images hold no cup at all.
"If it still does not learn after the retrain, the lids are the first thing to
pull, not the last." It has now failed to learn twice.

**Drop `plastic_cup_lid` from the roboflow map, re-import, re-run the dedupe
pass, retrain.** About an hour, and a clean A/B. The class cut makes this a
fork rather than a task: either run the experiment or cut the class, but it
should not survive untouched a third time.

### 2. `cardboard_box` — the mapping is the remaining explanation

0.548 on 3,786 training boxes, 29% of the whole set. Three things have been
tried and none moved it:

- 122 boxes of material-named cardboard from Roboflow
- a hand review that rejected 482 boxes as product photography
- the recarve that finally made its held-out set the same kind of image as its
  training set — which sent the score **down**, 0.643 to 0.548

Failing on its own distribution is the hardest of those to explain away. 92% of
its training data is Open Images `Box`, and
[0002](docs/decisions/0002-label-mapping.md) now says to narrow or drop it.
It is also the largest class in the set, so a cut that reaches it changes the
`class_caps` arithmetic for everything else.

### 3. TACO's unmapped data — on hold until the cut is decided

`label_map.yaml`'s "deliberately NOT mapped" block has four refusals marked
SUPERSEDED, describing classes that now exist:

| class | training boxes | unmapped in TACO |
|---|---|---|
| `plastic_bottle_cap` | 25 | **209** |
| `straw` | 29 | **157** |
| `snack_bag` | 170 | 39 |
| `plastic_food_container` | 240 | 57 |

The first two would multiply their class by eight and by five — and are the two
classes most likely to be cut. **Do not act on this until the cut is decided.**

If they survive, the two things to check first are recorded in the block:
whether TACO's caps survive `min_box_area` (that block asserts most will not,
and it has never been measured), and whether TACO's `Plastic straw` is the same
object as Roboflow's `straw`.

### 4. The `class_caps` ceiling has drifted, and the cut moves it again

1500 was chosen to put `fruit` and `food_waste` level with `plastic_bottle`,
`glass_bottle` and `plastic_bag`. Those are 823, 946 and 732 now, so the capped
classes sit at roughly twice what they were meant to match. It wanted lowering
to about 800 already; recompute it after the cut rather than before.

### 5. Smaller, still open

- **53 held-out rejections never took effect.** They were made after the carve.
  The next recarve absorbs them; the merge warns until then.
- **`straw` → `PLASTIC` in `WasteCategory` is a guess.** The class name states
  no material and paper straws are common in the target market. Moot if `straw`
  is cut.
- **`snack_bag` vs `plastic_bag`** are split on appearance and construction.
  Whether local recyclers treat them differently is NOT verified, and
  `classes.yaml` says not to write disposal advice on it.
- **147 images whose entire near-duplicate cluster was excluded** by the old
  `excluded.txt`, so the objects left the dataset entirely. The current
  mechanism cannot produce that any more; those 147 were never recovered.

### 6. On-device

`docs/hardware-requirements.md` names the reference device (POCO F6, Snapdragon
8s Gen 3) and records inference at ~15 FPS against NFR2 — met, with no margin.
Still open there: the preview rate, a sustained run to expose thermal
throttling, and a latency figure for *this* model. ADR 0004's 7.32 → 8.38 ms is
a desktop CPU through XNNPACK.

`connectedDebugAndroidTest` has never run. It is the cheapest route to a real
number, since it already loads the shipped model, and with three weeks left it
is the one thing that could still surprise the final demo.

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
  not real space. The store is `ext4.vhdx` (~83 GB) and C: had 58 GB free. The
  vhdx only grows — deleting inside WSL frees space *within* it and returns
  nothing to Windows without `wsl --shutdown` plus a compact. Delete before
  writing something large so the new data reuses the freed blocks.
- Held-out backups: `test.bak` (1,031 images), `test.bak.2026-08-26` (908),
  `test.bak.2026-08-23` (1,062), `test.bak.2026-08-22` (1,194).
- **The Roboflow zip was deleted**; the unpacked tree at
  `~/ecosort-data/zoo/roboflow/` (16 GB) is the only copy and must stay. The
  probe dataset's 31,338 filepaths point into it, the verdicts are keyed on its
  bytes, and re-importing with different filters needs it. Re-downloadable from
  Roboflow Universe if lost.
