# Nano baselines: YOLO26n against YOLO11n and YOLOv8n

- **Date**: 2026-09-23
- **Traces to**: WBS 1.2.1 / 1.2.2, the "Benchmark Baselines" ticket, NFR1
- **Feeds**: the benchmark chapter of the report

The question the report has to answer is why YOLO26n and not an older nano
YOLO. This trains the two obvious alternatives on exactly what YOLO26n was
trained on, and scores all three the same two ways.

**The short answer:** on the conventional metric the three are level, and
YOLO26n cannot claim to be more accurate. It is the smallest of the three,
and it keeps the most of its accuracy under the conditions the app actually
runs it in — **0.830 against 0.818 and 0.790**.

## A change from the ticket

The ticket names **YOLOv8-m**. It was replaced with **YOLOv8-n**, by the
user's decision: a medium model against two nano models answers a different
question — whether a model ten times the size does better — and not the one
the report needs, which is which nano model to ship.

It would not have been a matched comparison either. A one-epoch trial of
YOLOv8-m at YOLO26n's batch size of 128 asked for 12 GB on this 8 GB card,
spilled into system memory and ran at 87 s per iteration. Matching the batch
was not possible, and a smaller batch changes the optimiser — see below.

## What was held fixed

| | |
|---|---|
| **Data** | `~/ecosort-data/dataset/`, built 2026-09-23 02:29 by `07_merge_split.py`: train 7,050 / val 811 images, 11 classes (`classes.yaml` 0.7.0). Unchanged since — no commit to `ai/data/` or the class list after it. |
| **Held-out** | The 797 reviewed images in `test_manifest.txt`, 9 measured classes. `fruit` and `food_waste` train but are not measured, for all three. |
| **Config** | `ai/configs/train_yolo26n.yaml`, unmodified. The baselines override exactly two keys, `model` and `name`. |
| **Optimiser** | `optimizer: auto` resolved to **AdamW, lr0 0.000667, momentum 0.9, effective weight decay 0.001** for all three — read from both baselines' training logs, and from YOLO26n's learning-rate trace. |
| **Everything else** | imgsz 320, batch 128, 100 epochs, patience 30, seed 0, `deterministic: true`, AMP, `cache: ram`, identical augmentation. ultralytics 8.4.115, same RTX 5060. |
| **Starting point** | Each architecture's official COCO-pretrained checkpoint. |
| **Scoring** | Standard: `09_eval_heldout.py --head one2many+nms --nms-iou 0.6`. App: exported by the same `10_export_litert.py` (w8a32, conf 0.25 and IoU 0.6 compiled in), scored by `score_litert.py`. |

`optimizer: auto` is worth the row. It picks by iteration count — AdamW at
10,000 or fewer, MuSGD at lr 0.01 above — and iterations depend on the batch
size. Any baseline trained at a smaller batch would have silently switched
optimiser, which is the second reason YOLOv8-m could not be matched.

## What differed, and whether it matters

- **The architecture** — the point of the exercise. YOLO26n also trains its
  NMS-free one-to-one head alongside the one-to-many head; all three are
  scored on one-to-many plus NMS, which is what ships ([ADR 0004](../decisions/0004-inference-head.md)).
- **The pretrained checkpoints are of different vintages** — YOLO26n's from
  ultralytics 8.3.222 (2025-12), YOLO11n's from 8.2.100 (2024-09), YOLOv8n's
  from 8.0.0 (2022-12). Each is the release its architecture ships with, so
  this is part of what is being compared, not a confound to remove.
- **Early stopping ended them differently.** YOLO26n stopped at epoch 96,
  best at 66. Both baselines ran the full 100, with their best weights at 84
  and 90. Same budget, but the baselines were still improving near its end,
  and more epochs might have helped them. That favours YOLO26n, and the
  report should say so.
- **YOLO26n was not re-trained for this.** Its run, `yolo26n_320-8`, is the
  shipped model, trained earlier the same day on the same data, config and
  code. Re-scoring it here reproduced its card exactly (0.885 / 0.729).
