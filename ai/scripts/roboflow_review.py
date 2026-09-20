#!/usr/bin/env python3
"""Review the Roboflow candidate set, and turn the verdicts into a git record.

    python ai/scripts/roboflow_review.py --launch     # open the review app
    python ai/scripts/roboflow_review.py --tags       # what is tagged, and how much
    python ai/scripts/roboflow_review.py --export     # rewrite roboflow_verdicts.txt
    python ai/scripts/roboflow_review.py --export-novelty   # rewrite roboflow_novelty.txt

Not a pipeline step, so it carries no number -- same as review.py.

Two of the source's classes cannot be settled by name. `can` holds both drink
cans and food tins; `plastic_box` holds takeaway containers, cups, cutlery boxes
and storage crates. Those calls are made by eye in the FiftyOne app and recorded
per image in ai/data/roboflow_verdicts.txt, keyed by the hash of the source
image under zoo/ -- NOT of what lands in raw/, which the fetcher resizes.

Tag vocabulary, all sample-level:

    +food                     this image's `can` boxes are food_can
    (no +food, has `can`)     ... are aluminum_can, the default
    plastic_food_container    this image's `plastic_box` boxes are takeaway boxes
    +plastic_food_container   same, from a later round
    +cup                      ... are plastic cups      -- DEAD since 0.7.0
    +plastic_cultery          ... are plastic cutlery   -- DEAD since 0.7.0
    (none of the above)       ... are dropped

The two marked DEAD name classes classes.yaml 0.7.0 removed. They still work
and are still recorded; the boxes are dropped at fetch time because the target
is not in label_map.yaml, and `--export` says so rather than leaving you to
notice the counts never arrive.

    new_candidate             clustering found no library image in its cluster
    reviewed                  decided; the queue is new_candidate minus this

`new_candidate` is the analytical fact every per-class figure rests on. Retire
decided images with `reviewed`; never by removing `new_candidate`.
"""

from __future__ import annotations

import argparse
import collections
import sys
from pathlib import Path

import _bootstrap

from ecosort.integrity import (
    NOVELTY_KEEP,
    NOVELTY_PATH,
    VERDICTS_PATH,
    sha256_of,
)
from ecosort.paths import ensure_fiftyone_env, load_paths

TAG = _bootstrap.tag(__file__)

PROBE_DATASET = "ecosort-roboflow-probe"

# What the clustering pass concluded about each image, most novel first. Every
# value except NOVELTY_KEEP is a reason not to import.
NOVELTY_TAGS = (
    "new_candidate",
    "shared_with_library",
    "exact_duplicate",
    "internal_duplicate",
)

# Sample tag -> (source class it rules on, the EcoSort class it becomes).
#
# Two of these name classes that classes.yaml 0.7.0 deleted, and they are kept
# rather than removed: a verdict records what a person saw in a photograph,
# which is still true, and deleting them would throw the review away if a cup
# or cutlery class ever comes back. The fetcher drops a box whose target is not
# in label_map.yaml, which is the behaviour we want. What must not happen is
# that happening quietly -- see _warn_about_dead_targets below.
IMAGE_VERDICTS = {
    "+food": ("can", "food_can"),
    "plastic_food_container": ("plastic_box", "plastic_food_container"),
    "+plastic_food_container": ("plastic_box", "plastic_food_container"),
    "+plastic_cultery": ("plastic_box", "plastic_cutlery"),
    "+cup": ("plastic_box", "plastic_cup"),
}
# A `can` image with no verdict tag takes this. `plastic_box` has no default:
# an untagged one is dropped, which is how the unreviewed crates go.
CAN_DEFAULT = "aluminum_can"

STRUCTURAL = {
    "roboflow", "drinking_waste", "hf_garbage", "openimages", "taco",
    "new_candidate", "exact_duplicate", "internal_duplicate",
    "shared_with_library", "reviewed",
}


def _dataset():
    ensure_fiftyone_env()
    import fiftyone as fo

    if not fo.dataset_exists(PROBE_DATASET):
        print(
            f"{TAG} {PROBE_DATASET} does not exist. It is a probe built outside the\n"
            f"{TAG} pipeline; rebuild it by clustering zoo/roboflow against raw/.",
            file=sys.stderr,
        )
        return None
    return fo.load_dataset(PROBE_DATASET)


