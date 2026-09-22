# 0001 — Model choice, input resolution, and quantization

- **Status**: accepted
- **Date**: 2026-08-03
- **Note (2026-08-27)**: this page said "Pixel 10" throughout. The team could
  not source one; the reference device is now the POCO F6 (Snapdragon 8s
  Gen 3) — see `docs/hardware-requirements.md`, which is authoritative for
  every performance figure.
- **Note (2026-09-23)**: full int8 has now been measured, calibrated on
  training images rather than the held-out set, and rejected: it loses
  accuracy, is not faster, and the XNNPACK delegate mis-executes it. w8a32
  stays. See [0005](0005-full-int8-measured.md).
- **Affects**: `ai/configs/train_yolo26n.yaml`, `10_export_litert.py`, the
  `models/` contract, the experiments chapter of the report

## Context

EcoSort must run real-time (camera preview rate) waste detection on the
reference device,
with the model executing on-device. YOLO26-n is the primary model; RF-DETR-Nano
is an ablation comparison (not on the critical path, and the first thing to cut
if the schedule tightens).

The class list is deliberately not named here — it is `ai/configs/classes.yaml`
and it has already changed once (5 → 12). Nothing in this ADR depends on it.

## Decision 1: YOLO uses imgsz 320, RF-DETR uses 322

We considered running **both at 322** so the comparison would have "identical
inputs". **That is wrong.**

- Ultralytics requires `imgsz` to be a **multiple of 32** (stride alignment).
  Passing 322 does not raise -- it is **silently rounded** to 320. You believe
  you trained at 322 when you did not, and the logs do not show it.
- RF-DETR's patch embedding requires a **multiple of 14**.
- The common multiples of 32 and 14 are **224 / 448**. 224 is too blurry for
  small objects and 448 is too slow on-device. Neither is acceptable.

**Decision**: do not force alignment. YOLO26-n uses `imgsz=320`, RF-DETR-Nano
uses `322`. The difference is 0.6%; note it and justify it as negligible in the
experiments chapter.

**Guardrail in code**: `08_train.py` and `10_export_litert.py` exit with an
error when `imgsz % 32 != 0`, so the silent rounding cannot happen again.

## Decision 2: quantize to w8a32, not full int8

- **w8a32** (int8 weights, fp32 activations): conversion only needs
  `optimizations=[Optimize.DEFAULT]`, **no representative dataset**, small
  accuracy loss, essentially zero implementation cost.
- **w8a8** (full int8): needs a few hundred representative calibration images.
  The only genuinely representative images we have are the held-out test set --
  and using those for calibration puts the test set inside the model's
  production pipeline, which makes the NFR1 numbers dirty.

**Decision**: ship w8a32 for the first delivered version. If latency on the
the reference device misses the target, collect a separate calibration set
that is **not**
part of the test set, move to w8a8, and record that in its own ADR.

## Decision 3: the model card is read from the artifact, not hand-written

`input.layout` is the easiest field to get wrong: the PyTorch side is NCHW, but
the LiteRT export chain (ONNX -> onnx2tf -> TFLite) usually produces **NHWC**.
Someone writing the model card by hand copies NCHW from the training code, the
Android side feeds NCHW, the model does not complain, and the app simply draws
garbage boxes.

**Decision**: `10_export_litert.py` reads the real input/output details from the
interpreter and writes those into `model_card.json`. The exported artifact is
the authority. (It turned out to be NHWC, exactly as feared.)

**There is deliberately no hand-written example card.** One existed and every
field in it was wrong -- it claimed NCHW, normalised coordinates and
`nms_required: false`, against a real export that is NHWC, pixels and `true`,
and it still listed the original five class names. A template nothing generates
is a template nothing keeps correct, and it fails in the most expensive
direction: it looks authoritative. Use `docs/model_card.schema.json` for what
the fields mean and any committed `models/<version>/model_card.json` for a
concrete instance.

This principle was later extended: two fields the interpreter's metadata does
not expose -- whether coordinates are pixels or normalised, and whether NMS is
still required -- were being hand-typed, and both were wrong. They are now
measured by a probe forward pass at export time. See
[0004](0004-inference-head.md).

## Consequences

- The two models use different input resolutions. The report must state this
  plainly rather than blurring it into "both around 320".
- A non-multiple-of-32 `imgsz` makes the scripts fail. This is intentional; do
  not "fix" it.
- The first app version receives a w8a32 model. Switching to w8a8 later changes
  the Android-side input preprocessing (quantization scale / zero_point), which
  is a breaking change.
