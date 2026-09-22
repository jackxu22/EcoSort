#!/usr/bin/env python3
"""Carve the held-out test set from the library, one image per class slot.

    python ai/scripts/06_carve_heldout.py --dry-run     # report, write nothing
    python ai/scripts/06_carve_heldout.py               # carve and write

Carving is routine now -- the set is redrawn whenever the library changes
enough to matter. What is not routine is the failure that shaped this script,
from the set carved before 2026-08-24 and measured afterwards:

- **59.8% of its images had a near-duplicate in the training set.** Not the same
  file -- a burst frame, a re-encode, the same object a few degrees round --
  which SHA256 cannot see, so `assert_no_leakage()` passed every time. The
  contamination tracked the scores almost monotonically: aluminum_can 81%
  affected scoring 0.938, plastic_bottle 78% scoring 0.953, and cardboard_box
  11% scoring 0.575. The cleanest class was the lowest-scoring one, which is
  the wrong way round unless the others were being measured on memory.
- **Four of the thirteen classes of the day had no instances in it at all**, so
  they were trained and never evaluated.
- **Three more had 8 to 17**, enough for paper_cup (a class since deleted) to
  move 0.036 -> 0.220 between two runs that differed only in batch size.

Near-duplicates are not this script's job, and clustering here never worked as
well as it read. It grouped the pool, copied one representative per chosen
cluster into the test set, and stamped only that one into the manifest -- so the
siblings were neither held out nor excluded, and they trained. The set carved on
2026-08-23 came out 14.3% contaminated with the clustering running every time.

Redundancy is removed upstream instead, by `review.py --near-duplicates`, which
leaves exactly one image per cluster in the library. This script refuses to run
unless that pass covered the library it is looking at, and then does the part it
is good at: a class- and source-balanced sample of what survives.

The sample is chosen by ecosort.heldout, which says why it counts images rather
than boxes, leaves crowded images to training, and orders by hash. Review the
plan before carving it:

    python ai/scripts/06_carve_heldout.py --dry-run --json plan.json

then reject what is mislabelled in review.py, --apply, and dry-run again. Only
the replacements are new; everything already looked at stays put.
"""

from __future__ import annotations

import argparse
import json
import shutil
import sys
from pathlib import Path

import _bootstrap

from ecosort.classes import load_classes
from ecosort.heldout import CROWD, MIN_BOX_AREA, Candidate, select
from ecosort.integrity import (
    IMAGE_SUFFIXES,
    library_fingerprint,
    read_coverage,
    read_excluded,
    sha256_of,
    write_manifest,
)
from ecosort.measurement import is_measurable, unmeasurable_label
from ecosort.merge import (
    collect_pairs,
    crowd_limits_by_id,
    find_export_dirs,
    is_crowded,
)
from ecosort.sources import load_label_map
from ecosort.paths import load_paths

TAG = _bootstrap.tag(__file__)


_hashes: dict[Path, str] = {}


def _hash(path: Path) -> str:
    """sha256_of, memoised. The coverage check and the pool build both want the
    hash of every image, and hashing 17k files twice is a minute wasted."""
    value = _hashes.get(path)
    if value is None:
        value = _hashes[path] = sha256_of(path)
    return value


def library_images(raw_root: Path) -> list[Path]:
    """Every image in the exports -- the same set review.py builds from."""
    return [
        p
        for export in find_export_dirs(raw_root)
        for p in export.rglob("*")
        if p.suffix.lower() in IMAGE_SUFFIXES
    ]


