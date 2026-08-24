#!/usr/bin/env python3
"""Import the Roboflow export into raw/, resizing on the way in.

Download it first -- the zip is 16.5 GB unpacked, so it is a separate step:

    https://universe.roboflow.com/goeys-workspace/ai-smart-recycling-assitant
    unzip it into <data_root>/zoo/roboflow/

Then:

    python ai/scripts/05_fetch_roboflow.py --dry-run   # funnel only, no writes
    python ai/scripts/05_fetch_roboflow.py             # import

Unlike 01-04 this does not go through FiftyOne, and it resizes as it writes.
Both are deliberate and both are explained in ecosort/sources/roboflow.py --
in short, the archive does not fit in RAM at full size, and the resize has to
happen in the same pass that reads the verdicts, because resizing changes the
hash the verdicts are keyed on.

Output is prefixed `[roboflow]` rather than `[05]`. The bracketed numbers in
this directory are a fossil of an older numbering -- 10_export_litert.py still
prints `[05]` -- so a new script taking `[05]` would collide with it.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort.paths import load_paths  # noqa: E402
from ecosort.sources import roboflow  # noqa: E402


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--split", default="train")
    ap.add_argument("--max-samples", type=int, default=None)
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument(
        "--dry-run",
        action="store_true",
        help="report the funnel and write nothing, to check the mapping first",
    )
    ap.add_argument(
        "--out", type=Path, default=None, help="defaults to <data_root>/raw/roboflow"
    )
    args = ap.parse_args()

    out_dir = args.out or (load_paths().path("data_root") / "raw" / roboflow.SOURCE)
    print(f"[roboflow] {roboflow.WORKSPACE} -> {out_dir}")
    print(f"[roboflow] longest edge capped at {roboflow.MAX_SIDE}px")

    roboflow.fetch(
        out_dir=out_dir,
        split=args.split,
        max_samples=args.max_samples,
        seed=args.seed,
        dry_run=args.dry_run,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
