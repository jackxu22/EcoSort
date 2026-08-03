#!/usr/bin/env python3
"""Fetch the relevant COCO 2017 classes and map them to EcoSort's 5 classes."""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort.paths import load_paths  # noqa: E402
from ecosort.sources import coco  # noqa: E402


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--split", default="train", choices=["train", "validation"])
    ap.add_argument("--max-samples", type=int, default=None)
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument(
        "--out", type=Path, default=None, help="override raw.coco from paths.yaml"
    )
    args = ap.parse_args()

    out_dir = args.out or load_paths().path("raw", "coco")
    print(f"[02] COCO 2017 / {args.split} -> {out_dir}")

    exported = coco.fetch(
        out_dir=out_dir,
        split=args.split,
        max_samples=args.max_samples,
        seed=args.seed,
    )
    print(f"[02] done: {exported}")
    print(
        "[02] NOTE: the cup->paper mapping is questionable (ceramic mugs are "
        "not one of our 5 classes). See the TODO in configs/label_map.yaml."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
