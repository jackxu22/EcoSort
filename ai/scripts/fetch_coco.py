#!/usr/bin/env python3
"""Fetch the relevant COCO 2017 classes and map them to EcoSort's classes.

Unnumbered on purpose: COCO is `enabled: false` in label_map.yaml, so it is not
a step in the pipeline and `make data` does not run it. `make data-coco` runs
it alone.

It is kept rather than deleted because COCO's `cup` mixes ceramic, glass, paper
and plastic, and pulling the usable part out of it by hand -- the per-image
review pattern the Roboflow source already has machinery for -- is still a
realistic way to add data. See docs/decisions/0002-label-mapping.md.
"""

from __future__ import annotations

import _bootstrap
import _fetch_cli

from ecosort.sources import coco

TAG = _bootstrap.tag(__file__)


def main() -> int:
    args = _fetch_cli.parser(
        __doc__, split_choices=["train", "validation"]
    ).parse_args()

    out_dir = _fetch_cli.out_dir(args, coco.SOURCE)
    print(f"{TAG} COCO 2017 / {args.split} -> {out_dir}")

    exported = coco.fetch(
        out_dir=out_dir,
        split=args.split,
        max_samples=args.max_samples,
        seed=args.seed,
    )
    print(f"{TAG} done: {exported}")
    print(
        f"{TAG} NOTE: this source is shape-labelled, which is why it is "
        f"disabled. Anything imported from it needs reviewing by eye, not "
        f"mapping by name. See docs/decisions/0002-label-mapping.md."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
