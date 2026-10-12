# Hardware requirements

- **Status**: draft
- **Date**: 2026-08-26
- **Owner**: Haruto Iriyama (owns NFR1–NFR3 evidence)
- **Traces to**: NFR1–NFR3, WBS 3.3, SCRUM-40

Supersedes the Pixel 6 reference device named in the proposal report, which the
team could not source. ADRs 0001 and 0004 still say "Pixel 10" and need the same
correction.

## Reference device

All quoted performance figures are measured on this device and no other.

| | |
|---|---|
| Device | POCO F6 (Xiaomi 24069PC21G, `peridot`) |
| SoC | Qualcomm SM8635 — Snapdragon 8s Gen 3 |
| CPU | 1×3.01 GHz Cortex-X4 / 4×2.80 GHz / 3×2.02 GHz |
| RAM | 8 GB |
| OS | Android 15 (API 35), patch 2025-12-01 |
| Display | 1220×2712, 480 dpi |
| ABI | arm64-v8a |
| Camera | autofocus, `level.full` |

**Compatibility device**: one further API 26+ device, not yet secured. Any team
member's phone qualifies. Its job is to show the app is not tied to one vendor,
not to produce numbers.

## Requirements

| ID | Requirement | Status |
|----|-------------|--------|
| NFR1 | Accuracy: ≥0.85 mAP@50 on the held-out test set | **0.880** by ultralytics' standard protocol, **0.811** as the app runs the shipped model — all 10 classes. Clears the bar by the first, misses it by the second, on a test set that is not the one the bar was written against; read NFR1 below before quoting either |
| NFR2 | Performance: ≥30 FPS camera preview with ≥15 FPS inference (frame-skip) on the reference device | inference **~15 FPS, met**; one `detect()` call measured at **36 ms** median against the 66.7 ms that allows; preview rate not measured |
| NFR3 | Responsiveness: ≤3 s from app launch to first inference | not measured end to end; the detector's share is **245 ms** |

NFR2 and NFR3 are carried over unchanged as a **floor**. The reference device is
faster than the one originally named, so these thresholds are provisional: once
first measurements exist, tighten them to match observed headroom rather than
leaving a bar the hardware clears trivially.

## Measurements

### NFR2, inference rate — met, with no margin

| | |
|---|---|
| Measured | ~15 FPS |
| Device | POCO F6 (see above) |
| Model | `models/0.1.0` as of 2026-08, 18 classes (`classes_version` 0.5.0) — two class cuts and four retrains ago; the FPS figure has not been re-measured since |
| Instrument | `AI n fps` readout on the Scan tab, counted over a one-second window in `ScanViewModel` |
| Duration | short observation only — not a sustained run |

**Read this number carefully.** `FrameSampler` runs the detector over every
second frame, so against a 30 FPS preview the *ceiling* is 15. Sitting at ~15
therefore says the phone keeps up with the sampling rate — it is not the phone's
limit, and the true headroom is unknown.

That also means **the requirement and the design ceiling are the same number**,
so there is no margin: a single dropped frame reads as 14 and fails the bar
without anything actually being wrong. Two ways out, and the choice belongs to
the team because `WasteImageAnalyzer` is not this ticket's code:

- sample every frame (`analyseEveryNthFrame = 1`), lifting the ceiling to ~30 at
  roughly double the battery and thermal cost; or
- keep sampling at 2 and accept a threshold that is permanently borderline.

Still outstanding here: a **sustained** run. Thermal throttling appears after
minutes, not seconds, so a short look cannot show it. Hold the camera open for
several minutes and record whether ~15 survives.

### NFR2, per-frame latency — 36 ms median, 43 ms p99

Measured 2026-10-12 on the reference device with the current model
(`yolo26n_320-9`), by `InferenceLatencyBenchmark`. Full record, conditions and
what it leaves out: [benchmarks/on-device-latency.md](benchmarks/on-device-latency.md).

| | ms |
|---|---|
| one `detect()` call, median | 35.91 |
| p90 / p99 | 39.48 / 42.58 |
| min / max of 300 | 32.27 / 48.22 |
| budget at 15 FPS | 66.7 |
| budget at 30 FPS | 33.3 |

This is the headroom the ~15 FPS readout above could not show. The detector
uses a little over half of the 15 FPS budget, so under these conditions the
phone is not what holds the rate at 15 — the sampler is.

It also bears on the sampling question: **analysing every frame does not fit
as measured.** A call takes longer than the 33.3 ms between frames at 30 FPS,
so `analyseEveryNthFrame = 1` would land near 27 FPS at best, not 30. The miss
is under 3 ms at the median; a release build or the GPU delegate might close
it, and neither has been measured.

Read it as a floor on latency, not as the in-app figure. It is one 12-second
run on a debug build with no camera pipeline running beside it, on the CPU with
four threads.

### NFR3, the detector's share — 245 ms

From the same run: loading the model takes 33 ms and the first call after
loading 212 ms, against a 3 s budget from launch to first inference. Process
start, the camera opening and the first frame arriving are not in that figure
and are still unmeasured.

