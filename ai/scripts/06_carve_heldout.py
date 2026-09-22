#!/usr/bin/env python3
"""Carve the held-out test set from the merged pool, by near-duplicate cluster.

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
"""

from __future__ import annotations

import argparse
import collections
import json
import random
import shutil
import sys
from pathlib import Path

import _bootstrap

from ecosort.classes import load_classes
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

TARGET_FRAC = 0.15
TARGET_MAX = 250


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
            if pair.label is not None and pair.label.exists():
                for line in pair.label.read_text(encoding="utf-8-sig").splitlines():
                    line = line.strip()
                    if line:
                        cid = int(line.split()[0])
                        counts[cid] = counts.get(cid, 0) + 1
            if not counts:
                continue
            if is_crowded(counts, crowd):
                skipped += 1
                continue
            if excluded and _hash(pair.image) in excluded:
                skipped += 1
                continue
            pool.append({"pair": pair, "source": source, "counts": counts})
    return pool, names, skipped


def carve(pool, clusters, names, seed=0):
    """Pick clusters for the held-out set, scarcest class first.

    Scarcity first because the scarce classes have the fewest clusters to choose
    from and therefore the least freedom; the abundant ones can be topped up
    from thousands afterwards. Doing it the other way round leaves the rare
    classes with their few candidates already spent.
    """
    rng = random.Random(seed)

    # A cluster is represented in the held-out set by one image, so its value
    # is that image's boxes -- not the sum over near-identical siblings.
    reps, cl_counts, cl_source = [], [], []
    for members in clusters:
        rep = max(members, key=lambda i: sum(pool[i]["counts"].values()))
        reps.append(rep)
        cl_counts.append(pool[rep]["counts"])
        cl_source.append(pool[rep]["source"])

    totals: dict[int, int] = collections.Counter()
    src_totals: dict[int, collections.Counter] = collections.defaultdict(collections.Counter)
    for e in pool:
        for cid, n in e["counts"].items():
            totals[cid] += n
            src_totals[cid][e["source"]] += n

    target = {cid: min(TARGET_MAX, round(t * TARGET_FRAC)) for cid, t in totals.items()}

    by_class: dict[int, list[int]] = collections.defaultdict(list)
    for ci, counts in enumerate(cl_counts):
        for cid in counts:
            by_class[cid].append(ci)
    for cid in by_class:
        rng.shuffle(by_class[cid])

    chosen: set[int] = set()
    have: dict[int, int] = collections.Counter()
    src_have: dict[int, collections.Counter] = collections.defaultdict(collections.Counter)

    for cid in sorted(totals, key=lambda c: len(by_class[c])):
        for ci in sorted(
            by_class[cid],
            key=lambda c: (
                # keep each class's sources in proportion, so a class fed by a
                # studio dataset and a street dataset is not evaluated on the
                # studio half alone
                src_have[cid][cl_source[c]]
                / max(src_totals[cid][cl_source[c]], 1),
                rng.random(),
            ),
        ):
            if have[cid] >= target[cid]:
                break
            if ci in chosen:
                continue
            # Do not blow past another class's target just to serve this one.
            if any(
                have[o] + n > target[o] * 1.5 and o != cid
                for o, n in cl_counts[ci].items()
            ):
                continue
            chosen.add(ci)
            for o, n in cl_counts[ci].items():
                have[o] += n
                src_have[o][cl_source[ci]] += n

    return chosen, reps, have, target, totals


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--dry-run", action="store_true", help="report without writing")
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument("--json", type=Path, help="dump the plan for inspection")
    args = ap.parse_args()

    paths = load_paths()
    test_dir = paths.path("test_images")
    backup = test_dir.with_name(test_dir.name + ".bak")

    # Checked before the embedding pass rather than after it, so a refusal costs
    # a second instead of three minutes.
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

    # One image per near-duplicate cluster survives upstream, so every cluster
    # here is a singleton. carve() still takes clusters because that is the unit
    # it selects in, and because a future pass could legitimately leave more.
    clusters = [[i] for i in range(len(pool))]

    chosen, reps, have, target, totals = carve(pool, clusters, names, seed=args.seed)

    held_idx = [reps[ci] for ci in chosen]
    # Everything else in a chosen cluster is dropped: it measures what the
    # representative already measures, and would only pad the denominator.
    burned = sum(len(clusters[ci]) for ci in chosen) - len(held_idx)

    print(f"\n{TAG} held-out: {len(held_idx)} images from {len(chosen)} clusters")
    print(f"{TAG} {burned} near-duplicate siblings dropped rather than counted")
    print(f"\n{'class':<22}{'pool':>8}{'target':>8}{'held':>8}   status")
    print("-" * 62)
    unmeasurable = []
    for cid, name in enumerate(names):
        t, g, p = target.get(cid, 0), have.get(cid, 0), totals.get(cid, 0)
        status = ""
        if not is_measurable(g):
            status = unmeasurable_label()
            unmeasurable.append(name)
        elif g < t:
            status = "short of target; pool exhausted"
        print(f"{name:<22}{p:>8}{t:>8}{g:>8}   {status}")

    if unmeasurable:
        print(
            f"\n{TAG} {len(unmeasurable)} class(es) cannot be evaluated at any split: "
            f"{', '.join(unmeasurable)}"
        )
        print(f"{TAG} They need more source data, not a different carve.")

    if args.json:
        args.json.write_text(json.dumps({
            "held_out": [str(pool[i]["pair"].image) for i in held_idx],
            "per_class": {names[c]: have.get(c, 0) for c in range(len(names))},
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
        ),
    )
    print(f"{TAG} wrote {count} images and re-stamped the manifest")
    print(f"{TAG} re-run `make data` so the merge sees the new split.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