def launch(port: int) -> int:
    import fiftyone as fo

    ds = _dataset()
    if ds is None:
        return 1
    queue = ds.match_tags("new_candidate").match_tags("reviewed", bool=False)
    print(f"{TAG} queue: {len(queue)} images, "
          f"{queue.count('ground_truth.detections')} boxes")
    print(f"{TAG} open http://localhost:{port}")
    session = fo.launch_app(queue, address="0.0.0.0", port=port)
    # wait(-1) blocks until the session is closed. Plain wait() returns as soon
    # as the browser disconnects, which closing a tab does.
    session.wait(-1)
    return 0


def tags() -> int:
    ds = _dataset()
    if ds is None:
        return 1
    print("sample tags:", ds.count_sample_tags())
    print("label tags: ", ds.count_label_tags())

    unknown = {t: n for t, n in ds.count_sample_tags().items()
               if t.strip() not in STRUCTURAL | set(IMAGE_VERDICTS)}
    if unknown:
        print(f"\n{TAG} tags this script does not know how to read: {unknown}")
        print(f"{TAG} add them to IMAGE_VERDICTS before exporting, or they are ignored.")

    queue = ds.match_tags("new_candidate").match_tags("reviewed", bool=False)
    left = collections.Counter()
    for s in queue.select_fields("ground_truth").iter_samples():
        for d in (s.ground_truth.detections if s.ground_truth else []):
            left[d.label] += 1
    print(f"\nqueue: {len(queue)} images. Undecided boxes by source class:")
    for label, n in left.most_common():
        print(f"   {label:<26}{n:>6}")
    return 0


def _warn_about_dead_targets(tally: collections.Counter) -> None:
    """Say out loud which verdicts name a class that no longer exists.

    A verdict pointing at a deleted class is not an error -- the record is
    still an honest account of what was in the photograph, and the fetcher
    correctly drops a box whose target is not in label_map.yaml. But the drop
    is silent, so without this the file would keep reporting counts for classes
    that cannot reach the model, and the next person would read them as live.
    """
    from ecosort.classes import load_classes

    known = set(load_classes())
    dead = {
        line: n
        for line, n in tally.items()
        if line.split(" -> ", 1)[-1] not in known
    }
    if not dead:
        return

    total = sum(dead.values())
    print(f"{TAG} NOTE: {total} verdict(s) name a class classes.yaml no longer has:",
          file=sys.stderr)
    for line, n in sorted(dead.items()):
        print(f"{TAG}   {line:<42}{n:>5}", file=sys.stderr)
    print(
        f"{TAG} They are written anyway, on purpose -- a verdict records what "
        f"was in the image. The fetcher will drop those boxes because the "
        f"target is not in label_map.yaml. Nothing to fix unless one of those "
        f"classes is coming back.",
        file=sys.stderr,
    )


def export() -> int:
    ds = _dataset()
    if ds is None:
        return 1

    rows: dict[str, set[tuple[str, str]]] = collections.defaultdict(set)
    tally = collections.Counter()
    for s in ds.match_tags("new_candidate").select_fields(
        ["filepath", "tags", "ground_truth"]
    ).iter_samples():
        labels = {d.label for d in (s.ground_truth.detections if s.ground_truth else [])}
        sample_tags = {t.strip() for t in s.tags}
        verdicts = {
            (source, target)
            for tag, (source, target) in IMAGE_VERDICTS.items()
            if tag in sample_tags and source in labels
        }
        if "can" in labels and not any(v[0] == "can" for v in verdicts):
            verdicts.add(("can", CAN_DEFAULT))
        if not verdicts:
            continue
        rows[sha256_of(Path(s.filepath))] |= verdicts
        for source, target in verdicts:
            tally[f"{source} -> {target}"] += 1

    if not rows:
        print(f"{TAG} nothing tagged; refusing to write an empty record", file=sys.stderr)
        return 1

    header = _header(tally)
    lines = [f"{digest}  {source}={target}"
             for digest in sorted(rows)
             for source, target in sorted(rows[digest])]
    VERDICTS_PATH.write_text("\n".join(header + lines) + "\n",
                             encoding="utf-8", newline="\n")
    print(f"{TAG} {len(lines)} verdict(s) over {len(rows)} image(s)")
    for line, n in sorted(tally.items()):
        print(f"{TAG}   {line:<42}{n:>5}")
    print(f"{TAG} -> {VERDICTS_PATH}")
    print(f"{TAG} commit it: without it every clone imports the raw source classes.")
    _warn_about_dead_targets(tally)
    return 0


