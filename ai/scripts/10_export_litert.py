#!/usr/bin/env python3
"""Export a trained .pt to LiteRT (.tflite) and generate model_card.json.

The input/output spec in the model card is READ BACK OUT OF the exported
.tflite, not copied from a template. That is the whole point of the models/
contract: nobody remembers whether the export chain (ONNX -> onnx2tf -> TFLite)
ends up NCHW or NHWC, and guessing wrong means the app draws garbage boxes. So
we do not guess -- we ask the interpreter.

Shape and dtype come from the interpreter's metadata. Two fields do not appear
there at all -- whether box coordinates are normalized or in pixels, and
whether the model still needs NMS -- so those are measured by running one
forward pass over a real frame (`probe_output`). They used to be command-line
flags with defaults, and for the first 12-class model both defaults were wrong
in the direction that silently misplaces every box.

Must run in the export venv (~/ecosort-venv-export): the training and export
dependency sets conflict.
"""

from __future__ import annotations

import argparse
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

import _bootstrap

from ecosort.classes import classes_version, load_classes, write_labels_txt

TAG = _bootstrap.tag(__file__)

REPO_ROOT = Path(__file__).resolve().parents[2]


def _load_interpreter(tflite_path: Path):
    """Prefer ai-edge-litert, fall back to tensorflow.lite."""
    try:
        from ai_edge_litert.interpreter import Interpreter
    except ImportError:
        from tensorflow.lite import Interpreter  # type: ignore
    interp = Interpreter(model_path=str(tflite_path))
    interp.allocate_tensors()
    return interp


def _layout(shape: list[int]) -> str:
    if len(shape) == 4 and shape[1] == 3:
        return "NCHW"
    if len(shape) == 4 and shape[3] == 3:
        return "NHWC"
    return "unknown"


def _default_probe_image() -> Path | None:
    """The BUSIEST held-out image, if this machine has the dataset.

    The probe measures whether the graph already applies NMS, which it can only
    see if the model returns several detections of one class. This used to take
    the first image in sort order, and twice in a row that was a frame the model
    finds nothing in -- so `nms_required` shipped unmeasured and was fixed by
    hand both times. Most labels is the cheapest stand-in for most detections.

    Best-effort: the export venv can legitimately run on a machine with no data
    checked out.
    """
    try:
        from ecosort.integrity import IMAGE_SUFFIXES
        from ecosort.paths import load_paths

        test_dir = load_paths().path("test_images")
    except Exception:
        return None
    if not test_dir.is_dir():
        return None

    def labels(image: Path) -> int:
        label = test_dir / "labels" / (image.stem + ".txt")
        if not label.is_file():
            return 0
        return sum(1 for line in label.read_text(encoding="utf-8-sig").splitlines() if line.strip())

    images = [p for p in sorted(test_dir.rglob("*")) if p.suffix.lower() in IMAGE_SUFFIXES]
    return max(images, key=labels, default=None)


def _iou(a, b) -> float:
    ix1, iy1 = max(a[0], b[0]), max(a[1], b[1])
    ix2, iy2 = min(a[2], b[2]), min(a[3], b[3])
    inter = max(0.0, ix2 - ix1) * max(0.0, iy2 - iy1)
    union = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter
    # float() rather than the numpy scalar these rows produce: it reaches
    # model_card.json, and json.dumps refuses a float32.
    return float(inter / union) if union > 0 else 0.0