def assert_duplicates_cover(raw_root: Path) -> bool:
    """Refuse to carve unless the near-duplicate pass saw this exact library.

    Carving on an unchecked library is not a loud failure. The split comes out
    looking normal, and only a later clustering shows that a held-out image had
    a twin in the training set. That is how 6356 Open Images arrived and went
    straight into training, and how 14.3% of the 2026-08-23 set ended up with a
    near-duplicate on the other side of the boundary.
    """
    images = library_images(raw_root)
    fingerprint = library_fingerprint(_hash(p) for p in images)
    coverage = read_coverage()

    if coverage is None:
        print(
            f"{TAG} REFUSING TO CARVE: ai/data/excluded_duplicates.txt has no "
            f"coverage stamp,\n{TAG} so nothing says which library the "
            "near-duplicate pass looked at.",
            file=sys.stderr,
        )
    elif coverage != (len(images), fingerprint):
        covered_count, _ = coverage
        print(
            f"{TAG} REFUSING TO CARVE: the near-duplicate pass covered "
            f"{covered_count} images,\n{TAG} but the library now holds "
            f"{len(images)}. Some of them have never been clustered, so a\n"
            f"{TAG} held-out image carved now can share a cluster with a "
            f"training image and\n{TAG} nothing downstream would notice.",
            file=sys.stderr,
        )
    else:
        print(f"{TAG} near-duplicate coverage: {len(images)} images, fingerprint matches")
        return True

    print(f"{TAG}", file=sys.stderr)
    print(f"{TAG} Run:  python ai/scripts/review.py --near-duplicates", file=sys.stderr)
    return False