### NFR2, preview rate — not measured

The readout covers the inference half only. The preview rate has to be counted
where the frames arrive, in `WasteImageAnalyzer.analyze()`, before sampling
discards half of them.

### NFR1 — 0.880 by the standard protocol, 0.811 as the app runs it

`models/0.1.0/model_card.json` records `heldout_map50` **0.880** and
`heldout_map50_95` 0.740 (run `yolo26n_320-9`, 2026-09-26), scored over **all
10 classes** of `classes.yaml` 0.9.0 on 839 reviewed held-out images. Organic
was set aside that day and `battery` added; see README.md for what that does to
any comparison with the previous figures.

**That is the `.pt` through ultralytics' validator. The file the phone runs
scores 0.811** on the same 839 images, measured by `score_litert.py` the way
the app runs it ([ADR 0005](decisions/0005-full-int8-measured.md)):

| | mAP50 | mAP50-95 |
|---|---|---|
| `.pt`, ultralytics val — the model card, `09_eval_heldout.py` | 0.880 | 0.740 |
| shipped w8a32 `.tflite`, as the app runs it — `score_litert.py` | **0.811** | 0.679 |

None of the gap is quantization, and none of it is the model. It was taken
apart on the previous model, `yolo26n_320-8` on 797 images, one change at a
time; the steps are properties of the export and do not depend on which
weights go through it:

| protocol | mAP50 |
|---|---|
| ultralytics val | 0.885 |
| square letterbox, as the app feeds every frame | 0.879 |
| one class per box, as the exported graph keeps | 0.849 |
| confidence floor 0.25, as compiled into the graph ([0004](decisions/0004-inference-head.md)) | 0.825 |
| the shipped w8a32 `.tflite` under the same protocol | 0.830 |

The two large steps are properties of the export. ultralytics' validator lets
one box count once for every class it scores, and keeps boxes down to conf
0.001; the fused head keeps one class per box and cannot emit anything under
0.25. The resize kernel is not a factor — three were tried and land within
0.005 of each other — and w8a32 costs nothing against FP32 (+0.005).

**Which number NFR1 means is a decision for the team, not a measurement.** The
requirement says "mAP@50 on the held-out test set" and names no protocol.
0.880 is the convention every published YOLO figure follows, and the one to
use against the literature. 0.811 is what someone using the app gets on this
set. Quote the one that fits the claim, and name it; quoting 0.880 as the app's
accuracy overstates it by 0.069.

**Do not report "NFR1 met" without the sentence that follows it.** The standard
figure crossed 0.85 at the same moment the test set changed, and most of the
movement is the test set:

- the held-out set was re-carved on 2026-09-23 and reviewed image by image. It
  now excludes images crowded with one class and boxes under 2% of the frame,
  because neither is what a phone held at arm's length sees. `cardboard_box`
  alone went 0.534 → 0.824 on that change, against a measured recall of 83% on
  single-box images and 28% on crowded ones — the model did not improve, the
  question did.
- it covered 9 classes then, not 11, and the two left out were the two worst;
  it covers 10 now, organic set aside and `battery` added, which scores 0.973
  on 40 images from one source.
- `food_can`'s labels were corrected: 615 drink cans that used to be scored
  under it are `aluminum_can` now.

No comparison with the earlier 0.6259 is available in either direction: each
model trained on images in the other's held-out set. What the numbers support
is a narrower claim than NFR1 as written — **on one object, correctly
labelled, large enough to see, the model reaches 0.880 over ten classes by
the standard protocol, and 0.811 as the app runs it** — and the honest gap is
that no test set in this project was shot on the reference device at all. See
README.md, "Where the model stands".

## Delegate note

NNAPI is deprecated as of Android 15, and this device does not advertise
`android.hardware.neuralnetworks`. Target the **GPU delegate**, with CPU
(XNNPACK) as the fallback. Do not build on NNAPI.

## Open items

1. Secure the second API 26+ device.
2. Correct "Pixel 10" in ADRs 0001 and 0004.
3. Measure the preview frame rate (NFR2's other half) in
   `WasteImageAnalyzer.analyze()`. The inference readout is in place.
4. Run a sustained (multi-minute) NFR2 measurement to expose thermal throttling.
5. Decide the sampling rate: keep the ceiling at 15, or analyse every frame.
   As measured above a call takes 36 ms, so every frame would reach about 27
   FPS at best rather than 30.
6. Instrument launch-to-first-inference for NFR3. The detector's 245 ms is
   known; the rest is not.
7. ~~Re-measure latency on device.~~ Done 2026-10-12, see "per-frame latency"
   above. Still to do on the same instrument: a release build, and the GPU
   delegate the note above says to target.

## Reproducing the device inventory

```bash
adb devices -l
adb shell getprop ro.product.marketname
adb shell getprop ro.soc.model
adb shell getprop ro.build.version.sdk
adb shell cat /proc/meminfo | head -1
```