def probe_output(
    interp, imgsz: int, image: Path | None, tflite_path: Path | None = None
) -> dict:
    """Run one forward pass to measure what the output rows actually contain.

    `coords` and `nms_required` cannot be read from the interpreter's metadata
    the way shape and dtype can, and both were previously typed in by hand and
    both were wrong for this model -- it emits pixel coordinates and it does
    need NMS. Getting either backwards does not raise: the app just draws boxes
    in the wrong place, or stacks three of them on one bottle.

    So measure instead of asking. Returns the fields it could determine plus
    the evidence for each, and leaves anything it could not determine absent.

    Raises when the output is not post-processed detections at all. That is not
    a probe that failed, it is a model that breaks the handoff contract, and
    there is deliberately no flag to skip it -- a check that can be skipped is
    not a check.
    """
    import numpy as np

    inp = interp.get_input_details()[0]
    out = interp.get_output_details()[0]
    shape = [int(x) for x in out["shape"]]
    found: dict = {}

    if len(shape) != 3 or shape[2] != 6:
        classes = len(load_classes())
        raise RuntimeError(
            f"the exported model outputs {shape}, not [1, N, 6]. Post-processed "
            f"detections are the models/ contract; this artifact is not one and "
            f"must not be shipped.\n"
            f"  The likely cause is exporting with the detection head's "
            f"post-processing turned off -- `end2end=False` without `nms=True` "
            f"emits raw anchor predictions, shaped [1, 4+{classes}, anchors] "
            f"(2100 anchors at imgsz=320). Nothing downstream would raise on "
            f"those: the app would decode garbage and draw thousands of boxes.\n"
            f"  Export either the end-to-end head, or `end2end=False` together "
            f"with `nms=True`. Both yield [1, 300, 6].\n"
            f"  No model card was written, so this version directory cannot "
            f"pass `11_gen_labels_txt.py --verify-all` either. Delete "
            f"{tflite_path} before re-exporting."
        )

    if image is not None and image.exists():
        from PIL import Image

        frame = Image.open(image).convert("RGB").resize((imgsz, imgsz))
        x = (np.asarray(frame, dtype=np.float32) / 255.0)[None, ...]
        source = image.name
    else:
        # Without a real frame the coordinate check still holds -- the head
        # emits all N rows regardless of confidence -- but nothing will score
        # highly enough to reveal duplicates.
        x = np.zeros([int(v) for v in inp["shape"]], dtype=np.float32)
        source = "zero input (no probe image available)"

    interp.set_tensor(inp["index"], x)
    interp.invoke()
    rows = interp.get_tensor(out["index"])[0]

    boxes, scores, classes = rows[:, :4], rows[:, 4], rows[:, 5]

    # Normalized coordinates cannot leave [0,1] by much; pixel coordinates on a
    # 320px input run to ~320. Overshoot past the frame edge is normal for both.
    extent = float(np.abs(boxes).max())
    found["coords"] = "pixels" if extent > 1.5 else "normalized"
    found["probe_coord_extent"] = round(extent, 2)

    kept = rows[scores > 0.25]
    worst = 0.0
    for i in range(len(kept)):
        for j in range(i + 1, len(kept)):
            if int(kept[i][5]) == int(kept[j][5]):
                worst = max(worst, _iou(kept[i][:4], kept[j][:4]))

    if len(kept) >= 2:
        # A model that has already suppressed duplicates does not leave two
        # boxes for one object sitting at near-total overlap.
        found["nms_required"] = bool(worst > 0.6)
        found["probe_worst_iou"] = round(worst, 3)
    found["probe_detections"] = int(len(kept))
    found["probe_source"] = source
    found["probe_classes_integral"] = bool(np.allclose(classes, np.round(classes)))
    found["probe_score_ranked"] = bool(np.all(np.diff(scores) <= 1e-6))
    return found


