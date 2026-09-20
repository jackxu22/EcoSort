#!/usr/bin/env python3
"""Fetch dmedhi/garbage-image-classification-detection and map it to our classes.

CC-BY-4.0, 3094 train rows of 640x640 tabletop photos with material-level
classes. It exists in the pipeline to cover glass, which TACO barely has (83
annotations against 736 here), and because its domain -- a single object
photographed close up -- is nearer to how EcoSort will actually be used.

Public Hugging Face parquet files download anonymously, so unlike Kaggle and
Roboflow this needs no credentials and no manual download. It and
01_fetch_openimages.py are the only two sources `make data` can reproduce on
its own.

    python ai/scripts/03_fetch_hf_garbage.py --max-samples 200
    python ai/scripts/03_fetch_hf_garbage.py
"""

from __future__ import annotations

import _bootstrap
import _fetch_cli

from ecosort.sources import hf_garbage

TAG = _bootstrap.tag(__file__)


def main() -> int:
    args = _fetch_cli.parser(
        __doc__, split_choices=["train", "validation"]
    ).parse_args()

    out_dir = _fetch_cli.out_dir(args, hf_garbage.SOURCE)
    print(f"{TAG} {hf_garbage.REPO} -> {out_dir}")

    exported = hf_garbage.fetch(
        out_dir=out_dir,
        split=args.split,
        max_samples=args.max_samples,
        seed=args.seed,
    )
    print(f"{TAG} done: {exported}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
