#!/usr/bin/env python3
"""Fetch the relevant Open Images V7 classes and map them to EcoSort's classes.

`Bottle` is no longer mapped -- 0002 settled that by taking the
material-ambiguous classes off this source entirely. `Box` is the one that
survived, and it is the open question in the project: it supplies most of
cardboard_box, and that class has been the largest and among the worst-scoring
through every round since. Read the current share out of README.md rather than
from here; it has moved every round.

To look at a sample before changing it:

    python ai/scripts/01_fetch_openimages.py --split validation --max-samples 200
    fiftyone app launch
"""

from __future__ import annotations

import _bootstrap
import _fetch_cli

from ecosort.sources import openimages

TAG = _bootstrap.tag(__file__)

# Not openimages.SOURCE. That is this source's key in label_map.yaml,
# `openimages_v7`, and it is the one source whose key and directory name
# differ -- raw/openimages_v7 would be invisible to a merge looking for
# raw/openimages.
DIRNAME = "openimages"


def main() -> int:
    args = _fetch_cli.parser(
        __doc__, split_choices=["train", "validation", "test"]
    ).parse_args()

    out_dir = _fetch_cli.out_dir(args, DIRNAME)
    print(f"{TAG} Open Images V7 / {args.split} -> {out_dir}")

    exported = openimages.fetch(
        out_dir=out_dir,
        split=args.split,
        max_samples=args.max_samples,
        seed=args.seed,
    )
    print(f"{TAG} done: {exported}")
    print(
        f"{TAG} NOTE: `Box` is the one shape-labelled mapping left in the "
        f"dataset, and it supplies most of cardboard_box. See "
        f"docs/decisions/0002-label-mapping.md."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
