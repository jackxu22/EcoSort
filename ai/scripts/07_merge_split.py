#!/usr/bin/env python3
"""Merge the sources, dedupe, split train/val, write ultralytics' dataset.yaml.

The leakage check runs BEFORE anything is written to disk and raises on any
overlap. Do not add a --force style escape hatch: a check that can be skipped
is not a check.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort import merge  # noqa: E402
from ecosort.sources import load_label_map  # noqa: E402
from ecosort.integrity import IMAGE_SUFFIXES, MANIFEST_PATH, write_manifest  # noqa: E402
from ecosort.paths import load_paths  # noqa: E402


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--val-frac", type=float, default=0.1)
    ap.add_argument("--manifest", type=Path, default=MANIFEST_PATH)
    ap.add_argument(
        "--rebuild-test-manifest",
        action="store_true",
        help="recompute the held-out test set's hashes, write the manifest, and "
        "exit. Only for when the test set itself changes; commit that change "
        "separately with a justification.",
    )
    args = ap.parse_args()

    paths = load_paths()
    test_images = paths.path("test_images")

    if args.rebuild_test_manifest:
        if not test_images.is_dir():
            print(f"[03] test set directory not found: {test_images}", file=sys.stderr)
            return 1
        files = [
            p
            for p in sorted(test_images.rglob("*"))
            if p.suffix.lower() in IMAGE_SUFFIXES
        ]
        count = write_manifest(files, args.manifest, note=f"source dir: {test_images}")
        print(f"[03] recorded {count} held-out test images -> {args.manifest}")
        print(
            "[03] Commit this change on its own and explain in the message why "
            "the test set changed."
        )
        return 0

    raw_dirs = merge.find_export_dirs(paths.path("data_root") / "raw")
    if not raw_dirs:
        print("[03] no exports found under <data_root>/raw; run 01/02/02b first",
              file=sys.stderr)
        return 1

    dataset_dir = paths.path("dataset")
    print(f"[03] merging {len(raw_dirs)} export(s) -> {dataset_dir}")
    for d in raw_dirs:
        print(f"[03]   {d}")

    stats = merge.build(
        raw_dirs=raw_dirs,
        dataset_dir=dataset_dir,
        test_images=test_images if test_images.is_dir() else None,
        manifest=args.manifest,
        val_frac=args.val_frac,
        class_caps=load_label_map().class_caps,
    )

    print(
        f"[03] collected {stats['collected']}, dropped "
        f"{stats['duplicates_dropped']} duplicate(s), "
        f"{stats['excluded_duplicates']} near-duplicate, "
        f"{stats['excluded_manual']} manually excluded, "
        f"{stats['held_out_removed']} held out, "
        f"train={stats['train']} val={stats['val']}"
    )
    for line in stats.get("raw_drift", []):
        print(f"[03] WARNING: raw/ has changed since the last manual review -- {line}")
    if stats.get("raw_drift"):
        print(
            "[03] Hand-made exclusions are hashes of specific bytes. Any that no "
            "longer match are silently back in the training set; re-review those "
            "sources, or restore the tree the judgements were made against."
        )

    stale = stats.get("excluded_held_out", [])
    if stale:
        print(
            f"[03] WARNING: {len(stale)} held-out image(s) are in an exclusion "
            f"list, and this merge cannot act on that."
        )
        print(
            "[03] The held-out tree is a copy carved before those judgements "
            "existed, and nothing here writes to it -- so those images are "
            "still under <data_root>/test and 09_eval_heldout.py will still "
            "score them."
        )
        print(
            "[03] Re-carve once the review is finished (`make carve`), which "
            "draws a fresh set from the cleaned library. Patching test/ by hand "
            "works too, but shrinks the set and can push a class under the "
            "measurable threshold."
        )

    for name, (was, now) in sorted(stats.get("capped", {}).items()):
        print(f"[03] capped {name}: {was} -> {now} boxes")
    print(f"[03] dataset.yaml -> {dataset_dir / 'dataset.yaml'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
