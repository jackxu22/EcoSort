#!/usr/bin/env python3
"""Export a trained .pt to LiteRT (.tflite) and generate model_card.json.

The input/output spec in the model card is READ BACK OUT OF the exported
.tflite, not copied from a template. That is the whole point of the models/
contract: nobody remembers whether the export chain (ONNX -> onnx2tf -> TFLite)
ends up NCHW or NHWC, and guessing wrong means the app draws garbage boxes. So
we do not guess -- we ask the interpreter.

Must run in the export venv (~/ecosort-venv-export): the training and export
dependency sets conflict.
"""

from __future__ import annotations

import argparse
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort.classes import classes_version, load_classes, write_labels_txt  # noqa: E402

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
        help="the model does not include NMS; the app must run it itself",
    )
    args = ap.parse_args()

    if args.imgsz % 32 != 0:
        print(
            f"[05] imgsz={args.imgsz} is not a multiple of 32 and would be "
            f"silently rewritten",
            file=sys.stderr,
        )
        return 1

    out_dir = args.out_dir or (REPO_ROOT / "models" / args.version)
    out_dir.mkdir(parents=True, exist_ok=True)

    from ultralytics import YOLO

    print(f"[05] exporting SavedModel: {args.weights} @ {args.imgsz}")
    model = YOLO(str(args.weights))
    saved_model_dir = Path(model.export(format="saved_model", imgsz=args.imgsz))

    tflite_path = out_dir / "ecosort.tflite"
    print(f"[05] converting to LiteRT (w8a32) -> {tflite_path}")
    convert(saved_model_dir, tflite_path)

    interp = _load_interpreter(tflite_path)
    inp = interp.get_input_details()[0]
    out = interp.get_output_details()[0]
    in_shape = [int(x) for x in inp["shape"]]
    out_shape = [int(x) for x in out["shape"]]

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
            "coords": "normalized",
            "nms_required": bool(args.nms_required),
        },
        "classes": load_classes(),
        "quantize": "w8a32",
        "metrics": {"val_map50": None, "val_map50_95": None},
    }
    (out_dir / "model_card.json").write_text(
        json.dumps(card, indent=2) + "\n", encoding="utf-8", newline="\n"
    )

    labels = write_labels_txt(out_dir / "labels.txt")

    print(f"[05] handoff triple written to {out_dir}")
    print(f"[05]   input  {in_shape} {_layout(in_shape)} {inp['dtype'].__name__}")
    print(f"[05]   output {out_shape} format={args.output_format!r}")
    print(f"[05]   labels {labels}")
    print(
        "[05] NOTE: output.format and coords are human-supplied. Walk through "
        "them with the Android side before handing this over."
    )
    print("[05] NOTE: metrics are still null. Fill them in after val, then commit.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
