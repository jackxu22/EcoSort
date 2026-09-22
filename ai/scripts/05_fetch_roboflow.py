#!/usr/bin/env python3
"""Import a Roboflow export into raw/, resizing on the way in.

One script for every Roboflow project; --source picks which. The projects are
listed, with what is specific to each, in EXPORTS in ecosort/sources/roboflow.py.

    roboflow          ai-smart-recycling-assitant (the default)
    roboflow_plastic  plastic-jsgxs-b58ov

This script does not download anything. Get the export first, and unzip it
into <data_root>/zoo/<source>/ -- the directory holding data.yaml, one level
down. Then probe it before importing, because the import refuses to run
without the novelty file the probe writes:

    python ai/scripts/probe_source.py <source> --write
    python ai/scripts/05_fetch_roboflow.py --source <source> --dry-run
    python ai/scripts/05_fetch_roboflow.py --source <source>

Unlike 01-04 this does not go through FiftyOne, and it resizes as it writes.
Both are deliberate and both are explained in ecosort/sources/roboflow.py --
in short, the archive does not fit in RAM at full size, and the resize has to
happen after the novelty lookup, because resizing changes the hash it is
keyed on.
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
        "--source",
        default="roboflow",
        choices=sorted(roboflow.EXPORTS),
        help="which Roboflow project to import",
    )
    ap.add_argument(
        "--dry-run",
        action="store_true",
        help="report the funnel and write nothing, to check the mapping first",
    )
    args = ap.parse_args()

    export = roboflow.EXPORTS[args.source]
    out_dir = _fetch_cli.out_dir(args, export.source)
    print(f"{TAG} {export.workspace} -> {out_dir}")
    print(f"{TAG} longest edge capped at {roboflow.MAX_SIDE}px")

    roboflow.fetch(
        out_dir=out_dir,
        split=args.split,
        max_samples=args.max_samples,
        seed=args.seed,
        dry_run=args.dry_run,
        source=export.source,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
