#!/usr/bin/env python3
"""Fetch the relevant Open Images V7 classes and map them to EcoSort's classes.

`Bottle` is no longer mapped -- 0002 settled that by taking the
material-ambiguous classes off this source entirely. `Box` is the one that
survived, and it is the open question in the project: it supplies 3,917 of
cardboard_box's 4,256 training boxes, and that class has been the largest and
among the worst-scoring through every round since. To look at a sample before
changing it:
    python ai/scripts/01_fetch_openimages.py --split validation --max-samples 200
    fiftyone app launch
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort.paths import load_paths  # noqa: E402
from ecosort.sources import openimages  # noqa: E402


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--split", default="train", choices=["train", "validation", "test"])
    ap.add_argument(
        "--max-samples",
        type=int,
        default=None,
        help="cap the sample count. Omit for the full split (large -- start "
        "with 200 for the visual check)",
    )
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument(
        "--out", type=Path, default=None, help="override raw.openimages from paths.yaml"
    )
    args = ap.parse_args()

    out_dir = args.out or load_paths().path("raw", "openimages")
    print(f"[01] Open Images V7 / {args.split} -> {out_dir}")

    exported = openimages.fetch(
        out_dir=out_dir,
        split=args.split,
        max_samples=args.max_samples,
        seed=args.seed,
    )
    print(f"[01] done: {exported}")
    print(
        "[01] NOTE: `Box` is the one shape-labelled mapping left in the "
        "dataset, and it supplies most of cardboard_box. See "
        "docs/decisions/0002-label-mapping.md."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
