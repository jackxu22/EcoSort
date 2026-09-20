#!/usr/bin/env python3
"""Import the Roboflow export into raw/, resizing on the way in.

This script does not download anything. Get the export first -- 16.5 GB
unpacked, so it is a separate step:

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
"""

from __future__ import annotations

import _bootstrap
import _fetch_cli

from ecosort.sources import roboflow

TAG = _bootstrap.tag(__file__)


def main() -> int:
    # The export ships train/valid/test but they are imported as one set, so
    # --split only names the output directory; the train/val cut is made later
    # by 07_merge_split.py.
    ap = _fetch_cli.parser(__doc__)
    ap.add_argument(
        "--dry-run",
        action="store_true",
        help="report the funnel and write nothing, to check the mapping first",
    )
    args = ap.parse_args()

    out_dir = _fetch_cli.out_dir(args, roboflow.SOURCE)
    print(f"{TAG} {roboflow.WORKSPACE} -> {out_dir}")
    print(f"{TAG} longest edge capped at {roboflow.MAX_SIDE}px")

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