def convert(saved_model_dir: Path, out_path: Path) -> Path:
    """SavedModel -> w8a32 TFLite (int8 weights, fp32 activations).

    Omitting representative_dataset is what makes this w8a32; supplying one
    would produce full int8 (w8a8).
    """
    import tensorflow as tf

    converter = tf.lite.TFLiteConverter.from_saved_model(str(saved_model_dir))
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    blob = converter.convert()
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_bytes(blob)
    return out_path


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("weights", type=Path, help="best.pt from a training run")
    ap.add_argument("--version", required=True, help="release version, e.g. 0.1.0")
    ap.add_argument("--imgsz", type=int, default=320)
    ap.add_argument(
        "--out-dir", type=Path, default=None, help="defaults to models/<version>/"
    )
    ap.add_argument(
        "--output-format",
        default="xyxy,score,class_id",
        help="cannot be introspected; must be filled in by a human. Confirm it "
        "with the Android side before changing it.",
    )
    ap.add_argument(
        "--nms-required",
        action="store_true",
        help="force nms_required=true instead of measuring it. Only needed when "
        "the probe cannot find two detections to compare.",
    )
    ap.add_argument(
        "--coords",
        choices=["pixels", "normalized"],
        default=None,
        help="force the coordinate space instead of measuring it",
    )
    ap.add_argument(
        "--probe-image",
        type=Path,
        default=None,
        help="frame used to measure the output semantics; defaults to one from "
        "the held-out test set",
    )
    ap.add_argument(
        "--end2end",
        action="store_true",
        help="export the NMS-free one-to-one head instead of the default "
        "one-to-many head with fused NMS. Scores lower and emits duplicates; "
        "see docs/decisions/0004-inference-head.md before using it.",
    )
    ap.add_argument(
        "--nms-conf",
        type=float,
        default=0.25,
        help="confidence floor baked into the graph (default 0.25). The model "
        "cannot emit anything below this, and changing it means re-exporting.",
    )
    ap.add_argument(
        "--nms-iou",
        type=float,
        default=0.6,
        help="IoU threshold baked into the fused NMS (default 0.6, measured "
        "slightly better than 0.7 on the held-out set)",
    )
    args = ap.parse_args()

    if args.imgsz % 32 != 0:
        print(
            f"{TAG} imgsz={args.imgsz} is not a multiple of 32 and would be "
            f"silently rewritten",
            file=sys.stderr,
        )
        return 1

    out_dir = args.out_dir or (REPO_ROOT / "models" / args.version)
    out_dir.mkdir(parents=True, exist_ok=True)

    from ultralytics import YOLO

    export_kwargs: dict = {"format": "saved_model", "imgsz": args.imgsz}
    if args.end2end:
        head = "end2end"
    else:
        # ultralytics refuses `nms=True` while the model still reports
        # end2end (exporter.py: "'nms=True' is not available for end2end
        # models"), so the head has to be switched off in the same call.
        head = "one2many+nms"
        export_kwargs.update(
            end2end=False, nms=True, conf=args.nms_conf, iou=args.nms_iou
        )

    print(f"{TAG} exporting SavedModel: {args.weights} @ {args.imgsz}")
    print(f"{TAG} head={head}" + ("" if args.end2end else
          f" conf={args.nms_conf} iou={args.nms_iou} (both baked in)"))
    model = YOLO(str(args.weights))
    saved_model_dir = Path(model.export(**export_kwargs))

    tflite_path = out_dir / "ecosort.tflite"
    print(f"{TAG} converting to LiteRT (w8a32) -> {tflite_path}")
    convert(saved_model_dir, tflite_path)

    interp = _load_interpreter(tflite_path)
    inp = interp.get_input_details()[0]
    out = interp.get_output_details()[0]
    in_shape = [int(x) for x in inp["shape"]]
    out_shape = [int(x) for x in out["shape"]]

    probe = probe_output(
        interp,
        args.imgsz,
        args.probe_image or _default_probe_image(),
        tflite_path=tflite_path,
    )
    coords = args.coords or probe.get("coords", "normalized")
    nms_required = args.nms_required or probe.get("nms_required", False)

    card = {
        "version": args.version,
        "classes_version": classes_version(),
        "trained_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "source_weights": str(args.weights),
        "input": {
            "shape": in_shape,
            "layout": _layout(in_shape),
            "dtype": str(inp["dtype"].__name__),
            "normalize": "x/255.0",
        },
        "output": {
            "shape": out_shape,
            "format": args.output_format,
            "coords": coords,
            "nms_required": bool(nms_required),
            "head": head,
            # Baked into the graph, not app-tunable. Recorded so the Android
            # side knows the model can never emit a box below conf_threshold,
            # and so 09_eval_heldout.py can score the head that actually shipped.
            "conf_threshold": None if args.end2end else args.nms_conf,
            "nms_iou": None if args.end2end else args.nms_iou,
            "probe": probe,
        },
        "classes": load_classes(),
        "quantize": "w8a32",
        "metrics": {"val_map50": None, "val_map50_95": None},
    }
    (out_dir / "model_card.json").write_text(
        json.dumps(card, indent=2) + "\n", encoding="utf-8", newline="\n"
    )

    labels = write_labels_txt(out_dir / "labels.txt")

    print(f"{TAG} handoff triple written to {out_dir}")
    print(f"{TAG}   input  {in_shape} {_layout(in_shape)} {inp['dtype'].__name__}")
    print(f"{TAG}   output {out_shape} format={args.output_format!r}")
    print(f"{TAG}   labels {labels}")
    print(f"{TAG} probed on {probe.get('probe_source', 'nothing')}:")
    print(
        f"{TAG}   coords={coords} (max |box| = "
        f"{probe.get('probe_coord_extent', '?')})"
    )
    if "nms_required" in probe:
        print(
            f"{TAG}   nms_required={nms_required} (worst same-class IoU among "
            f"{probe['probe_detections']} detections = {probe['probe_worst_iou']})"
        )
    else:
        print(
            f"{TAG}   nms_required={nms_required} NOT MEASURED -- the probe found "
            f"{probe.get('probe_detections', 0)} detection(s), too few to spot "
            f"duplicates. Re-run with --probe-image pointing at a frame the "
            f"model detects something in."
        )
    print(
        f"{TAG} NOTE: output.format is still human-supplied and is the one field "
        "nothing here verifies. Walk it through with the Android side."
    )
    print(
        f"{TAG} NOTE: metrics are null. Run 09_eval_heldout.py --write-card "
        f"{args.version} to fill them in, then commit."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
