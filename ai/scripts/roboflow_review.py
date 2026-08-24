#!/usr/bin/env python3
"""Review the Roboflow candidate set, and turn the verdicts into a git record.

    python ai/scripts/roboflow_review.py --launch     # open the review app
    python ai/scripts/roboflow_review.py --tags       # what is tagged, and how much
    python ai/scripts/roboflow_review.py --export     # rewrite roboflow_verdicts.txt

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
    +cup                      ... are plastic cups
    +plastic_cultery          ... are plastic cutlery
    (none of the above)       ... are dropped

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

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort.integrity import VERDICTS_PATH, sha256_of  # noqa: E402
from ecosort.paths import ensure_fiftyone_env, load_paths  # noqa: E402

PROBE_DATASET = "ecosort-roboflow-probe"

# Sample tag -> (source class it rules on, the EcoSort class it becomes).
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
            f"[rf] {PROBE_DATASET} does not exist. It is a probe built outside the\n"
            f"[rf] pipeline; rebuild it by clustering zoo/roboflow against raw/.",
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
    print(f"[rf] queue: {len(queue)} images, "
          f"{queue.count('ground_truth.detections')} boxes")
    print(f"[rf] open http://localhost:{port}")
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
        print(f"\n[rf] tags this script does not know how to read: {unknown}")
        print("[rf] add them to IMAGE_VERDICTS before exporting, or they are ignored.")

    queue = ds.match_tags("new_candidate").match_tags("reviewed", bool=False)
    left = collections.Counter()
    for s in queue.select_fields("ground_truth").iter_samples():
        for d in (s.ground_truth.detections if s.ground_truth else []):
            left[d.label] += 1
    print(f"\nqueue: {len(queue)} images. Undecided boxes by source class:")
    for label, n in left.most_common():
        print(f"   {label:<26}{n:>6}")
    return 0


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
        print("[rf] nothing tagged; refusing to write an empty record", file=sys.stderr)
        return 1

    header = _header(tally)
    lines = [f"{digest}  {source}={target}"
             for digest in sorted(rows)
             for source, target in sorted(rows[digest])]
    VERDICTS_PATH.write_text("\n".join(header + lines) + "\n",
                             encoding="utf-8", newline="\n")
    print(f"[rf] {len(lines)} verdict(s) over {len(rows)} image(s)")
    for line, n in sorted(tally.items()):
        print(f"[rf]   {line:<42}{n:>5}")
    print(f"[rf] -> {VERDICTS_PATH}")
    print("[rf] commit it: without it every clone imports the raw source classes.")
    return 0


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
    ap.add_argument("--port", type=int, default=5151)
    args = ap.parse_args()

    if args.launch:
        return launch(args.port)
    if args.tags:
        return tags()
    return export()


if __name__ == "__main__":
    raise SystemExit(main())
