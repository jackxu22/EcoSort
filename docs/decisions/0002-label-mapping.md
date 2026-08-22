# 0002 — Shape-labelled sources, and why the fix was the source rather than the mapping

- **Status**: accepted; the `Box` mapping remains open (see below)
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

The two classes the ambiguity threatened are now among the best in the model —
`plastic_bottle` **0.948** and `glass_bottle` **0.890** held-out mAP50. None of
the three rejected options could have reached that, and the cost of avoiding
them was adding sources rather than annotating by hand.

*Figures on this page are from run `yolo26n_320_c12` scored with the head
adopted in [0004](0004-inference-head.md). Later runs move them by a point or
two without changing anything argued here; `README.md` carries the current
numbers.*

## Consequence to watch: `Box` is the one shape mapping still in the dataset

`Box: cardboard_box` survives, on the strength of a separate visual check
recorded in `label_map.yaml` ("~5000 in the train split; verified by eye"). It
was brought in specifically to fix a paper class that was then the weakest by a
distance.

It fixed the count and not the score. `cardboard_box` has **3952 training boxes,
41% of every annotation in the training set**, and scores **mAP50 0.590** —
below `paper_sheet` at 0.817 on a tenth of the data, and far below
`aluminum_can`, which reaches 0.946 on 326 boxes.

More data than any other class and a middling score is the signature of label
noise rather than scarcity. **If `cardboard_box` is worked on, test the `Box`
mapping before the sample count.** A cheap check: review a `Box` sample in the
FiftyOne app (`07_review.py --build --launch`) and count how many are wooden
crates or plastic bins rather than cardboard.

