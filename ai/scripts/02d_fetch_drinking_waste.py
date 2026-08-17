#!/usr/bin/env python3
"""Convert the downloaded Drinking Waste archive into an EcoSort YOLOv5 export.

Download it first -- this needs a Kaggle login, so it is a separate step:

    kaggle auth login          # OAuth, caches credentials locally
    kaggle datasets download arkadiyhacks/drinking-waste-classification \\
        --unzip -p <data_root>/zoo/drinking_waste

Then:

    python ai/scripts/02d_fetch_drinking_waste.py
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort.paths import load_paths  # noqa: E402
from ecosort.sources import drinking_waste  # noqa: E402


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--split", default="train")
    ap.add_argument("--max-samples", type=int, default=None)
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument(
        "--out", type=Path, default=None, help="defaults to <data_root>/raw/drinking_waste"
    )
    args = ap.parse_args()

    out_dir = args.out or (load_paths().path("data_root") / "raw" / "drinking_waste")
    print(f"[02d] {drinking_waste.KAGGLE_REF} -> {out_dir}")

    exported = drinking_waste.fetch(
        out_dir=out_dir,
        split=args.split,
        max_samples=args.max_samples,
        seed=args.seed,
    )
    print(f"[02d] done: {exported}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
