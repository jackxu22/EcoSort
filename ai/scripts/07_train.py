#!/usr/bin/env python3
"""Train YOLO26-n. Params come from configs/train_yolo26n.yaml, paths from paths.yaml.

    python ai/scripts/07_train.py
    python ai/scripts/07_train.py --set epochs=5 batch=32     # one-off override
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort.paths import load_paths  # noqa: E402

CONFIG = Path(__file__).resolve().parents[1] / "configs" / "train_yolo26n.yaml"


def _coerce(text: str):
    """Turn the "5" in "epochs=5" into an appropriately typed value."""
    for caster in (int, float):
        try:
            return caster(text)
        except ValueError:
            pass
    lowered = text.lower()
    if lowered in ("true", "false"):
        return lowered == "true"
    return text


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--config", type=Path, default=CONFIG)
    ap.add_argument(
        "--set",
        nargs="*",
        default=[],
        metavar="KEY=VALUE",
        help="one-off training param overrides. Lasting changes belong in the "
        "config file and must be committed, otherwise nobody knows what you "
        "actually trained.",
    )
    args = ap.parse_args()

    from ultralytics import YOLO

    cfg = yaml.safe_load(args.config.read_text(encoding="utf-8-sig")) or {}
    paths = load_paths()

    # data / project are machine-specific absolute paths and stay out of the config
    dataset_yaml = paths.path("dataset") / "dataset.yaml"
    if not dataset_yaml.exists():
        print(f"[04] {dataset_yaml} not found; run `make data` first", file=sys.stderr)
        return 1
    cfg["data"] = str(dataset_yaml)
    cfg["project"] = str(paths.path("runs_root"))

    for item in args.set:
        if "=" not in item:
            print(f"[04] --set expects KEY=VALUE, got {item!r}", file=sys.stderr)
            return 1
        key, value = item.split("=", 1)
        cfg[key] = _coerce(value)

    model_name = cfg.pop("model")
    if cfg.get("imgsz", 0) % 32 != 0:
        # Not pedantry: Ultralytics rounds silently, so you would believe you
        # trained at 322 when you did not.
        print(
            f"[04] imgsz={cfg['imgsz']} is not a multiple of 32 and would be "
            f"silently rewritten. See "
            f"docs/decisions/0001-model-and-quantization.md",
            file=sys.stderr,
        )
        return 1

    print(f"[04] model={model_name}")
    print(f"[04] data={cfg['data']}")
    print(f"[04] imgsz={cfg['imgsz']} batch={cfg['batch']} cache={cfg.get('cache')}")

    model = YOLO(model_name)
    results = model.train(**cfg)
    print(f"[04] done, output in {results.save_dir}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
