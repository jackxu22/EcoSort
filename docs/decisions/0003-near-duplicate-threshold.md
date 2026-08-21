# 0003 — Near-duplicate threshold, and why 46% of the images were excluded

- **Status**: accepted
- **Date**: 2026-08-21
- **Affects**: `ai/data/excluded.txt`, every training run after it

## Context

`07_review.py --near-duplicates` embeds every image and flags near-copies by
distance. FiftyOne's documented useful range is 0.1–0.25. Two runs over the
same 7193 images:

| threshold | flagged | across sources |
|---|---|---|
| 0.20 | 3330 (46%) | 173 |
| 0.05 | 398 (5.5%) | 0 |

0.05 finds byte-level near-copies: the same photograph re-encoded or resized.
0.20 additionally catches images that merely *look* alike.

## Decision

**Use 0.20.** `ai/data/excluded.txt` holds those 3330 hashes.

The images 0.20 adds over 0.05 are not accidental copies, but they are still
not worth training on. 2701 of the 3330 come from Drinking Waste, which is
burst-style photography: the same container on the same surface under the same
light, a few degrees apart. Each extra frame costs a training step and teaches
the model almost nothing except that surface.

The app will be used against varied real backgrounds. Over-representing one
studio background trades generalisation for a training-set count that looks
better on paper.

## Consequence to watch

`aluminum_can` drops to **326 training boxes**, down from roughly 1059 before
the exclusion — Drinking Waste was its main source, so it absorbed most of the
cut. That class matters more than its size suggests: under Malaysia's scrap
prices, aluminium is the only material with meaningful per-item value
(~RM 9/kg, against ~RM 0.50/kg for plastic).

**If `aluminum_can` scores materially below the other classes after training,
the cause is sample count, not a wrong threshold.** The fix would then be more
aluminium data from a different source, not loosening this filter — re-adding
near-identical frames of the same can would not help.

### Outcome (2026-08-21)

It did not happen. On the held-out set `aluminum_can` scored **mAP50 0.941 on
179 instances — the best of any class**, above `plastic_bottle` at 0.924 and
`glass_bottle` at 0.886, on roughly a quarter of their training boxes.

So 326 boxes was enough here, and the images the 0.20 threshold removed really
were redundant: dropping two thirds of that class's training data cost it
nothing measurable. That is the strongest evidence available that the threshold
is right, and this question is closed.

## Alternatives considered

- **0.05**: keeps ~2900 more images, most of them near-identical Drinking Waste
  frames. Rejected: count without diversity.
- **Per-source thresholds**: `label_map.yaml` already supports per-source filter
  overrides, so this stays available. Not needed yet — the cut already falls
  overwhelmingly on the one source that has the problem.