- **YOLO11n's training time is not comparable.** A stray GPU job — the
  YOLOv8-m trial above — ran alongside it for most of its run. Deterministic
  training makes the weights the same regardless; only the wall-clock time is
  affected.

## Results

### Size and compute

| | YOLO26n | YOLO11n | YOLOv8n |
|---|---|---|---|
| parameters | **2,508,090** | 2,591,985 | 3,012,993 |
| GFLOPs at 320 | **1.46** | 1.62 | 2.05 |
| `.pt` | **5.36 MB** | 5.44 MB | 6.22 MB |
| w8a32 `.tflite` | **2.69 MB** | 2.88 MB | 3.24 MB |
| ms/frame, desktop CPU, XNNPACK, 4 threads | 4.7 | 4.5 | **4.2** |
| epochs run / best | 96 / 66 | 100 / 84 | 100 / 90 |
| training time | 0.44 h | *0.98 h, contended* | 0.37 h |

Parameters are counted unfused, from each `best.pt`, with the 11-class head.

### Accuracy, both protocols

mAP50 over the 9 measured classes, 797 images:

| protocol | YOLO26n | YOLO11n | YOLOv8n |
|---|---|---|---|
| **standard** — ultralytics val, what model cards quote | **0.885** | 0.868 | 0.882 |
| mAP50-95, standard | **0.729** | 0.710 | 0.727 |
| **app** — w8a32 `.tflite`, run as the app runs it | **0.830** | 0.818 | 0.790 |
| mAP50-95, app | **0.680** | 0.668 | 0.656 |

### Where the two protocols part ways

The same `.pt` of each, one change at a time, and then the export:

| | YOLO26n | YOLO11n | YOLOv8n |
|---|---|---|---|
| standard protocol | 0.885 | 0.868 | 0.882 |
| app letterbox, one class per box, conf 0.001 | 0.849 | 0.850 | 0.848 |
| … plus the conf 0.25 floor the export compiles in | 0.825 | 0.821 | 0.812 |
| … exported to w8a32, as shipped | **0.830** | 0.818 | 0.790 |

The second row is the finding. **As rankers of their own detections, the
three are identical to three decimal places.** Everything that separates them
comes from what deployment does to that ranking:

- **The confidence floor.** YOLO26n loses 0.024 to it, YOLO11n 0.029,
  YOLOv8n 0.036. YOLOv8n spreads its true detections lower in confidence, so
  more of them fall under 0.25 and are gone.
- **Quantization.** w8a32 costs YOLO26n nothing (+0.005), YOLO11n 0.003 and
  YOLOv8n **0.022**.
- **The standard protocol's own generosity** — the step from the first row to
  the second, which is mostly its multi-label credit and a little its
  per-image rectangles — is worth 0.036 to YOLO26n and 0.034 to YOLOv8n, but
  only 0.018 to YOLO11n. That, and not a weaker model, is why YOLO11n trails
  on the standard protocol.

### Per class

| class | inst. | standard 26n | 11n | v8n | app 26n | 11n | v8n |
|---|---|---|---|---|---|---|---|
| `plastic_bottle` | 125 | 0.950 | 0.962 | 0.958 | 0.908 | 0.921 | 0.927 |
| `plastic_bag` | 110 | 0.828 | 0.819 | 0.810 | 0.792 | 0.803 | 0.707 |
| `aluminum_can` | 141 | 0.839 | 0.846 | 0.856 | 0.799 | 0.804 | 0.801 |
| `food_can` | 94 | 0.780 | 0.781 | 0.807 | 0.681 | 0.679 | 0.647 |
| `glass_bottle` | 134 | 0.930 | 0.926 | 0.939 | 0.904 | 0.874 | 0.891 |
| `cardboard_box` | 167 | 0.824 | 0.749 | 0.762 | 0.741 | 0.670 | 0.584 |
| `paper_sheet` | 70 | 0.890 | 0.868 | 0.897 | 0.858 | 0.820 | 0.760 |
| `plastic_food_container` | 51 | 0.932 | 0.887 | 0.912 | 0.815 | 0.839 | 0.820 |
| `snack_bag` | 43 | 0.995 | 0.973 | 0.992 | 0.975 | 0.955 | 0.974 |

