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
| NFR1 | Accuracy: ≥0.85 mAP@50 on the held-out test set | **0.885** over 9 of 11 classes — clears the bar on a test set that is not the one the bar was written against; read NFR1 below before quoting it |
| NFR2 | Performance: ≥30 FPS camera preview with ≥15 FPS inference (frame-skip) on the reference device | inference **~15 FPS, met**; preview rate not measured |
| NFR3 | Responsiveness: ≤3 s from app launch to first inference | not measured |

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

### NFR2, preview rate — not measured

The readout covers the inference half only. The preview rate has to be counted
where the frames arrive, in `WasteImageAnalyzer.analyze()`, before sampling
discards half of them.

### NFR1 — clears the bar, on a ruler that has changed

`models/0.1.0/model_card.json` records `heldout_map50` **0.885** and
`heldout_map50_95` 0.729 (run `yolo26n_320-8`, 2026-09-23), scored over **9 of
the 11 classes**. `fruit` and `food_waste` have no held-out instances because
the carve deliberately skipped them — their labels have never been reviewed and
whether the classes survive is undecided — so they are absent from the average
rather than scored zero in it.

**Do not report "NFR1 met" without the sentence that follows it.** The number
crossed 0.85 at the same moment the test set changed, and most of the movement
is the test set:

- the held-out set was re-carved on 2026-09-23 and reviewed image by image. It
  now excludes images crowded with one class and boxes under 2% of the frame,
  because neither is what a phone held at arm's length sees. `cardboard_box`
  alone went 0.534 → 0.824 on that change, against a measured recall of 83% on
  single-box images and 28% on crowded ones — the model did not improve, the
  question did.
- it covers 9 classes, not 11, and the two left out were the two worst.
- `food_can`'s labels were corrected: 615 drink cans that used to be scored
  under it are `aluminum_can` now.

No comparison with the earlier 0.6259 is available in either direction: each
model trained on images in the other's held-out set. What the number supports
is a narrower claim than NFR1 as written — **on one object, correctly
labelled, large enough to see, the model reaches 0.885 over nine classes** —
and the honest gap is that no test set in this project was shot on the
reference device at all. See README.md, "Where the model stands".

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
5. Decide the sampling rate: keep the ceiling at 15, or lift it to 30.
6. Instrument launch-to-first-inference for NFR3.
7. Re-measure latency on device. The only figure on record (ADR 0004: 7.32 →
   8.38 ms) is a desktop CPU through XNNPACK and is not a budget.

## Reproducing the device inventory

```bash
adb devices -l
adb shell getprop ro.product.marketname
adb shell getprop ro.soc.model
adb shell getprop ro.build.version.sdk
adb shell cat /proc/meminfo | head -1
```
