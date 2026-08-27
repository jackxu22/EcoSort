#!/usr/bin/env python3
"""Fetch TACO (Trash Annotations in Context) and map it to EcoSort's classes.

TACO is here because its taxonomy is material-aware where Open Images' is not:
`Glass bottle` and `Clear plastic bottle` are separate categories, so a single
source label never has to be split by eye afterwards. Open Images' `Bottle` did
-- roughly half of them were glass -- which is why 0002 stopped mapping it and
why plastic_bottle and glass_bottle are fed from here, Drinking Waste and the
HF set instead.

Licence: MIT (annotations). Images are hosted on Flickr and fetched from the
URLs in the annotations; see configs/label_map.yaml for the category mapping.

    python ai/scripts/02_fetch_taco.py --max-samples 100   # try it out
    python ai/scripts/02_fetch_taco.py                     # everything
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort.paths import load_paths  # noqa: E402
from ecosort.sources import taco  # noqa: E402


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument(
        "--split",
        default="train",
        help="directory label only -- TACO ships no official split, and the "
        "train/val cut is made later by 07_merge_split.py",
    )
    ap.add_argument(
        "--max-samples",
        type=int,
        default=None,
        help="cap the image count. Omit for all of TACO (~1500 images).",
    )
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument(
        "--out",
        type=Path,
        default=None,
        help="defaults to <data_root>/raw/taco",
    )
    args = ap.parse_args()

    out_dir = args.out or (load_paths().path("data_root") / "raw" / "taco")
    print(f"[02b] TACO -> {out_dir}")

    exported = taco.fetch(
        out_dir=out_dir,
        split=args.split,
        max_samples=args.max_samples,
        seed=args.seed,
    )
    print(f"[02b] done: {exported}")
    print(
        "[02b] NOTE: TACO has only 8 `Food waste` annotations, so it cannot "
        "supply the organic class. See the notes at the bottom of "
        "configs/label_map.yaml."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
