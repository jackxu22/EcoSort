#!/usr/bin/env python3
"""Score .tflite files -- and the .pt they came from -- on the held-out set,
the way the phone runs them.

    python ai/scripts/score_litert.py models/0.1.0/ecosort.tflite \\
        ~/ecosort-runs/<run>/weights/best_saved_model/best_float32.tflite \\
        ~/ecosort-runs/<run>/weights/best.pt

The first model is the reference; every other column carries its delta
against it.

Why this is not 09_eval_heldout.py: 09 scores the .pt through ultralytics'
validator, and the headline in the model card is that number. Nothing had ever
scored the file the phone actually runs -- the quantized .tflite -- so the
cost of quantizing was assumed, not known. 09 also could not do it fairly:
its validator letterboxes to a stride-32 rectangle and keeps boxes down to
conf 0.001, while the phone sends a 320x320 square and the graph cannot emit
anything under its compiled floor.

What is held fixed for every column: the held-out images, the app's letterbox
(`ecosort.litert`), one confidence floor (default 0.25, the one compiled into
the shipped graph -- a .tflite cannot go below its own, so the .pt is held to
the same), and ultralytics' matching and AP arithmetic (`ecosort.scoring`). So
the columns differ by the model and nothing else.

The .pt runs with the one-to-many head and class-wise NMS, which is what the
exported graph fuses in. `--conf 0.001` with a .pt comes close to 09's
protocol, and is how to see how much of the gap to the card's headline is
protocol rather than model.

Runs in the export venv, which has LiteRT and a CPU torch. Everything runs on
this machine's CPU, so the ms column is a desktop figure: good for comparing
the columns with each other, and not a budget for the phone.
"""

from __future__ import annotations

import argparse
import json
import sys
import time
from pathlib import Path

import numpy as np

import _bootstrap

from ecosort.classes import load_classes
from ecosort.integrity import IMAGE_SUFFIXES, assert_test_set_current
from ecosort.labels import iter_label_lines
from ecosort.litert import decode, letterbox, load_frame, to_input
from ecosort.measurement import count_instances, partition, subset_mean
from ecosort.paths import load_paths
from ecosort.scoring import Scorer

TAG = _bootstrap.tag(__file__)


def _litert(path: Path, threads: int, xnnpack: bool = True):
    """A callable from a [1, S, S, 3] float32 frame to [N, 6] rows, and S."""
    try:
        from ai_edge_litert.interpreter import Interpreter, OpResolverType
    except ImportError:
        from tensorflow.lite import Interpreter  # type: ignore
        from tensorflow.lite.experimental import OpResolverType  # type: ignore

    kwargs = {}
    if not xnnpack:
        kwargs["experimental_op_resolver_type"] = OpResolverType.BUILTIN_WITHOUT_DEFAULT_DELEGATES
    interp = Interpreter(model_path=str(path), num_threads=threads, **kwargs)
    interp.allocate_tensors()
    inp = interp.get_input_details()[0]
    out = interp.get_output_details()[0]
    shape = [int(v) for v in inp["shape"]]
    if len(shape) != 4 or shape[3] != 3 or inp["dtype"] != np.float32:
        raise SystemExit(
            f"{TAG} {path} takes {shape} {inp['dtype']}; the app feeds "
            f"[1, S, S, 3] float32, so this is not a model it can load"
        )

    def run(x: np.ndarray) -> np.ndarray:
        interp.set_tensor(inp["index"], x)
        interp.invoke()
        return interp.get_tensor(out["index"])[0]

    return run, shape[1]


def _torch(path: Path, side: int, conf: float, iou: float):
    """The same callable for a .pt, with the head the export ships."""
    import torch
    from ultralytics import YOLO

    try:
        from ultralytics.utils.nms import non_max_suppression
    except ImportError:
        from ultralytics.utils.ops import non_max_suppression

    yolo = YOLO(str(path))
    # The same switch 09 flips: the weights default to the one-to-one head,
    # the export fuses NMS onto the one-to-many head. ADR 0004.
    yolo.model.end2end = False
    net = yolo.model.float().eval()

    def run(x: np.ndarray) -> np.ndarray:
        with torch.no_grad():
            preds = net(torch.from_numpy(x).permute(0, 3, 1, 2).contiguous())
        rows = non_max_suppression(preds, conf_thres=conf, iou_thres=iou, max_det=300)[0]
        return rows.numpy()

    return run, side


def _column_names(paths: list[Path]) -> list[str]:
    """The shortest trailing path that tells the models apart.

    Two exports are usually both `export-w8a32/ecosort.tflite`; keyed on that,
    the second would silently overwrite the first in the results.
    """
    for depth in range(2, max(len(p.parts) for p in paths) + 1):
        names = ["/".join(p.parts[-depth:]) for p in paths]
        if len(set(names)) == len(names):
            return names
    return [str(p) for p in paths]