def _rank(verdict: str) -> int:
    """Position in NOVELTY_TAGS, most novel first. An unknown value sorts last."""
    return NOVELTY_TAGS.index(verdict) if verdict in NOVELTY_TAGS else len(NOVELTY_TAGS)


def export_novelty() -> int:
    """Write ai/data/roboflow_novelty.txt: which source images carry anything new.

    Samples are selected by filepath rather than by the `roboflow` tag. Tags
    are not safe to structure a file on -- a tagging round in this project
    once replaced rather than appended and wiped `roboflow` and
    `new_candidate` off 170 samples, which made a later query look like 224
    deleted labels. A path under zoo/roboflow/ cannot be wiped by tagging.
    """
    ds = _dataset()
    if ds is None:
        return 1

    rows: dict[str, str] = {}
    tally = collections.Counter()
    files = tagged_roboflow = collisions = 0
    promoted: list[str] = []
    for s in ds.select_fields(["filepath", "tags"]).iter_samples():
        if "/zoo/roboflow/" not in s.filepath.replace("\\", "/"):
            continue
        files += 1
        sample_tags = {t.strip() for t in s.tags}
        if "roboflow" in sample_tags:
            tagged_roboflow += 1
        verdict = next((t for t in NOVELTY_TAGS if t in sample_tags), "unclassified")

        digest = sha256_of(Path(s.filepath))
        if digest in rows:
            # Two files, identical bytes, and they can legitimately disagree:
            # clustering names one copy the keeper (new_candidate) and the rest
            # duplicates. This file is keyed by content, so it holds one answer
            # per image, and the answer is the most novel one -- if any copy is
            # worth importing then the image is, and the fetcher takes exactly
            # one copy because it deduplicates by this same hash.
            collisions += 1
            if _rank(rows[digest]) > _rank(verdict):
                promoted.append(f"{digest[:12]}...: {rows[digest]} -> {verdict}")
                tally[rows[digest]] -= 1
                rows[digest] = verdict
                tally[verdict] += 1
            continue
        rows[digest] = verdict
        tally[verdict] += 1

    if not rows:
        print(f"{TAG} no images under zoo/roboflow/ in the probe", file=sys.stderr)
        return 1

    print(f"{TAG} {files} file(s) under zoo/roboflow/, {len(rows)} distinct by content")
    if collisions:
        print(f"{TAG}   {collisions} file(s) share their bytes with another")
    if promoted:
        print(
            f"{TAG}   {len(promoted)} of those disagreed; kept the most novel "
            f"verdict, e.g. {promoted[0]}"
        )
    missing_tag = files - tagged_roboflow
    if missing_tag:
        print(
            f"{TAG}   {missing_tag} have lost the `roboflow` tag; selected by path "
            f"anyway, which is why path and not tag."
        )
    if tally["unclassified"]:
        print(
            f"{TAG} WARNING: {tally['unclassified']} image(s) carry none of "
            f"{list(NOVELTY_TAGS)}. They are recorded as `unclassified` and the "
            f"fetcher will skip them -- re-run the clustering if that is wrong."
        )

    header = _novelty_header(tally, len(rows))
    lines = [f"{digest}  {rows[digest]}" for digest in sorted(rows)]
    NOVELTY_PATH.write_text("\n".join(header + lines) + "\n",
                            encoding="utf-8", newline="\n")
    print(f"{TAG} {len(rows)} image(s) recorded")
    for verdict, n in tally.most_common():
        mark = "  <- imported" if verdict == NOVELTY_KEEP else ""
        print(f"{TAG}   {verdict:<24}{n:>6}{mark}")
    print(f"{TAG} -> {NOVELTY_PATH}")
    print(f"{TAG} commit it: without it the fetcher refuses to import.")
    return 0


