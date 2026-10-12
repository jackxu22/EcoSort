# On-device latency: one `detect()` call on the POCO F6

- **Date**: 2026-10-12
- **Traces to**: NFR2, NFR3, open item 7 of `docs/hardware-requirements.md`
- **Instrument**: `android/app/src/androidTest/java/com/ecosort/app/ml/InferenceLatencyBenchmark.kt`

Until now the only latency on record for this project was ADR 0004's 7.32 →
8.38 ms, which is the interpreter alone on a desktop x86 CPU. This is the
shipped model on the reference device, timed around the call the app makes.

**The short answer:** one `detect()` call takes **36 ms at the median and 43 ms
at p99**. NFR2 asks for inference at 15 FPS, a budget of 66.7 ms per analysed
frame, so the detector fits with a little under half of it to spare. It does
not fit 33.3 ms, which is what analysing every frame of a 30 FPS preview would
need.

## Result

| | ms |
|---|---|
| median (p50) | **35.91** |
| mean | 36.17 |
| p90 | 39.48 |
| p99 | 42.58 |
| min | 32.27 |
| max | 48.22 |
| first call after loading (cold) | 211.9 |
| loading the model | 33.1 |

300 timed calls after 30 untimed warm-up calls, in one run that took 12 s.

## What was timed

`LiteRtWasteDetector.detect(bitmap)`, start to return. That is the whole
per-frame cost the analyzer pays once it has a bitmap:

1. letterbox the bitmap into the 320×320 input square (a `Canvas` scale);
2. write it to the input buffer as float32 RGB / 255;
3. `Interpreter.run`;
4. decode the `[1, 300, 6]` output into detections.

Not timed: decoding the JPEG fixture (done once, before the loop), and in the
app the `ImageProxy` → `Bitmap` conversion that happens before `detect()` is
called. "Loading the model" is `LiteRtWasteDetector.fromAssets`: parse the
model card and labels, map the weights, build the interpreter, check it against
the card.

## Conditions

| | |
|---|---|
| Device | POCO F6 (Xiaomi 24069PC21G), Snapdragon 8s Gen 3 (SM8635) — the reference device |
| OS | Android 15, security patch 2025-12-01 |
| State | screen on, on USB power, battery 100%, battery saver off |
| Temperature | battery 36.0 °C before, 36.2 °C after; thermal status 0 (none) throughout |
| App | debug build of commit `8c4259e` |
| Model | `models/0.1.0` — `yolo26n_320-9`, `classes_version` 0.9.0, 10 classes, w8a32, 2.69 MB |
| Input | 320×320×3 float32 |
| Runtime | LiteRT 2.1.0 `Interpreter`, CPU, 4 threads |
| Frame | `1a97bb789f4361f6.jpg`, 1024×768, the fixture `LiteRtWasteDetectorTest` uses |

## What it says about the requirements

**NFR2, inference at 15 FPS.** The budget is 66.7 ms per analysed frame. The
median call uses 54% of it, p99 64%, and the slowest of the 300 used 72%. Run
back to back the detector would manage about 27 calls a second (1000 / 35.91).

That gives the "~15 FPS, met with no margin" in `hardware-requirements.md` the
number it was missing. 15 is where `FrameSampler` caps the rate, not where the
phone runs out: the phone has headroom of about 1.9× under these conditions.

**Analysing every frame does not fit as measured.** `hardware-requirements.md`
leaves open whether to analyse every frame instead of every second one. At
36 ms a call the detector cannot keep up with a 33.3 ms frame interval; it
would settle near 27 FPS at best, before the camera pipeline takes its share.
The miss is under 3 ms at the median, so a release build or the GPU delegate
might close it. Neither has been measured.

**NFR3, 3 s from launch to first inference.** Loading the model and making the
first call cost 245 ms together (33.1 + 211.9). That is the detector's share of
the 3 s. The rest — process start, the camera opening, the first frame arriving
— is still unmeasured.

## What it does not show

- **Sustained load.** Twelve seconds heats nothing. Throttling shows up after
  minutes, and the open item for a multi-minute run stands.
- **The camera running.** Nothing else was competing: no CameraX pipeline, no
  preview rendering, no Compose. The in-app figure will be worse than this one
  by an amount this cannot tell.
- **A release build.** The debug APK is not optimised by R8 and is debuggable,
  and steps 1, 2 and 4 above are Kotlin. A release build may be faster; that
  was not measured.
- **Real camera frames.** One image, 4:3 like the analyzer's frames but not
  necessarily their size, and the letterbox cost depends on the source size.
  The model's own run time does not depend on what is in the picture, but the
  number of boxes to decode does.
- **Repeatability.** One run. The spread inside it is tight (p99 is 19% above
  the median), but nothing here says how much a second run would move.
- **The GPU delegate.** `hardware-requirements.md` says to target it. The app
  runs on the CPU with four threads, and that is what was measured.

## Reproducing

```bash
cd android
./gradlew assembleDebug assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w -e class com.ecosort.app.ml.InferenceLatencyBenchmark \
  com.ecosort.app.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s EcoSortBenchmark:I
```

Install with `adb install -r` as above rather than running
`connectedDebugAndroidTest`: the Gradle task uninstalls the app when it
finishes, and everything the app had stored on the phone with it.

The run logs one block under the `EcoSortBenchmark` tag. This is the one the
figures above come from:

```
BM
dev 24069PC21G SM8635
frame 1024x768 n=300
load 33.1
cold 211.9
mean 36.17
p50 35.91
p90 39.48
p99 42.58
min 32.27
max 48.22
```