def build_pool(raw_root: Path):
    """Every usable exported image, with its source and per-class box counts.

    Excluded images are left out. They were not before, and the consequence was
    quiet: an image rejected in review is kept out of training by the merge, but
    nothing kept it out of the held-out set, so it went on scoring the model.
    52 of the 1062 images in the set carved on 2026-08-23 were in the exclusion
    list -- mostly Drinking Waste burst frames, judged unusable for training and
    used for evaluation anyway.

    Both lists are honoured. Near-duplicate or hand-rejected, the meaning is the
    same: this image is not to be used, and a measurement is a use.

    So are label_map.yaml's crowd_limits, through the same is_crowded() the
    merge uses. The merge never writes to the held-out tree, so if only the
    merge applied the rule, a crowded scene kept out of training could still
    be drawn into the set that scores the model.
    """
    names = load_classes()
    excluded = read_excluded()
    crowd = crowd_limits_by_id(load_label_map().crowd_limits)
    pool = []
    skipped = 0
    for export in find_export_dirs(raw_root):
        source = export.relative_to(raw_root).parts[0]
        for pair in collect_pairs(export):
            counts: dict[int, int] = {}
            smallest = 1.0
            if pair.label is not None and pair.label.exists():
                for line in pair.label.read_text(encoding="utf-8-sig").splitlines():
                    line = line.strip()
                    if line:
                        cid, _, _, w, h = line.split()
                        counts[int(cid)] = counts.get(int(cid), 0) + 1
                        smallest = min(smallest, float(w) * float(h))
            if not counts:
                continue
            if is_crowded(counts, crowd):
                skipped += 1
                continue
            if excluded and _hash(pair.image) in excluded:
                skipped += 1
                continue
            pool.append({"pair": pair, "source": source, "counts": counts,
                         "smallest": smallest})
    return pool, names, skipped


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--dry-run", action="store_true", help="report without writing")
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument(
        "--skip-class",
        action="append",
        default=[],
        metavar="NAME",
        help="do not measure this class yet: it is given no share of the set, "
        "and any image holding it is left out entirely, because a held-out "
        "label file carries every box in its image. Repeatable. The class "
        "stays in training.",
    )
    ap.add_argument("--json", type=Path, help="dump the plan for inspection")
    args = ap.parse_args()

    paths = load_paths()
    test_dir = paths.path("test_images")
    backup = test_dir.with_name(test_dir.name + ".bak")

    # Checked before hashing the library rather than after, so a refusal costs
    # a second instead of a minute.
    #
    # Refusing rather than overwriting: a second run would otherwise replace the
    # original held-out set with the first run's output, losing the only copy of
    # it -- silently, on the one artifact here that no script and config can
    # regenerate.
    if not args.dry_run and backup.exists():
        print(
            f"{TAG} {backup} already exists, so a previous carve has not been "
            f"dealt with yet.",
            file=sys.stderr,
        )
        print(
            f"{TAG} Delete it once you are satisfied with the current held-out "
            "set, or move it somewhere safe. Refusing to overwrite it.",
            file=sys.stderr,
        )
        return 1

    raw_root = paths.path("data_root") / "raw"

    if not assert_duplicates_cover(raw_root):
        return 1

    pool, names, skipped = build_pool(raw_root)
    print(f"{TAG} pool: {len(pool)} labelled images from {raw_root}")
    if skipped:
        print(f"{TAG} {skipped} excluded image(s) left out of the pool entirely")

    names_to_id = {name: cid for cid, name in enumerate(names)}
    unknown = [n for n in args.skip_class if n not in names_to_id]
    if unknown:
        print(f"{TAG} --skip-class names no such class: {', '.join(unknown)}",
              file=sys.stderr)
        return 1
    skip = frozenset(names_to_id[n] for n in args.skip_class)

    sel = select(
        [Candidate(_hash(e["pair"].image), e["source"], e["counts"], e["smallest"])
         for e in pool],
        seed=args.seed,
        skip=skip,
    )
    held_idx = sel.chosen

    print(f"\n{TAG} held-out: {len(held_idx)} images")
    print(f"\n{'class':<24}{'eligible':>9}{'target':>8}{'images':>8}{'boxes':>7}   status")
    print("-" * 72)
    unmeasurable = []
    for cid, name in enumerate(names):
        e, t = sel.eligible.get(cid, 0), sel.target.get(cid, 0)
        n, b = sel.images.get(cid, 0), sel.boxes.get(cid, 0)
        status = ""
        if cid in skip:
            print(f"{name:<24}{e:>9}{t:>8}{n:>8}{b:>7}   skipped; stays in training")
            continue
        # Measurability is about instances, which is what the eval counts.
        if not is_measurable(b):
            status = unmeasurable_label()
            unmeasurable.append(name)
        elif n < t:
            status = "short of target; pool exhausted"
        print(f"{name:<24}{e:>9}{t:>8}{n:>8}{b:>7}   {status}")
    print(f"{TAG} eligible = images with fewer than {CROWD} boxes of every class "
          f"and no box under {MIN_BOX_AREA:.0%} of the frame; the rest stay in training")

    if unmeasurable:
        print(
            f"\n{TAG} {len(unmeasurable)} class(es) cannot be evaluated at any split: "
            f"{', '.join(unmeasurable)}"
        )
        print(f"{TAG} They need more source data, not a different carve.")

    if args.json:
        args.json.write_text(json.dumps({
            "held_out": [str(pool[i]["pair"].image) for i in held_idx],
            "per_class": {names[c]: sel.images.get(c, 0) for c in range(len(names))},
            "unmeasurable": unmeasurable,
        }, indent=2), encoding="utf-8")
        print(f"{TAG} plan -> {args.json}")

    if args.dry_run:
        print(f"\n{TAG} dry run; nothing written")
        return 0

    if test_dir.exists():
        shutil.move(str(test_dir), str(backup))
        print(f"{TAG} previous held-out set moved to {backup}")

    (test_dir / "images").mkdir(parents=True)
    (test_dir / "labels").mkdir(parents=True)
    for i in held_idx:
        pair = pool[i]["pair"]
        shutil.copy2(pair.image, test_dir / "images" / pair.image.name)
        if pair.label is not None and pair.label.exists():
            shutil.copy2(pair.label, test_dir / "labels" / pair.label.name)

    count = write_manifest(
        sorted((test_dir / "images").glob("*")),
        note=(
            f"carved by 06_carve_heldout.py, seed={args.seed}, from a library of "
            f"{len(library_images(raw_root))} images covered by excluded_duplicates.txt"
            + (f"; not measured: {', '.join(sorted(args.skip_class))}"
               if args.skip_class else "")
        ),
    )
    print(f"{TAG} wrote {count} images and re-stamped the manifest")
    print(f"{TAG} re-run `make data` so the merge sees the new split.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