Read these against the yardstick in HANDOVER.md: **one training run moves a
class by 0.03–0.06 on its own.** Most per-class differences here are inside
that. `cardboard_box` is the exception worth naming — YOLO26n leads by 0.06
to 0.08 on the standard protocol and 0.07 to 0.16 in the app — but it is one
class, and it is one run.

## What this does and does not justify

**It justifies choosing YOLO26n on two grounds:**

1. **It is the smallest** — 3% fewer parameters than YOLO11n and 17% fewer
   than YOLOv8n, 10% and 29% fewer FLOPs, and the smallest `.tflite`.
2. **It loses the least to deployment.** Level with the others as a ranker,
   it comes out ahead once the confidence floor and quantization the app
   needs are applied: +0.012 over YOLO11n and +0.040 over YOLOv8n.

**It does not justify:**

- **"YOLO26n is more accurate."** On the standard protocol it is level with
  YOLOv8n (0.885 against 0.882, well inside single-run noise), and the
  0.017 over YOLO11n is borderline.
- **"YOLO26n is faster."** On this desktop CPU all three run within half a
  millisecond of each other, and YOLOv8n is marginally fastest despite the
  most FLOPs. A desktop x86 figure says nothing about the POCO F6; that
  needs the on-device benchmark (SCRUM-48).
- **Anything about fruit or food waste**, which none of the three is measured
  on.

**One seed per model.** Three seeds each would turn "level" and "borderline"
into statements with error bars, at about 25 minutes a run on an idle GPU.
Worth doing before the report's final numbers are frozen.

## Reproducing

```bash
source ~/ecosort-venv/bin/activate && cd /mnt/d/Documents/EcoSort

# the only difference from the shipped run is these two keys
python ai/scripts/08_train.py --set model=yolo11n.pt name=yolo11n_320
python ai/scripts/08_train.py --set model=yolov8n.pt name=yolov8n_320

# standard protocol, identical for all three
python ai/scripts/09_eval_heldout.py ~/ecosort-runs/<run>/weights/best.pt \
    --head one2many+nms --nms-iou 0.6 --json <out>.json

# app protocol: export with the same script, score together
CUDA_VISIBLE_DEVICES= ~/ecosort-venv-export/bin/python ai/scripts/10_export_litert.py \
    ~/ecosort-runs/<run>/weights/best.pt --version 0.1.0 --out-dir ~/ecosort-runs/<run>/export-w8a32
~/ecosort-venv-export/bin/python ai/scripts/score_litert.py \
    ~/ecosort-runs/{yolo26n_320-8,yolo11n_320,yolov8n_320}/export-w8a32/ecosort.tflite
```

Never pass `--write-card` to 09 for a baseline: it overwrites
`models/0.1.0`'s card with the baseline's numbers.

The pretrained checkpoints, from ultralytics' GitHub releases:

| file | sha256 |
|---|---|
| `yolo26n.pt` | `9b09cc8bf347f0fc8a5f7657480587f25db09b34bf33b0652110fb03a8ad4fef` |
| `yolo11n.pt` | `0ebbc80d4a7680d14987a577cd21342b65ecfd94632bd9a8da63ae6417644ee1` |
| `yolov8n.pt` | `f59b3d833e2ff32e194b5bb8e08d211dc7c5bdf144b90d2c8412c47ccfc83b36` |

Raw results are in `~/ecosort-runs/benchmark/` on the training machine:
`eval_*.json`, `score_app.json`, `score_pt_conf*.json`, `summary.json`.
