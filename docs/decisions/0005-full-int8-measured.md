# 0005 — Full int8 was measured, and w8a32 stays

- **Status**: proposed
- **Date**: 2026-09-23
- **Affects**: `10_export_litert.py`, `score_litert.py`, the shipped model
  (`models/0.1.0/`), SCRUM-44 and SCRUM-45, NFR1's evidence
- **Follows**: [0001](0001-model-and-quantization.md), which shipped w8a32 and
  said a move to full int8 would get its own ADR

## Context

0001 chose w8a32 — int8 weights, fp32 activations — and deferred full int8
(w8a8) because calibrating it needed representative images, and the only ones
to hand were the held-out set. SCRUM-44/45 asked for w8a8 anyway, behind a
gate: measure the accuracy it costs per class, and fall back if it drops too
far.

Measuring that turned up something the ticket did not ask about. **Nothing had
ever scored the file the phone runs.** `models/0.1.0`'s headline, 0.885, is the
`.pt` through ultralytics' validator. The `.tflite` beside it had never been
put in front of the held-out set.

## How it was measured

`ai/scripts/score_litert.py`, new with this ADR, scores any `.tflite` or `.pt`
on the held-out set the way the app runs it: the app's letterbox (square, grey
114), the confidence floor compiled into the shipped graph (0.25), single-label
NMS as the graph does it, and ultralytics' own matching and AP arithmetic —
held to the original by `tests/test_scoring.py`. Every column below sees the
same 797 images through the same code, so the columns differ by the model and
nothing else.

Two checks on the ruler itself before trusting it:

- The FP32 `.tflite` and the `.pt` score **identically**, 0.825 both, so the
  export chain (ONNX → onnx2tf → TFLite) loses nothing and the harness runs
  both the same way.
- A fresh w8a32 export of `yolo26n_320-8` is **byte-identical** to
  `models/0.1.0/ecosort.tflite`, so the FP32 reference and the shipped file
  come from the same graph.

w8a8 was calibrated on 109 training images, 10 per class, letterboxed as the
app does, and checked against the held-out manifest by hash before use. None
was a held-out image, which was 0001's objection.

## Results

mAP50 on the 9 measured classes, LiteRT on its builtin CPU kernels
(`--no-xnnpack`), so all three run on the same kernels:

| class | instances | FP32 | w8a32 (shipped) | w8a8 |
|---|---|---|---|---|
| `plastic_bottle` | 125 | 0.917 | 0.917 | 0.922 |
| `plastic_bag` | 110 | 0.793 | 0.790 | 0.796 |
| `aluminum_can` | 141 | 0.790 | 0.785 | 0.776 |
| `food_can` | 94 | 0.667 | 0.686 | 0.656 |
| `glass_bottle` | 134 | 0.893 | 0.901 | 0.893 |
| `cardboard_box` | 167 | 0.734 | 0.733 | **0.693** |
| `paper_sheet` | 70 | 0.860 | 0.858 | **0.743** |
| `plastic_food_container` | 51 | 0.816 | 0.815 | 0.808 |
| `snack_bag` | 43 | 0.955 | 0.995 | 0.995 |
| **mAP50** | | 0.825 | 0.831 | **0.809** |
| **mAP50-95** | | 0.682 | 0.679 | **0.652** |
| size | | 9.69 MB | 2.69 MB | 2.79 MB |

And under the XNNPACK delegate, which LiteRT applies by default and which the
app therefore runs on:

| | FP32 | w8a32 (shipped) | w8a8 |
|---|---|---|---|
| mAP50 | 0.825 | 0.830 | **0.004** |
| ms/frame, desktop CPU, 4 threads | 6.8 | **5.1** | 3.6 — of garbage |
| ms/frame, same, builtin kernels | 28.6 | 18.3 | 13.9 |

An fp16 export scores 0.825 as well, at 4.94 MB.

### 1. w8a32 costs nothing

+0.006 against FP32, and no class outside ±0.02 except `snack_bag`, which is
43 instances. The shipped model is the model the card describes, as far as
quantization goes. That was an assumption until today.

### 2. Quantizing the whole graph detects nothing

The first w8a8 scored **0.000** on every class, under either runtime. The
cause is in the graph, not in the calibration:

