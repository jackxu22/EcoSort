#!/usr/bin/env python3
"""Review every source's images in one place and record what to throw out.

The automated filters in label_map.yaml work on whole categories. This is for
the judgements only a person can make: a mislabelled object, a box around the
wrong thing, a photo that looks nothing like how the app will be used.

In the order a round actually runs:

    python ai/scripts/review.py --build            # one dataset, all sources
    python ai/scripts/review.py --near-duplicates  # flag near-copies (GPU)
    python ai/scripts/review.py --launch           # open it in the browser
    python ai/scripts/review.py --relabel          # class tags -> relabel.txt
    python ai/scripts/review.py --apply            # record what you rejected

Review before you carve, never after. The held-out tree is a copy the merge
never writes to, so a rejection made after a carve reaches the training set and
nothing else, and the eval keeps scoring the image it was meant to remove.

In the app, select samples and press Ctrl+T to tag them `reject`. --apply then
writes their content hashes to ai/data/excluded_manual.txt, which is committed
to git and honoured by 07_merge_split.py. Hashes rather than filenames, so a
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

import _bootstrap

from ecosort.integrity import (
    EXCLUDED_DUPLICATES_PATH,
    EXCLUDED_MANUAL_PATH,
    RELABEL_PATH,
    append_excluded_manual,
    format_raw_fingerprint,
    read_excluded_manual,
    merge_relabels,
    read_relabels,
    sha256_of,
    source_fingerprints,
    write_excluded_duplicates,
)
from ecosort.merge import apply_relabels, collect_pairs, find_export_dirs
from ecosort.paths import ensure_fiftyone_env, load_paths

TAG = _bootstrap.tag(__file__)

REVIEW_DATASET = "ecosort-review"
REJECT_TAG = "reject"

# Shorthand a reviewer types in the app -> the EcoSort class it means. A tag
# that is already a class name needs no entry; this is only for the ones that
# are quicker to type than the real name.
RELABEL_ALIASES = {
    "plastic_container": "plastic_food_container",
    "aluminium_can": "aluminum_can",
}

# Tags that structure the review rather than instructing it. Anything outside
# this set and outside the class list is a typo, and --relabel says so rather
# than silently ignoring it.
STRUCTURAL_TAGS = {
    REJECT_TAG,
    "keeper",
    "near_duplicate",
    "in_train",
    "in_val",
    "heldout",
    "dropped_capped",
    "dropped_duplicate",
    "dropped_manual",
}
# Added by --near-duplicates. Named because they also have to be excluded
# when working out which source a sample came from.
KEEPER_TAG = "keeper"
DUPLICATE_TAG = "near_duplicate"


def refresh_export_class_lists(exports: list[Path], classes: list[str]) -> None:
    """Rewrite each export's dataset.yaml `names` to the current class list.

    FiftyOne's YOLOv5 importer IGNORES the `classes=` argument -- it prints
    "Ignoring unsupported parameter 'classes'" and reads the names out of the
    export's own dataset.yaml instead. Those files are written once, by the
    fetcher that produced the export, so they freeze the class list of the day.

    When classes.yaml grew from 13 to 18 the four FiftyOne-exported sources kept
    their 13-name lists. Nothing noticed until a relabel moved boxes in
    hf_garbage to id 13, which its own yaml could not name, and the app started
    showing a bare "13" beside real class names.

    Harmless to training -- the merge reads label files and never opens these --
    but it makes the review tool lie about what it is showing, and --relabel
    reads the class off the sample, so it would derive a rule named "13".

    Refreshed here rather than by re-running four fetchers: this is the only
    consumer, and a stale list cannot survive a build.
    """
    import yaml

    names = dict(enumerate(classes))
    for export in exports:
        path = export / "dataset.yaml"
        if not path.is_file():
            continue
        doc = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
        if doc.get("names") == names:
            continue
        was = len(doc.get("names") or {})
        doc["names"] = names
        path.write_text(yaml.safe_dump(doc, sort_keys=True), encoding="utf-8", newline="\n")
        print(f"{TAG}   refreshed {export.parent.name}/dataset.yaml: {was} -> {len(names)} names")


def build() -> int:
    """One dataset holding every exported image, tagged with its source."""
    ensure_fiftyone_env()
    import fiftyone as fo

    paths = load_paths()
    exports = find_export_dirs(paths.path("data_root") / "raw")
    if not exports:
        print(
            f"{TAG} no exports found under <data_root>/raw; run `make data`, "
            f"or a single fetcher 01-05, first",
            file=sys.stderr,
        )
        return 1

    if fo.dataset_exists(REVIEW_DATASET):
        fo.delete_dataset(REVIEW_DATASET)
    dataset = fo.Dataset(REVIEW_DATASET)
    dataset.persistent = True

    from ecosort.classes import load_classes

    classes = load_classes()
    refresh_export_class_lists(exports, classes)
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
        print(f"{TAG}   {source:<16} {n:5d} images")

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
        print(f"{TAG} pre-tagged {marked} images already in {EXCLUDED_MANUAL_PATH.name}")

    tag_splits(dataset)
    print(f"{TAG} built {REVIEW_DATASET}: {len(dataset)} images from {len(exports)} sources")
    return 0


# Where an image ends up once the merge has run. Tagged so the app can show
# it: reviewing an image that reaches no split changes nothing, and half the
# library reaches none.
SPLIT_TAGS = ("heldout", "in_train", "in_val", "dropped_manual",
              "dropped_duplicate", "dropped_capped")


def tag_splits(dataset) -> None:
    """Tag every sample with the split it actually lands in.

    Done here rather than as a separate command because --build recreates the
    dataset from scratch, so anything tagged by hand afterwards is lost on the
    next rebuild and has to be remembered. Two rebuilds in, it was not.

    Reads the merged dataset directory, so it describes the last merge. Re-run
    --build after 07_merge_split.py to refresh it.
    """
    from ecosort.integrity import MANIFEST_PATH, read_excluded_duplicates, read_manifest

    paths = load_paths()
    root = paths.path("dataset")

    def hashes(d: Path) -> set[str]:
        return {sha256_of(p) for p in d.iterdir()} if d.is_dir() else set()

    train = hashes(root / "images" / "train")
    val = hashes(root / "images" / "val")
    held = read_manifest(MANIFEST_PATH) if MANIFEST_PATH.exists() else set()
    manual = read_excluded_manual()
    dupes = read_excluded_duplicates()

    counts = {t: 0 for t in SPLIT_TAGS}
    for sample in dataset.iter_samples(progress=True, autosave=True):
        h = sha256_of(Path(sample.filepath))
        if h in held:
            tag = "heldout"
        elif h in train:
            tag = "in_train"
        elif h in val:
            tag = "in_val"
        elif h in manual:
            tag = "dropped_manual"
        elif h in dupes:
            tag = "dropped_duplicate"
        else:
            # Everything else lost its place to a class_caps ceiling.
            tag = "dropped_capped"
        # Union minus the other split tags, never a bare reassignment: one
        # rebuild-and-retag round in this project wiped structural tags off
        # 170 samples that way.
        sample.tags = sorted((set(sample.tags) - set(SPLIT_TAGS)) | {tag})
        counts[tag] += 1

    print(f"{TAG} where each image lands:")
    for tag in SPLIT_TAGS:
        if counts[tag]:
            print(f"{TAG}   {tag:<20}{counts[tag]:6d}")


def near_duplicates(threshold: float) -> int:
    """Find images that are near-copies of each other and tag them for review.

    merge.dedupe() already removes byte-identical images, and across the six
    sources it currently finds none. What a hash cannot see is the same photo
    re-encoded, resized or lightly augmented -- which is exactly what happens
    when one public dataset is a re-export of another. Training on both copies
    inflates the held-out score without the model having learnt anything.

    Run it whenever the library grows: 06_carve_heldout.py refuses to carve
    until the coverage stamp matches the library it is looking at. Last run
    2026-09-23 over 19,393 images, 5,807 near-duplicates in 1,806 clusters.

    This embeds every image and clusters by distance, so those survive. It only
    tags; deciding what to throw out stays a human call, and --apply is what
    records it.
    """
    ensure_fiftyone_env()
    import fiftyone as fo
    import fiftyone.brain as fob

    if not fo.dataset_exists(REVIEW_DATASET):
        print(f"{TAG} {REVIEW_DATASET} does not exist; run --build first", file=sys.stderr)
        return 1

    dataset = fo.load_dataset(REVIEW_DATASET)
    print(f"{TAG} embedding {len(dataset)} images (first run downloads a model)")
    index = fob.compute_near_duplicates(dataset, threshold=threshold)

    dup_ids = index.duplicate_ids
    if not dup_ids:
        print(f"{TAG} no near-duplicates at threshold {threshold}")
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
    # them was either kept on purpose or never examined, and 06_carve_heldout.py
    # has to be able to tell those apart before it trusts this list.
    print(f"{TAG} hashing {len(dataset)} images to stamp coverage ...", flush=True)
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
    print(
        f"{TAG} tagged {len(keeper_ids)} keepers and {len(dup_ids)} "
        f"near-duplicates across {len(keeper_ids)} groups"
    )
    print(f"{TAG} wrote {written} hashes to {EXCLUDED_DUPLICATES_PATH}")
    print(f"{TAG} source pairs involved:")
    for (a, b), n in sorted(pairs.items(), key=lambda kv: -kv[1]):
        marker = "  <- across sources" if a != b else ""
        print(f"{TAG}   {a} / {b}: {n}{marker}")
    print(
        f"{TAG} In FiftyOne: filter by tags 'keeper' and 'near_duplicate', "
        f"or sort by 'dup_group', to see each original image alongside its "
        f"duplicates."
    )
    print(f"{TAG} Tag rejects as `{REJECT_TAG}`, then run --apply.")
    return 0


def launch(port: int) -> int:
    ensure_fiftyone_env()
    import fiftyone as fo

    if not fo.dataset_exists(REVIEW_DATASET):
        print(f"{TAG} {REVIEW_DATASET} does not exist; run --build first", file=sys.stderr)
        return 1
    dataset = fo.load_dataset(REVIEW_DATASET)
    # Opens on what is still undecided. An image already thrown out does not
    # need looking at again, and leaving it in the grid means every later pass
    # over a different class re-reads the same rejects.
    queue = dataset.match_tags(REJECT_TAG, bool=False)
    decided = len(dataset) - len(queue)
    print(f"{TAG} {len(queue)} images to review, {decided} already rejected and hidden")
    print(f"{TAG} Open http://localhost:{port}")
    print(f"{TAG} select samples, Ctrl+T, tag them `{REJECT_TAG}`, then run --apply")
    # 0.0.0.0 so a browser on the Windows side of WSL can reach it.
    session = fo.launch_app(queue, address="0.0.0.0", port=port)
    # wait(-1) blocks until the session is closed. Plain wait() returns as soon
    # as the browser disconnects, so closing a tab mid-review kills the process
    # and takes every tag made since the last --apply with it.
    session.wait(-1)
    return 0


def apply() -> int:
    ensure_fiftyone_env()
    import fiftyone as fo

    if not fo.dataset_exists(REVIEW_DATASET):
        print(f"{TAG} {REVIEW_DATASET} does not exist; run --build first", file=sys.stderr)
        return 1

    dataset = fo.load_dataset(REVIEW_DATASET)
    rejected = dataset.match_tags(REJECT_TAG)
    if not len(rejected):
        print(f"{TAG} nothing tagged `{REJECT_TAG}`")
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
    print(f"{TAG} fingerprinting {raw_root} ...", flush=True)
    note += "\n" + format_raw_fingerprint(
        source_fingerprints(find_export_dirs(raw_root))
    )
    added = append_excluded_manual(hashes, note=note)
    print(f"{TAG} {len(hashes)} tagged, {added} newly added to {EXCLUDED_MANUAL_PATH}")
    print(f"{TAG} {note}")
    print(f"{TAG} commit {EXCLUDED_MANUAL_PATH.name}, then re-run 07_merge_split.py")
    return 0


def directed_rule(tag: str, classes: set[str]) -> tuple[str, str] | None:
    """`food_can=aluminium_can` -> ("food_can", "aluminum_can").

    A bare class tag says what the boxes should be and leaves the script to
    read off what they are, which only works when they are all one class. An
    image holding a food_can and a fruit cannot say it that way, and guessing
    is exactly what --relabel refuses to do. Writing both sides states it.

    Either side may be an alias. Returns None for anything that is not a
    correction between two known classes, so an ordinary tag with an `=` in
    it is reported as unrecognised rather than acted on.
    """
    if "=" not in tag:
        return None
    src, _, tgt = tag.partition("=")
    src = RELABEL_ALIASES.get(src.strip(), src.strip())
    tgt = RELABEL_ALIASES.get(tgt.strip(), tgt.strip())
    if src in classes and tgt in classes and src != tgt:
        return src, tgt
    return None


def relabel() -> int:
    """Turn class tags into ai/data/relabel.txt, then apply it to every tree.

    A tag naming an EcoSort class (or an alias for one) means "the boxes in
    this image are that class, not what the source said". The class it is
    correcting is read off the image rather than typed: an image whose boxes
    are all one class has exactly one answer, and one whose boxes are not gets
    refused rather than guessed at.
    """
    ensure_fiftyone_env()
    import fiftyone as fo

    from ecosort.classes import load_classes

    if not fo.dataset_exists(REVIEW_DATASET):
        print(f"{TAG} {REVIEW_DATASET} does not exist; run --build first", file=sys.stderr)
        return 1

    dataset = fo.load_dataset(REVIEW_DATASET)
    classes = set(load_classes())
    paths = load_paths()
    sources = {d.parent.name for d in find_export_dirs(paths.path("data_root") / "raw")}
    known = STRUCTURAL_TAGS | sources | classes | set(RELABEL_ALIASES)

    unknown = {t: n for t, n in dataset.count_sample_tags().items()
               if t.strip() not in known and directed_rule(t.strip(), classes) is None}
    if unknown:
        print(f"{TAG} tags this script does not recognise, ignored: {unknown}")
        print(f"{TAG} a relabel tag must name a class in classes.yaml, or be one of "
              f"{sorted(RELABEL_ALIASES)}")

    rules: dict[str, dict[str, str]] = {}
    tally: dict[str, int] = {}
    ambiguous: list[str] = []
    skipped_reject = 0

    for sample in dataset.select_fields(["filepath", "tags", "ground_truth"]).iter_samples():
        tags = {t.strip() for t in sample.tags}
        targets = {RELABEL_ALIASES.get(t, t) for t in tags if RELABEL_ALIASES.get(t, t) in classes}
        if not targets and not any(directed_rule(t, classes) for t in tags):
            continue
        if REJECT_TAG in tags:
            # Being removed anyway; correcting it first would be noise in the
            # record and would never reach a dataset.
            skipped_reject += 1
            continue
        name = Path(sample.filepath).name
        present = {d.label for d in (sample.ground_truth.detections if sample.ground_truth else [])}

        # A correction written in full needs nothing read off the image.
        stated = dict(filter(None, (directed_rule(t, classes) for t in tags)))
        if stated:
            missing = sorted(set(stated) - present)
            if missing:
                ambiguous.append(f"{name}: tagged {stated}, but holds no {', '.join(missing)}")
                continue
            rules[sha256_of(Path(sample.filepath))] = stated
            for src, tgt in stated.items():
                tally[f"{src} -> {tgt}"] = tally.get(f"{src} -> {tgt}", 0) + 1
            continue

        if len(targets) > 1:
            ambiguous.append(f"{name}: tagged {sorted(targets)}")
            continue

        target = targets.pop()
        present = present - {target}
        if not present:
            continue  # nothing to correct: already that class, or no boxes
        if len(present) > 1:
            ambiguous.append(
                f"{name}: holds {sorted(present)}, so which of them is {target} is not stated"
            )
            continue

        source_class = present.pop()
        rules[sha256_of(Path(sample.filepath))] = {source_class: target}
        tally[f"{source_class} -> {target}"] = tally.get(f"{source_class} -> {target}", 0) + 1

    if ambiguous:
        print(f"{TAG} {len(ambiguous)} image(s) cannot be read as a single correction:",
              file=sys.stderr)
        for line in ambiguous[:15]:
            print(f"{TAG}   {line}", file=sys.stderr)
        print(f"{TAG} Split them by box instead, or drop the extra tag. Nothing written.",
              file=sys.stderr)
        return 1
    if skipped_reject:
        print(f"{TAG} {skipped_reject} image(s) carry both a class tag and `{REJECT_TAG}`; "
              f"left to the rejection")
    if not rules:
        print(f"{TAG} no class tags to record")
        return 0

    # Added to what is recorded, never instead of it: see merge_relabels.
    recorded = read_relabels()
    try:
        merged = merge_relabels(recorded, rules)
    except ValueError as e:
        print(f"{TAG} {e}", file=sys.stderr)
        print(f"{TAG} Nothing written.", file=sys.stderr)
        return 1
    added = len(merged) - len(recorded)
    print(f"{TAG} {len(recorded)} correction(s) already recorded, {added} new")
    rules = merged
    tally = {}
    for rule in rules.values():
        for src, tgt in rule.items():
            tally[f"{src} -> {tgt}"] = tally.get(f"{src} -> {tgt}", 0) + 1

    header = [
        "# Corrections to a class a source got wrong, decided by looking.",
        "#",
        "# Format: <image sha256>  <wrong class>=<right class>",
        "#",
        "# THE HASH IS OF THE raw/ IMAGE, after import -- NOT the zoo/ hash that",
        "# roboflow_verdicts.txt and roboflow_novelty.txt use. Mixing the two",
        "# spaces misses every lookup without raising.",
        "#",
        "# These exist because some source classes are broader than the EcoSort",
        "# class they were mapped to, and no name-level table can fix that:",
        "# hf_garbage's `Plastic` is a material and covers containers and bags",
        "# as well as bottles, openimages' `Box` is the shape-labelled mapping",
        "# 0002 has always flagged, and openimages' `Tin can` -> food_can sweeps",
        "# in drink cans -- 50 of the 85 Open Images food_can images in the",
        "# 2026-09-22 held-out plan were aluminium drink cans.",
        "#",
        "# Applied by rewriting label files in raw/ and in the held-out tree.",
        "# Nothing fingerprints a label file, so this disturbs no exclusion list,",
        "# manifest or coverage stamp. Re-running a fetcher discards the rewrite",
        "# and this file is how it comes back.",
        "#",
        "# Regenerate with `review.py --relabel`; do not hand-edit.",
        "#",
    ]
    for line, n in sorted(tally.items()):
        header.append(f"#   {line:<44}{n:>5} image(s)")
    header.append("")

    lines = [f"{digest}  {src}={tgt}"
             for digest in sorted(rules)
             for src, tgt in sorted(rules[digest].items())]
    RELABEL_PATH.write_text("\n".join(header + lines) + "\n", encoding="utf-8", newline="\n")
    print(f"{TAG} {len(rules)} correction(s) -> {RELABEL_PATH}")
    for line, n in sorted(tally.items()):
        print(f"{TAG}   {line:<44}{n:>5}")

    # Apply to every tree that holds label files: the sources, and the held-out
    # copy carve made of them.
    table = read_relabels()
    trees = find_export_dirs(paths.path("data_root") / "raw")
    test_root = paths.path("test_images")
    if (test_root / "images").is_dir():
        trees.append(test_root)

    print(f"{TAG} applying:")
    total_i = total_b = 0
    for tree in trees:
        imgs, boxes, per_rule = apply_relabels(collect_pairs(tree), table)
        total_i += imgs
        total_b += boxes
        if imgs:
            detail = ", ".join(f"{r} {n}" for r, n in sorted(per_rule.items()))
            print(f"{TAG}   {tree.parent.name if tree != test_root else 'held-out':<16}"
                  f"{imgs:5d} image(s), {boxes:4d} box(es)   {detail}")
    print(f"{TAG} rewrote {total_b} box(es) across {total_i} image(s)")
    print(f"{TAG} commit {RELABEL_PATH.name}, then re-run 07_merge_split.py")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument("--build", action="store_true", help="rebuild the review dataset")
    g.add_argument("--launch", action="store_true", help="open the FiftyOne app")
    g.add_argument(
        "--relabel",
        action="store_true",
        help="turn class tags into ai/data/relabel.txt and apply it to raw/ and the held-out tree",
    )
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
    if args.relabel:
        return relabel()
    return apply()


if __name__ == "__main__":
    raise SystemExit(main())
