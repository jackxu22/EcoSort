"""The command line every fetch script shares.

The six fetchers do genuinely different things in the middle -- one reads the
FiftyOne zoo, one a parquet, one a directory a human downloaded -- but they all
take the same four options and all resolve their output directory the same way.
That part was copied six times and had already drifted twice by 2026-09-21:
two scripts resolved `--out` differently from the other four, and every one of
them printed a hardcoded tag that no longer matched its own filename.

What is NOT here, on purpose: the banner and the closing notes. Those carry
what is specific about a source -- which mapping is shaky, what has to be
downloaded by hand first -- and folding them into a shared runner would turn
this into a configuration language and move that knowledge away from the
script it describes.
"""

from __future__ import annotations

import argparse
from pathlib import Path

import _bootstrap  # noqa: F401  -- puts ecosort on sys.path

from ecosort.paths import load_paths


def parser(
    doc: str | None,
    *,
    split_choices: list[str] | None = None,
    default_split: str = "train",
) -> argparse.ArgumentParser:
    """An ArgumentParser carrying the four options every fetcher accepts.

    `split_choices` constrains --split for the sources that publish named
    splits. TACO, Drinking Waste and Roboflow ship one undivided set, so for
    them --split only names the output directory and anything goes; the
    train/val cut is made later, by 07_merge_split.py.
    """
    # Raw, so the docstring's command examples and tables survive --help
    # instead of being reflowed into one paragraph.
    ap = argparse.ArgumentParser(
        description=doc, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    if split_choices:
        ap.add_argument("--split", default=default_split, choices=split_choices)
    else:
        ap.add_argument("--split", default=default_split)
    ap.add_argument(
        "--max-samples",
        type=int,
        default=None,
        help="cap the image count. Omit for everything the source has.",
    )
    ap.add_argument(
        "--seed",
        type=int,
        default=0,
        help="seed for the sampling --max-samples does; ignored without it.",
    )
    ap.add_argument(
        "--out",
        type=Path,
        default=None,
        help="export directory. Defaults to <data_root>/raw/<source>.",
    )
    return ap


def out_dir(args: argparse.Namespace, source: str) -> Path:
    """Where this source exports to.

    `--out` wins; then a `raw.<source>` entry in paths.yaml if there is one;
    then `<data_root>/raw/<source>`.

    The middle case is a leftover. paths.yaml carries explicit `raw:` entries
    for openimages and coco only, from when those were the only two sources,
    and both point exactly where the default would have put them anyway. It is
    honoured rather than dropped because someone's paths.yaml may not, but a
    new source does not need an entry and should not be given one.
    """
    if args.out:
        return Path(args.out)
    paths = load_paths()
    configured = (paths.get("raw") or {}).get(source)
    if configured:
        return Path(str(configured)).expanduser()
    return paths.path("data_root") / "raw" / source