- The head concatenates box corners in pixels (0–320) with class
  probabilities (0–1) into one tensor. int8 gives a tensor one scale — here
  1.418 — and at that scale every probability rounds to zero.
- The box decode adds predicted distances to anchor positions, and
  calibration gave that sum a step of 5 grid cells. After the stride multiply,
  boxes were off by up to **234 px**.

The quantization debugger's per-layer view showed the backbone and neck
quantizing cleanly — error per step 0.25–0.4 against an ideal 0.29 — and the
error arriving at those two points. So `--quantize w8a8` now keeps everything
from the box decode onward in float (`ecosort.litert.float_region`) and
quantizes only the network body. That is the w8a8 column above.

### 3. Even done properly, w8a8 loses on every axis that matters here

- **Accuracy:** −0.016 mAP50 and −0.030 mAP50-95 against FP32, with
  `paper_sheet` −0.117 and `cardboard_box` −0.041. These are the same weights
  scored twice, so this is not the 0.03–0.06 training-run noise HANDOVER.md
  measures — though on 70 instances a handful of detections moves a class that
  far.
- **It breaks under XNNPACK.** With the delegate the app uses, the int8 body is
  mis-executed: the class scores come out wrong from the first partition
  boundary (relative error 1.0 against the builtin kernels on the same model,
  same input). mAP50 0.004. This is the runtime, not the export — the same
  file scores 0.809 without the delegate.
- **It is not faster than what ships.** The only runtime it works on is the
  builtin kernels, at 13.9 ms. w8a32 under XNNPACK does 5.1 ms.
- **It is not smaller.** The weights were already int8; the float head and
  the quantize/dequantize ops at its edges make it 0.1 MB larger.

## Decision

**Keep w8a32.** It is already shipped, costs no accuracy, and is the fastest
thing that runs correctly on the app's runtime.

The ticket's gate — "if mAP50 drops below 0.85, fall back to
quantization-aware training" — does not fit what was found. QAT would buy back
some of the −0.016, but not fix XNNPACK, and not make int8 faster than the
w8a32 already in the app. The fallback the gate was reaching for is the model
that is already shipped.

`--quantize w8a8` stays in `10_export_litert.py` so this can be re-measured
rather than re-derived, and prints a warning pointing here.

## The finding about the headline, which is not a quantization finding

On the app's terms, the shipped model scores **0.830**, not 0.885. None of the
difference is quantization. Taken apart on the `.pt`, one change at a time:

| protocol | mAP50 |
|---|---|
| ultralytics val — what the model card holds | 0.885 |
| square letterbox instead of per-image rectangles | 0.879 |
| single-label NMS, as the exported graph does it | 0.849 |
| confidence floor 0.25, as compiled into the graph | **0.825** |

The resize kernel is not a factor: PIL bilinear, cv2 area and cv2 linear land
within 0.005 of each other.

The two big steps are both properties of the export, not of the weights.
ultralytics' validator lets one box count for several classes, and keeps every
box down to conf 0.001; the fused head keeps one class per box and cannot
emit anything under 0.25. 0.885 is the conventional figure and comparable to
anything published. 0.83 is what the app can actually achieve on this set.
Neither is wrong, but NFR1 was written against the first and the app delivers
the second. The first clears 0.85 and the second does not.

## Revisit when

- **A newer LiteRT runs the w8a8 file correctly under XNNPACK.** Re-run
  `score_litert.py` without `--no-xnnpack`. Until it matches the builtin
  kernels' 0.809, there is no w8a8 to ship.
- **The phone says CPU latency is the problem.** Every figure here is a desktop
  x86 CPU. If the POCO F6 misses NFR2 on w8a32 and the GPU delegate does not
  rescue it, int8 is the next lever — and ARM's int8 kernels may be further
  ahead of float than x86's are.
- **An NPU delegate is targeted.** NPUs are built around integer arithmetic,
  so the whole of this would likely have to be solved rather than avoided.

## Consequences

- `models/0.1.0/` is unchanged.
- `score_litert.py` is how to score any exported artifact from now on, and
  `09_eval_heldout.py` stays how to score weights. The two answer different
  questions, and a comparison across them is a comparison of protocols.
- The model card's `heldout_map50` is still 0.885 and still what 09 measures.
  Anyone quoting it against NFR1 needs the table above beside it.
