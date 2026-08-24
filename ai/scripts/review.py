#!/usr/bin/env python3
"""Review every source's images in one place and record what to throw out.

The automated filters in label_map.yaml work on whole categories. This is for
the judgements only a person can make: a mislabelled object, a box around the
wrong thing, a photo that looks nothing like how the app will be used.

    python ai/scripts/review.py --build            # one dataset, all sources
    python ai/scripts/review.py --near-duplicates  # flag near-copies
    python ai/scripts/review.py --launch           # open it in the browser
    python ai/scripts/review.py --apply            # record what you tagged

In the app, select samples and press Ctrl+T to tag them `reject`. --apply then
writes their content hashes to ai/data/excluded_manual.txt, which is committed
to git and honoured by 06_merge_split.py. Hashes rather than filenames, so a
rejection survives re-downloading a source and reaches everyone else's clone.

The two exclusion lists are separate on purpose. --near-duplicates OVERWRITES
ai/data/excluded_duplicates.txt, because that list describes one clustering of
one library and has to be recomputed whenever the library grows. --apply only
ever appends to ai/data/excluded_manual.txt, because nothing can recompute a
person's judgement. Keeping both in one file meant refreshing the first
destroyed the second, which is exactly what happened on 2026-08-24.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort.integrity import (  # noqa: E402
    EXCLUDED_DUPLICATES_PATH,
    EXCLUDED_MANUAL_PATH,
    append_excluded_manual,
    format_raw_fingerprint,
    read_excluded_manual,
    sha256_of,
    source_fingerprints,
    write_excluded_duplicates,
)
from ecosort.merge import find_export_dirs  # noqa: E402
from ecosort.paths import ensure_fiftyone_env, load_paths  # noqa: E402

REVIEW_DATASET = "ecosort-review"
REJECT_TAG = "reject"
# Added by --near-duplicates. Named because they also have to be excluded
# when working out which source a sample came from.
KEEPER_TAG = "keeper"
DUPLICATE_TAG = "near_duplicate"


def build() -> int:
    """One dataset holding every exported image, tagged with its source."""
    ensure_fiftyone_env()
    import fiftyone as fo

    paths = load_paths()
    exports = find_export_dirs(paths.path("data_root") / "raw")
    if not exports:
        print("[07] no exports found; run the 01/02* fetchers first", file=sys.stderr)
        return 1

    if fo.dataset_exists(REVIEW_DATASET):
        fo.delete_dataset(REVIEW_DATASET)
    dataset = fo.Dataset(REVIEW_DATASET)
    dataset.persistent = True

    from ecosort.classes import load_classes

    classes = load_classes()
    total = 0
    for export in exports:
        # <data_root>/raw/<source>/<split> -> <source>
        source = export.parent.name
        part = fo.Dataset.from_dir(
            dataset_type=fo.types.YOLOv5Dataset,
            dataset_dir=str(export),
            split="val",
            classes=classes,
        )
        part.tag_samples(source)
        n = len(part)
        dataset.add_samples(part)
        part.delete()
        total += n
        print(f"[07]   {source:<16} {n:5d} images")

    # Carry hand-made rejections over so a second review session does not have
    # to re-find what the first one already threw out. Deliberately NOT the
    # duplicate list: --near-duplicates recomputes that from scratch, and
    # pre-tagging its previous answer would blur the two together again.
    already = read_excluded_manual()
    if already:
        marked = 0
        for sample in dataset.iter_samples(progress=True, autosave=True):
            if sha256_of(Path(sample.filepath)) in already:
                sample.tags = sorted(set(sample.tags) | {REJECT_TAG})
                marked += 1
        print(f"[07] pre-tagged {marked} images already in {EXCLUDED_MANUAL_PATH.name}")

    print(f"[07] built {REVIEW_DATASET}: {len(dataset)} images from {len(exports)} sources")
    return 0


def near_duplicates(threshold: float) -> int:
    """Find images that are near-copies of each other and tag them for review.

    merge.dedupe() already removes byte-identical images, and across the four
    sources it currently finds none. What a hash cannot see is the same photo
    re-encoded, resized or lightly augmented -- which is exactly what happens
    when one public dataset is a re-export of another. Training on both copies
    inflates the held-out score without the model having learnt anything.

    This embeds every image and clusters by distance, so those survive. It only
    tags; deciding what to throw out stays a human call, and --apply is what
    records it.
    """
    ensure_fiftyone_env()
    import fiftyone as fo
    import fiftyone.brain as fob

    if not fo.dataset_exists(REVIEW_DATASET):
        print(f"[07] {REVIEW_DATASET} does not exist; run --build first", file=sys.stderr)
        return 1

    dataset = fo.load_dataset(REVIEW_DATASET)
    print(f"[07] embedding {len(dataset)} images (first run downloads a model)")
    index = fob.compute_near_duplicates(dataset, threshold=threshold)

    dup_ids = index.duplicate_ids
    if not dup_ids:
        print(f"[07] no near-duplicates at threshold {threshold}")
        return 0

    # Report which source pairs are involved -- that is the question being
    # asked: is one of these datasets a re-export of another?
    # A second run finds this run's `keeper`/`near_duplicate` tags already on the
    # samples, and would read one of them as the source name.
    non_source = {REJECT_TAG, KEEPER_TAG, DUPLICATE_TAG}
    id_to_source = {}
    for sample in dataset.select(list(index.neighbors_map) + dup_ids).iter_samples():
        srcs = [t for t in sample.tags if t not in non_source]
        id_to_source[sample.id] = srcs[0] if srcs else "?"

    # Which sources the duplicate pairs span -- the question this function exists
    # to ask. It went unanswered for as long as `pairs` was declared and never
    # filled: the report below printed an empty list every run, which reads as
    # "no cross-source duplicates" rather than "nobody counted".
    pairs: dict[tuple[str, str], int] = {}
    for keeper_id, neighbours in index.neighbors_map.items():
        a = id_to_source.get(keeper_id, "?")
        for dup_id, _ in neighbours:
            b = id_to_source.get(dup_id, "?")
            key = (a, b) if a <= b else (b, a)
            pairs[key] = pairs.get(key, 0) + 1

    keeper_ids = list(index.neighbors_map.keys())
    dataset.select(keeper_ids).tag_samples(KEEPER_TAG)
    dataset.select(dup_ids).tag_samples(DUPLICATE_TAG)

    # Assign group IDs so pairs/clusters can be viewed together in the FiftyOne UI
    for group_idx, (keeper_id, neighbours) in enumerate(index.neighbors_map.items(), 1):
        group_name = f"dup_group_{group_idx:04d}"
        keeper_sample = dataset[keeper_id]
        keeper_sample["dup_group"] = group_name
        keeper_sample["is_keeper"] = True
        keeper_sample.save()
        for dup_id, dist in neighbours:
            dup_sample = dataset[dup_id]
            dup_sample["dup_group"] = group_name
            dup_sample["is_keeper"] = False
            dup_sample["dup_distance"] = round(float(dist), 4)
            dup_sample.save()

    # The derived list, rewritten rather than appended: see
    # integrity.write_excluded_duplicates for why that is the safe direction.
    # Every image, not just the rejected ones: the coverage stamp has to say
    # what was looked at, because the exclusions cannot. An image missing from
    # them was either kept on purpose or never examined, and 05_carve_heldout.py
    # has to be able to tell those apart before it trusts this list.
    print(f"[07] hashing {len(dataset)} images to stamp coverage ...", flush=True)
    hash_of = {
        sample.id: sha256_of(Path(sample.filepath))
        for sample in dataset.iter_samples(progress=True)
    }
    written = write_excluded_duplicates(
        [hash_of[i] for i in dup_ids if i in hash_of],
        covered=hash_of.values(),
        note=(
            f"{len(dup_ids)} near-duplicates in {len(keeper_ids)} clusters, "
            f"from {len(dataset)} images at threshold {threshold}.\n"
            f"One keeper survives per cluster, so this list cannot empty a "
            f"cluster out."
        ),
    )
    print(f"[07] tagged {len(keeper_ids)} keepers and {len(dup_ids)} near-duplicates across {len(keeper_ids)} groups")
    print(f"[07] wrote {written} hashes to {EXCLUDED_DUPLICATES_PATH}")
    print("[07] source pairs involved:")
    for (a, b), n in sorted(pairs.items(), key=lambda kv: -kv[1]):
        marker = "  <- across sources" if a != b else ""
        print(f"[07]   {a} / {b}: {n}{marker}")
    print("[07] In FiftyOne: filter by tags 'keeper' and 'near_duplicate', or sort by 'dup_group'")
    print(f"[07] to see each original image alongside its duplicates. Tag rejects as `{REJECT_TAG}`, then --apply")
    return 0


def launch(port: int) -> int:
    ensure_fiftyone_env()
    import fiftyone as fo

    if not fo.dataset_exists(REVIEW_DATASET):
        print(f"[07] {REVIEW_DATASET} does not exist; run --build first", file=sys.stderr)
        return 1
    dataset = fo.load_dataset(REVIEW_DATASET)
    print(f"[07] {len(dataset)} images. Open http://localhost:{port}")
    print(f"[07] select samples, Ctrl+T, tag them `{REJECT_TAG}`, then run --apply")
    # 0.0.0.0 so a browser on the Windows side of WSL can reach it.
    session = fo.launch_app(dataset, address="0.0.0.0", port=port)
    session.wait()
    return 0


def apply() -> int:
    ensure_fiftyone_env()
    import fiftyone as fo

    if not fo.dataset_exists(REVIEW_DATASET):
        print(f"[07] {REVIEW_DATASET} does not exist; run --build first", file=sys.stderr)
        return 1

    dataset = fo.load_dataset(REVIEW_DATASET)
    rejected = dataset.match_tags(REJECT_TAG)
    if not len(rejected):
        print(f"[07] nothing tagged `{REJECT_TAG}`")
        return 0

    by_source: dict[str, int] = {}
    hashes = []
    for sample in rejected.iter_samples(progress=True):
        hashes.append(sha256_of(Path(sample.filepath)))
        for tag in sample.tags:
            if tag != REJECT_TAG:
                by_source[tag] = by_source.get(tag, 0) + 1

    note = "rejected in review: " + ", ".join(
        f"{src} {n}" for src, n in sorted(by_source.items())
    )
    # Stamp the tree these judgements were made against. A rejection is a hash
    # of specific bytes, and re-running a fetcher does not guarantee the same
    # bytes back -- without this, a judgement that stopped matching would be
    # indistinguishable from an image nobody ever looked at.
    raw_root = load_paths().path("data_root") / "raw"
    print(f"[07] fingerprinting {raw_root} ...", flush=True)
    note += "\n" + format_raw_fingerprint(
        source_fingerprints(find_export_dirs(raw_root))
    )
    added = append_excluded_manual(hashes, note=note)
    print(f"[07] {len(hashes)} tagged, {added} newly added to {EXCLUDED_MANUAL_PATH}")
    print(f"[07] {note}")
    print(f"[07] commit {EXCLUDED_MANUAL_PATH.name}, then re-run 06_merge_split.py")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument("--build", action="store_true", help="rebuild the review dataset")
    g.add_argument("--launch", action="store_true", help="open the FiftyOne app")
    g.add_argument(
        "--apply",
        action="store_true",
        help="append tagged rejects to excluded_manual.txt",
    )
    g.add_argument(
        "--near-duplicates",
        action="store_true",
        help="cluster the library and rewrite excluded_duplicates.txt",
    )
    ap.add_argument("--port", type=int, default=5151)
    ap.add_argument(
        "--threshold",
        type=float,
        default=0.2,
        help="near-duplicate distance; 0.1-0.25 is the useful range, lower is stricter",
    )
    args = ap.parse_args()

    if args.build:
        return build()
    if args.near_duplicates:
        return near_duplicates(args.threshold)
    if args.launch:
        return launch(args.port)
    return apply()


if __name__ == "__main__":
    raise SystemExit(main())
