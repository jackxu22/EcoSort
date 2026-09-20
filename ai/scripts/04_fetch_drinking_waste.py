#!/usr/bin/env python3
"""Convert the downloaded Drinking Waste archive into an EcoSort YOLOv5 export.

This script does not download anything. Kaggle needs a login, so the download
is a separate step and the source module raises with these two lines if the
archive is not already unpacked:

    kaggle auth login          # OAuth, caches credentials locally
    kaggle datasets download arkadiyhacks/drinking-waste-classification \\
        --unzip -p <data_root>/zoo/drinking_waste

Then:

    python ai/scripts/04_fetch_drinking_waste.py
"""

from __future__ import annotations

import _bootstrap
import _fetch_cli

from ecosort.sources import drinking_waste

TAG = _bootstrap.tag(__file__)


def main() -> int:
    # The archive is one undivided set, so --split only names the output
    # directory; the train/val cut is made later by 07_merge_split.py.
    args = _fetch_cli.parser(__doc__).parse_args()

    out_dir = _fetch_cli.out_dir(args, drinking_waste.SOURCE)
    print(f"{TAG} {drinking_waste.KAGGLE_REF} -> {out_dir}")

    exported = drinking_waste.fetch(
        out_dir=out_dir,
        split=args.split,
        max_samples=args.max_samples,
        seed=args.seed,
    )
    print(f"{TAG} done: {exported}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
