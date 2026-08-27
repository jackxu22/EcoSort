# 0002 — Shape-labelled sources, and why the fix was the source rather than the mapping

- **Status**: accepted; the `Box` mapping remains open, and as of 2026-08-27
  has outlived two attempts to fix the class without touching it (see below)
- **Date**: 2026-08-21 (recorded after the fact; decided across 0c57393,
  1217a1d and b1e80cb)
- **Affects**: `ai/configs/label_map.yaml`, `make data`, every class that
  describes a container

## Context

EcoSort's classes describe **material**. Open Images and COCO organise theirs by
**shape**. A lookup table cannot bridge that, because the ambiguity is inside a
single source category, not between categories:

- Open Images `Bottle` covers plastic and glass bottles — the two classes the
  app most needs to tell apart. A visual check put it at roughly half glass.
- COCO `cup` mixes ceramic, glass, paper and plastic. Ceramic is not a class we
  have at all.
- Open Images `Box` mixes cardboard cartons with plastic storage bins, gift
  boxes and wooden crates.

At the time this surfaced, **98.4% of the plastic class came from `Bottle`**,
while glass was **100% wine glasses with no bottles at all**. Mapping `Bottle`
to plastic would have trained the model to call glass bottles plastic, and
nothing downstream would have caught it — the ids are valid, the boxes are real,
only the material is wrong.

`label_map.yaml` listed three candidate fixes, all of which kept the source and
adjusted the mapping: (a) sample 200 `Bottle` images, measure the plastic/glass
ratio and accept it if lopsided, (b) feed glass only from `Wine glass`, (c)
re-annotate a `Bottle` subset by hand.

## Decision

**None of the three. Change the source, not the mapping.**

Material-ambiguous classes are fed only from datasets whose own taxonomy is
material-aware, so no guess is needed at map time:

| class family | source | native categories |
|---|---|---|
| plastic / glass bottles | TACO | `Clear plastic bottle`, `Glass bottle` |
| bottles, cans | Drinking Waste (Kaggle) | `PET`, `HDPEM`, `AluCan`, `Glass` |
| glass, metal, paper, card | HF garbage detection | `Glass`, `Metal`, `Paper`, `Cardboard` |

Open Images was then reduced to **`Box` plus the organic categories**
(`Apple`/`Banana`/`Orange`/`Tomato` → `fruit`, `Bread`/`Broccoli`/`Carrot` →
`food_waste`), which are not material-ambiguous — an apple is an apple. TACO has
only 8 `Food waste` annotations, so organic could not have come from there.

**COCO is disabled rather than deleted.** Its map stays in `label_map.yaml` with
`enabled: false` so the reasoning survives; `make data-coco` runs it alone if
anyone re-opens this.

Why the three rejected options were worse: (a) would have been an honest
measurement of a class still half made of the wrong material; (b) would have
built the glass class entirely out of wine glasses, which is not what the app
meets — a glass class containing no bottles is worse than a small one; (c) was
rejected on schedule grounds and became unnecessary once material-aware sources
covered the same classes.

## Outcome

The two classes the ambiguity threatened came out among the best in the model —
`plastic_bottle` **0.948** and `glass_bottle` **0.890** held-out mAP50. None of
the three rejected options could have reached that, and the cost of avoiding
them was adding sources rather than annotating by hand.

*Those two figures are from run `yolo26n_320_c12`, scored against a held-out set
later found to be 59.8% contaminated with near-duplicates of its own training
data — see [0003](0003-near-duplicate-threshold.md) and the header of
`06_carve_heldout.py`. They are kept because they are what the decision was
judged on at the time, not because they are accurate. On a clean set the same
two classes read 0.684 and 0.755 (2026-08-27).*

*The decision itself survives that correction: both classes are still fed only
from material-aware sources, and neither has ever been confused for the other in
the way `Bottle` would have guaranteed. What the contaminated figures cost is
the ability to say how big the win was.*

## Consequence to watch: `Box` is the one shape mapping still in the dataset

`Box: cardboard_box` survives, on the strength of a separate visual check
recorded in `label_map.yaml` ("~5000 in the train split; verified by eye"). It
was brought in specifically to fix a paper class that was then the weakest by a
distance.

It fixed the count and not the score, and has now failed to fix it three times.
As of 2026-08-27 `cardboard_box` has **3786 training boxes, 29% of every
annotation in the training set** — still more than double the next class — and
scores **mAP50 0.548**, below `paper_sheet` at 0.720 on a seventh of the data
and far below `aluminum_can` at 0.811 on 460 boxes.

More data than any other class and a middling score is the signature of label
noise rather than scarcity. Two things have since been tried, and neither was
the mapping:

1. **More data, from a source that names the material.** The Roboflow import
   added 122 boxes of a genuine `cardboard_box` class. Against Open Images'
   3,917 it could not move anything.
2. **The visual check this section used to ask for.** It was done on
   2026-08-27: a reviewer went through the `Box` images in the FiftyOne app and
   rejected 482 boxes as product photography — phone boxes, ring boxes, retail
   packaging on white backgrounds — rather than discarded cardboard. The class
   did not improve.

And one sharper test arrived by accident. The held-out set recarved that day is
**92% Open Images for this class, against 5% the round before**, so training and
evaluation finally measured the same kind of image — and the score went *down*,
0.643 to 0.548. Failing on its own distribution is much harder to explain away
than failing on someone else's.

**So: narrow or drop `Box`, rather than adding to the class or filtering it by
hand.** Both of those have been tried. A class fed 92% by a shape-labelled
mapping is the remaining explanation.

