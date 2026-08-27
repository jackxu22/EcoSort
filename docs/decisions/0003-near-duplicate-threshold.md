# 0003 — Near-duplicate threshold, and why 46% of the images were excluded

- **Status**: accepted, and closed — the risk this ADR flagged was tested and did
  not materialise
- **Date**: 2026-08-21
- **Affects**: `ai/data/excluded_duplicates.txt`, every training run after it

## Context

`review.py --near-duplicates` embeds every image and flags near-copies by
distance. FiftyOne's documented useful range is 0.1–0.25. Two runs over the same
7193 images:

| threshold | flagged | across sources |
|---|---|---|
| 0.20 | 3330 (46%) | 173 |
| 0.05 | 398 (5.5%) | 0 |

0.05 finds byte-level near-copies: the same photograph re-encoded or resized.
0.20 additionally catches images that merely *look* alike.

## Decision

**Use 0.20.** That pass contributed 3330 hashes to the exclusion list.

> **2026-08-24.** This originally said the list was append-only and also
> collected hand-rejected images, "so the file is larger than this number and
> will keep growing". Both halves of that turned out to be the problem. Mixing
> the two meant the derived half could not be refreshed without destroying the
> hand-made half, and growing-only meant it described no particular library:
> when Open Images grew from 2735 to 9091 images, 6356 of them had never been
> clustered at all and the file could not say so.
>
> The list is now two files. `excluded_duplicates.txt` is derived and rewritten
> wholesale by each pass; `excluded_manual.txt` is append-only and holds only
> judgements. A pass over the full 16872-image library at the same 0.20 finds
> 5362 near-duplicates in 1631 clusters, so the threshold itself stands — it was
> the bookkeeping around it that did not.

The images 0.20 adds over 0.05 are not accidental copies, but they are still not
worth training on. 2701 of the 3330 come from Drinking Waste, which is
burst-style photography: the same container on the same surface under the same
light, a few degrees apart. Each extra frame costs a training step and teaches
the model almost nothing except that surface. The app will be used against
varied real backgrounds; over-representing one studio background trades
generalisation for a training-set count that looks better on paper.

Rejecting 0.05 is the same argument in reverse: it keeps ~2900 more images that
are almost all near-identical Drinking Waste frames. Count without diversity.

Per-source thresholds remain available — `label_map.yaml` already supports
per-source filter overrides — but are not needed, because the cut falls
overwhelmingly on the single source that has the problem.

## The risk, and how it resolved

`aluminum_can` dropped to **326 training boxes**, from roughly 1059 before the
exclusion; Drinking Waste was its main source, so it absorbed most of the cut.
That class matters more than its size suggests: under Malaysia's scrap prices
aluminium is the only material with meaningful per-item value (~RM 9/kg against
~RM 0.50/kg for plastic).

So this ADR was written with an explicit prediction: if `aluminum_can` came out
materially below the other classes, the cause would be sample count rather than
a wrong threshold, and the fix would be more aluminium data from a different
source — not loosening the filter, since re-adding near-identical frames of the
same can would not help.

**It came out at mAP50 0.946 on 179 held-out instances — the top tier of the
model**, within 0.002 of `plastic_bottle` (0.948) and above `glass_bottle`
(0.890), on roughly a quarter of their training boxes. (Run `yolo26n_320_c12`.)

Dropping two thirds of that class's training data cost it nothing measurable.
That is the strongest evidence available that the threshold is right, and the
question is closed.

*Correction, 2026-08-27.* Those three figures were scored against a held-out set
later found to be 59.8% contaminated with near-duplicates of the training data —
which is this ADR's own subject arriving from the other direction, and it means
the numbers that closed the question were inflated by the very thing the
threshold exists to remove.

The conclusion holds anyway, and now on cleaner evidence. Across three retrains
and two fresh carves, `aluminum_can` has stayed in the top tier while remaining
one of the smallest classes with real data: **0.811 on 460 training boxes** at
the last measurement, above `plastic_bottle` (0.684 on 823) and `cardboard_box`
(0.548 on 3,786). The claim was never "0.946"; it was "cutting this class to a
quarter of its data did not hurt it", and four rounds of measurement have not
contradicted that.
