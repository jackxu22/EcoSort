#!/usr/bin/env python3
"""Fetch dmedhi/garbage-image-classification-detection and map it to our 5 classes.

CC-BY-4.0, 3094 train rows of 640x640 tabletop photos with material-level
classes. It exists in the pipeline to cover glass, which TACO barely has (83
annotations against 736 here), and because its domain -- a single object
photographed close up -- is nearer to how EcoSort will actually be used.

Public Hugging Face parquet files download anonymously, so unlike Kaggle and
Roboflow this needs no API key.

    python ai/scripts/02c_fetch_hf_garbage.py --max-samples 200
    python ai/scripts/02c_fetch_hf_garbage.py
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort.paths import load_paths  # noqa: E402
from ecosort.sources import hf_garbage  # noqa: E402


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--split", default="train", choices=["train", "validation"])
    ap.add_argument("--max-samples", type=int, default=None)
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument(
        "--out", type=Path, default=None, help="defaults to <data_root>/raw/hf_garbage"
    )
    args = ap.parse_args()

    out_dir = args.out or (load_paths().path("data_root") / "raw" / "hf_garbage")
    print(f"[02c] {hf_garbage.REPO} -> {out_dir}")

    exported = hf_garbage.fetch(
        out_dir=out_dir,
        split=args.split,
        max_samples=args.max_samples,
        seed=args.seed,
    )
    print(f"[02c] done: {exported}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