def _ground_truth(label: Path, width: int, height: int) -> tuple[np.ndarray, np.ndarray]:
    classes, boxes = [], []
    if label.is_file():
        for _, fields in iter_label_lines(label):
            c, x, y, w, h = int(float(fields[0])), *map(float, fields[1:5])
            classes.append(c)
            boxes.append(
                [(x - w / 2) * width, (y - h / 2) * height,
                 (x + w / 2) * width, (y + h / 2) * height]
            )
    return np.array(boxes, dtype=np.float64).reshape(-1, 4), np.array(classes, dtype=np.int64)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("models", type=Path, nargs="+", help=".tflite or .pt; the first is the reference")
    ap.add_argument("--conf", type=float, default=0.25, help="confidence floor for every model (default 0.25)")
    ap.add_argument("--iou", type=float, default=0.6, help="NMS IoU for a .pt (a .tflite has its own compiled in)")
    ap.add_argument("--imgsz", type=int, default=320, help="input side for a .pt")
    ap.add_argument("--threads", type=int, default=4, help="LiteRT CPU threads; the app uses up to 4")
    ap.add_argument(
        "--no-xnnpack",
        action="store_true",
        help="run LiteRT on its builtin kernels, without the XNNPACK delegate it "
        "applies by default. The app runs with XNNPACK, so a model that only "
        "scores well without it does not work on the phone.",
    )
    ap.add_argument("--limit", type=int, default=None, help="score only the first N images (a smoke test, not a result)")
    ap.add_argument("--json", type=Path, help="also dump everything as JSON")
    args = ap.parse_args()

    for path in args.models:
        if not path.is_file() or path.suffix not in {".tflite", ".pt"}:
            print(f"{TAG} not a .tflite or .pt file: {path}", file=sys.stderr)
            return 1

    assert_test_set_current()
    names = load_classes()
    test_root = load_paths().path("test_images")
    images = sorted(p for p in (test_root / "images").rglob("*") if p.suffix.lower() in IMAGE_SUFFIXES)
    if args.limit:
        images = images[: args.limit]
    instances = count_instances(test_root / "labels", names)
    measurable, _ = partition(instances)

    print(f"{TAG} {len(images)} held-out images from {test_root}")
    print(
        f"{TAG} conf floor {args.conf}; app letterbox; {args.threads} LiteRT thread(s), "
        f"XNNPACK {'off' if args.no_xnnpack else 'on, as in the app'}"
    )

    # Letterboxed once and shared: the squares are all any model sees, and a
    # full-size TACO frame is tens of MB where its square is 300 KB.
    frames = []
    for image in images:
        frame = load_frame(image)
        square, box = letterbox(frame, args.imgsz)
        truth = _ground_truth(test_root / "labels" / (image.stem + ".txt"), frame.width, frame.height)
        frames.append((square, box, truth))

    results = {}
    for path, name in zip(args.models, _column_names(args.models)):
        if path.suffix == ".tflite":
            run, side = _litert(path, args.threads, xnnpack=not args.no_xnnpack)
        else:
            run, side = _torch(path, args.imgsz, args.conf, args.iou)
        if side != args.imgsz:
            print(f"{TAG} {path} takes {side}px input, not {args.imgsz}; pass --imgsz {side}", file=sys.stderr)
            return 1

        scorer = Scorer()
        elapsed = 0.0
        for square, box, (true_boxes, true_classes) in frames:
            x = to_input(square)
            start = time.perf_counter()
            rows = run(x)
            elapsed += time.perf_counter() - start
            scorer.add(*decode(rows, box, args.conf, len(names)), true_boxes, true_classes)

        scored = {
            names[c]: {"map50": round(a50, 4), "map50_95": round(a, 4)}
            for c, (a50, a) in scorer.per_class().items()
        }
        results[name] = {
            "path": str(path),
            "size_mb": round(path.stat().st_size / 1e6, 2),
            "ms_per_frame": round(1000 * elapsed / max(len(frames), 1), 2),
            "map50": subset_mean(scored, measurable, "map50"),
            "map50_95": subset_mean(scored, measurable, "map50_95"),
            "per_class": scored,
        }
        print(f"{TAG} scored {name}: mAP50 {results[name]['map50']}")

    columns = list(results)
    reference = results[columns[0]]
    width = 17  # fits "0.885 (-0.012)" with room between columns

    def cell(model: dict, value: float | None, ref: float | None) -> str:
        if value is None:
            return f"{'--':>{width}}"
        if model is reference or ref is None:
            return f"{value:>{width}.3f}"
        return f"{f'{value:.3f} ({value - ref:+.3f})':>{width}}"

    print()
    for i, column in enumerate(columns):
        print(f"{TAG} [{i}] {column}")
    print(f"\n{TAG} {'mAP50':<22}{'inst':>6}" + "".join(f"{f'[{i}]':>{width}}" for i in range(len(columns))))
    for class_name in names:
        if class_name not in reference["per_class"]:
            continue
        ref = reference["per_class"][class_name]["map50"]
        row = "".join(
            cell(results[c], results[c]["per_class"].get(class_name, {}).get("map50"), ref)
            for c in columns
        )
        print(f"{TAG} {class_name:<22}{instances[class_name]:>6}{row}")
    for key, label in (("map50", "mAP50"), ("map50_95", "mAP50-95")):
        row = "".join(cell(results[c], results[c][key], reference[key]) for c in columns)
        print(f"{TAG} {label + f' ({len(measurable)} classes)':<28}{row}")
    print(f"{TAG} {'size MB':<28}" + "".join(f"{results[c]['size_mb']:>{width}.2f}" for c in columns))
    print(f"{TAG} {'ms/frame, desktop CPU':<28}" + "".join(f"{results[c]['ms_per_frame']:>{width}.1f}" for c in columns))

    if args.json:
        args.json.parent.mkdir(parents=True, exist_ok=True)
        payload = {
            "images": len(frames),
            "conf": args.conf,
            "measured_classes": measurable,
            "instances": instances,
            "models": results,
        }
        args.json.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8", newline="\n")
        print(f"{TAG} wrote {args.json}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
