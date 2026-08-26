# Hardware requirements

- **Status**: draft
- **Date**: 2026-08-25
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
| NFR1 | Accuracy: ≥0.85 mAP@50 on the held-out test set | not measured |
| NFR2 | Performance: ≥30 FPS camera preview with ≥15 FPS inference (frame-skip) on the reference device | not measured — no FPS readout exists |
| NFR3 | Responsiveness: ≤3 s from app launch to first inference | not measured |

NFR2 and NFR3 are carried over unchanged as a **floor**. The reference device is
faster than the one originally named, so these thresholds are provisional: once
first measurements exist, tighten them to match observed headroom rather than
leaving a bar the hardware clears trivially.

## Delegate note

NNAPI is deprecated as of Android 15, and this device does not advertise
`android.hardware.neuralnetworks`. Target the **GPU delegate**, with CPU
(XNNPACK) as the fallback. Do not build on NNAPI.

## Open items

1. Secure the second API 26+ device.
2. Correct "Pixel 10" in ADRs 0001 and 0004.
3. Add an FPS readout for both preview and inference rate — NFR2 cannot be
   evidenced without it.
4. Instrument launch-to-first-inference for NFR3.
5. Re-measure latency on device. The only figure on record (ADR 0004: 7.32 →
   8.38 ms) is a desktop CPU through XNNPACK and is not a budget.

## Reproducing the device inventory

```bash
adb devices -l
adb shell getprop ro.product.marketname
adb shell getprop ro.soc.model
adb shell getprop ro.build.version.sdk
adb shell cat /proc/meminfo | head -1
```
