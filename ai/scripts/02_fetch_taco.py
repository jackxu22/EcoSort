#!/usr/bin/env python3
"""Fetch TACO (Trash Annotations in Context) and map it to EcoSort's classes.

TACO is here because its taxonomy is material-aware where Open Images' is not:
`Glass bottle` and `Clear plastic bottle` are separate categories, so a single
source label never has to be split by eye afterwards. Open Images' `Bottle` did
-- roughly half of them were glass -- which is why 0002 stopped mapping it and
why plastic_bottle and glass_bottle are fed from here, Drinking Waste and the
HF set instead.

Licence: MIT (annotations). Images are hosted on Flickr and fetched from the
URLs in the annotations, so this source decays as those links rot; see
configs/label_map.yaml for the category mapping.

    python ai/scripts/02_fetch_taco.py --max-samples 100   # try it out
    python ai/scripts/02_fetch_taco.py                     # everything
"""

from __future__ import annotations

import _bootstrap
import _fetch_cli

from ecosort.sources import taco

TAG = _bootstrap.tag(__file__)


def main() -> int:
    # TACO ships no official split, so --split only names the output
    # directory; the train/val cut is made later by 07_merge_split.py.
    args = _fetch_cli.parser(__doc__).parse_args()

    out_dir = _fetch_cli.out_dir(args, taco.SOURCE)
    print(f"{TAG} TACO -> {out_dir}")

    exported = taco.fetch(
        out_dir=out_dir,
        split=args.split,
        max_samples=args.max_samples,
        seed=args.seed,
    )
    print(f"{TAG} done: {exported}")
    print(
        f"{TAG} NOTE: TACO has only 8 `Food waste` annotations, so it cannot "
        f"supply the organic class. See the notes at the bottom of "
        f"configs/label_map.yaml."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
