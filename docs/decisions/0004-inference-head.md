# 0004 — Ship the one-to-many head with fused NMS, not YOLO26's NMS-free head

- **Status**: accepted
- **Date**: 2026-08-21
- **Affects**: `10_export_litert.py`, `09_eval_heldout.py`, the shipped model
  (`models/0.1.0/`, overwritten on every retrain while versioning is
  suspended), the
  Android detector, the experiments chapter

## Context

YOLO26 is an end-to-end architecture. Its one-to-one head is trained so that
each object produces exactly one high-scoring box, which is what lets it claim
NMS-free inference — there is no NMS operator in the graph, and the published
latency figures assume none.

The first export took that at face value. `10_export_litert.py` defaulted
`nms_required` to `false`, and nobody checked.

It is not true for this checkpoint. **NMS-free is a property the model is
trained to have, not one the architecture guarantees** — nothing prevents two
boxes on one object, the one-to-one assignment is just supposed to make it not
happen. On a nano model at 320px trained on ~9.6k boxes with several classes
under 40 examples, it does happen:

| measured on | duplicate boxes (same class, IoU > 0.6, conf > 0.25) |
|---|---|
| the `.pt` through ultralytics' own inference | 3.0% |
| the exported `.tflite` | 7.3% |

The first row is the important one: ultralytics does not run NMS for end2end
models, so those duplicates are the model's, not the export chain's. One bottle
in the held-out set came back as two boxes overlapping at **IoU 0.987**.

## Options considered

**Raise the confidence floor.** Measured over 400 held-out frames:

| conf | duplicate rate | frames affected | recall |
|---|---|---|---|
| 0.25 | 5.9% | 21/400 | 0.714 |
| 0.50 | 2.3% | 8/400 | 0.666 |
| 0.60 | 0.7% | 3/400 | 0.628 |

Rejected. Reaching a clean image costs ~9 points of recall — paying in missed
real objects to fix a cosmetic doubling.

**Deduplicate in the app.** Works, costs no recall, and was the obvious answer
while the model was assumed fixed. Kept in reserve rather than adopted, because
the option below turned out to be better on accuracy as well.

**Export the one-to-many head with NMS fused into the graph.** ultralytics
refuses `nms=True` while the model still reports end2end (`exporter.py`:
`'nms=True' is not available for end2end models`), but `end2end` is a property
whose setter propagates to the head, so both can be set in one export call.

## Decision

**Export `end2end=False, nms=True`.** This is now the default in
`10_export_litert.py`; `--end2end` opts back into the old head.

It is not "the same model with NMS bolted on" — it swaps the one-to-one
inference head for the one-to-many one, so accuracy had to be re-measured
rather than assumed. Scored through ultralytics' own validator on the held-out
set, same weights, same protocol:

| class | end2end | one2many + NMS |
|---|---|---|
| `plastic_bottle` | 0.923 | **0.948** |
| `plastic_cup` | 0.084 | **0.170** |
| `plastic_bag` | 0.060 | **0.102** |
| `aluminum_can` | 0.936 | **0.946** |
| `food_can` | 0.647 | **0.673** |
| `glass_bottle` | 0.886 | **0.890** |
| `glass_jar` | 0.000 | 0.010 |
| `cardboard_box` | 0.552 | **0.590** |
| `paper_cup` | 0.062 | *0.036* |
| `paper_sheet` | 0.785 | **0.817** |
| **overall mAP50** | 0.4935 | **0.5182** |
| **overall mAP50-95** | 0.3994 | **0.4187** |

mAP50 **+5.0%** relative, mAP50-95 **+4.8%**. Nine of ten classes improve; the
one that does not, `paper_cup`, has 37 training boxes and 8 held-out instances
and is noise at this size. The largest gains are on the weakest classes —
`plastic_cup` doubles, `plastic_bag` gains 70%.

Duplicates go to **zero across all 400 frames**. `iou=0.6` scored slightly
above `0.7` (0.5182 against 0.5162), so 0.6 is the baked-in default.

## Costs

1. **`conf` and `iou` are compiled into the graph** (0.25 and 0.6). The app can
   only ever be stricter than the confidence floor, never looser, and changing
   either means re-exporting. This is the one genuinely irreversible cost, and
   both values are recorded in the model card so nobody has to guess.
2. **Latency rises ~14%** — 7.32 ms to 8.38 ms per frame. That is a desktop CPU
   through XNNPACK, not the reference device, and it is not the 1.0 ms PyTorch
   figure quoted elsewhere. **Re-measure on device before treating it as a
   budget.** Still not done as of 2026-08-27: `docs/hardware-requirements.md`
   carries it as an open item, and the reference device is a POCO F6 rather
   than the Pixel 10 this page used to name.

## Consequence to watch: a third combination silently produces garbage

`end2end=False` **without** `nms=True` exports raw anchor predictions —
`[1, 16, 2100]` rather than `[1, 300, 6]`, undecoded, unfiltered. Nothing about
that would raise: the export succeeds, the model card generates, and the app
draws thousands of boxes from meaningless numbers.

`probe_output()` in `10_export_litert.py` now **fails hard** on any output that
is not `[1, N, 6]`, with no flag to skip it. Verified against all three
exports: the raw one raises, the other two pass.

## Revisit when

The duplicate leak is a symptom of an undertrained one-to-one head. If the data
gaps in [0002](0002-label-mapping.md) get filled and the model improves
substantially, the end2end head may become viable again — and it is the cheaper
one at inference. Re-run the comparison above rather than assuming either way.