def _novelty_header(tally: collections.Counter, total: int) -> list[str]:
    lines = [
        "# Which Roboflow source images carry anything new.",
        "#",
        "# Format: <image sha256>  <clustering verdict>",
        "#",
        f"# Only `{NOVELTY_KEEP}` is imported. Every other value is a reason not to:",
        "# a byte-identical twin already in the library, an augmented copy from",
        "# inside the source, or an image shared with another dataset.",
        "#",
        "# WHY THIS FILE EXISTS, when a near-duplicate pass already runs.",
        "#",
        "# Everywhere else a fetcher imports its whole dataset and review.py sorts",
        "# out redundancy afterwards, on raw/ hashes. That holds when a source is",
        "# mostly novel. This one is 86% redundant, and importing it whole was",
        "# tried: of 9,036 images that reached raw/, 7,748 were already known to",
        "# be redundant, and the pass at threshold 0.2 then missed 399 of them --",
        "# augmentation moves an image far enough in embedding space to survive",
        "# the threshold. 399 copies inside 1,514 kept images is 26%, and padding",
        "# a class with copies of its own images is what left cardboard_box with",
        "# more training data than any other class and a score that has never",
        "# once reflected it.",
        "#",
        "# THE HASH IS OF THE SOURCE IMAGE under <data_root>/zoo/, before the",
        "# fetcher resizes -- the same space as roboflow_verdicts.txt and NOT the",
        "# space excluded_*.txt and test_manifest.txt use. Mixing them misses every",
        "# lookup without raising, and here that means importing all 14,466.",
        "#",
        "# Regenerate with `roboflow_review.py --export-novelty`; do not hand-edit.",
        "#",
        f"#   {total} image(s) in the source",
    ]
    for verdict, n in tally.most_common():
        lines.append(f"#   {verdict:<24}{n:>6}")
    lines.append("")
    return lines


def _header(tally: collections.Counter) -> list[str]:
    lines = [
        "# EcoSort per-image review verdicts for the Roboflow source.",
        "#",
        "# Format: <image sha256>  <source class>=<ecosort class>",
        "#",
        "# label_map.yaml maps a source class name to an EcoSort class for a whole",
        "# dataset. Two of this source's classes cannot be settled that way. `can`",
        "# holds both drink cans and food tins, and `plastic_box` holds takeaway",
        "# containers, cups, cutlery boxes and storage crates. Which is which was",
        "# decided by looking, image by image, and that judgement lives here.",
        "#",
        "# Keyed by content hash, not filename, so it survives a re-download and",
        "# reaches every clone -- the same reason the exclusion lists are. An image",
        "# absent from this file keeps whatever label_map.yaml says; an image absent",
        "# from BOTH is dropped, which is how the unreviewed `plastic_box` images go.",
        "#",
        "# THE HASH IS OF THE SOURCE IMAGE, as downloaded, under <data_root>/zoo/. It",
        "# is NOT the hash of what lands in raw/: the fetcher resizes on the way in,",
        "# which changes the bytes. Two hash spaces, deliberately separate:",
        "#",
        "#   zoo/ hashes -> this file, read before the fetcher touches the image.",
        "#   raw/ hashes -> excluded_duplicates.txt, excluded_manual.txt,",
        "#                  test_manifest.txt and the coverage stamps, all computed",
        "#                  after the import, on what the merge actually reads.",
        "#",
        "# Confusing the two fails silently: every lookup misses, every image falls",
        "# through to label_map.yaml, and the review bought nothing.",
        "#",
        "# Regenerate with `roboflow_review.py --export`; do not hand-edit.",
        "#",
    ]
    for line, n in sorted(tally.items()):
        lines.append(f"#   {line:<42}{n:>5} image(s)")
    lines.append("")
    return lines


def main() -> int:
    ap = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument("--launch", action="store_true", help="open the review app")
    g.add_argument("--tags", action="store_true", help="report what is tagged")
    g.add_argument("--export", action="store_true",
                   help="rewrite ai/data/roboflow_verdicts.txt from the tags")
    g.add_argument("--export-novelty", action="store_true",
                   help="rewrite ai/data/roboflow_novelty.txt from the clustering tags")
    ap.add_argument("--port", type=int, default=5151)
    args = ap.parse_args()

    if args.launch:
        return launch(args.port)
    if args.tags:
        return tags()
    if args.export_novelty:
        return export_novelty()
    return export()


if __name__ == "__main__":
    raise SystemExit(main())
