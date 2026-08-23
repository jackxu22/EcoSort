#!/usr/bin/env python3
"""Carve the held-out test set from the merged pool, by near-duplicate cluster.

    python ai/scripts/05_carve_heldout.py --dry-run     # report, write nothing
    python ai/scripts/05_carve_heldout.py               # carve and write

The held-out set this replaces was carved before several things were known, and
measuring it afterwards showed what that cost:

- **59.8% of its images had a near-duplicate in the training set.** Not the same
  file -- a burst frame, a re-encode, the same object a few degrees round --
  which SHA256 cannot see, so `assert_no_leakage()` passed every time. The
  contamination tracked the scores almost monotonically: aluminum_can 81%
  affected scoring 0.938, plastic_bottle 78% scoring 0.953, and cardboard_box
  11% scoring 0.575. The cleanest class was the lowest-scoring one, which is
  the wrong way round unless the others were being measured on memory.
- **Four of the thirteen classes had no instances in it at all**, so they were
  trained and never evaluated.
- **Three more had 8 to 17**, enough for paper_cup to move 0.036 -> 0.220
  between two runs that differed only in batch size.

So this carves by cluster rather than by image. Every near-duplicate cluster
lands wholly on one side of the boundary, and a cluster chosen for the held-out
set contributes exactly one representative image -- the rest are dropped rather
than counted, because ten frames of one object measure one thing while
inflating the denominator by ten.
"""

from __future__ import annotations

import argparse
import collections
import json
import random
import shutil
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort.classes import load_classes  # noqa: E402
from ecosort.integrity import write_manifest  # noqa: E402
from ecosort.measurement import is_measurable  # noqa: E402
from ecosort.merge import collect_pairs, find_export_dirs  # noqa: E402
from ecosort.paths import ensure_fiftyone_env, load_paths  # noqa: E402

THRESHOLD = 0.20  # the same figure docs/decisions/0003 settled on
TARGET_FRAC = 0.15
TARGET_MAX = 250


def build_pool(raw_root: Path):
    """Every exported image, with its source and per-class box counts."""
    names = load_classes()
    pool = []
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
            if counts:
                pool.append({"pair": pair, "source": source, "counts": counts})
    return pool, names


def cluster(pool, threshold: float):
    """Group images into near-duplicate clusters. Singletons are their own."""
    ensure_fiftyone_env()
    import fiftyone as fo
    import fiftyone.brain as fob

    name = "ecosort-carve-tmp"
    if name in fo.list_datasets():
        fo.delete_dataset(name)
    ds = fo.Dataset(name)
    ds.add_samples([fo.Sample(filepath=str(e["pair"].image)) for e in pool])

    print(f"[09] embedding {len(ds)} images at threshold {threshold} ...", flush=True)
    index = fob.compute_near_duplicates(ds, threshold=threshold)

    by_path = {str(e["pair"].image): i for i, e in enumerate(pool)}
    id_to_idx = {s.id: by_path[s.filepath] for s in ds.select_fields("filepath")}

    parent = list(range(len(pool)))

    def find(a):
        while parent[a] != a:
            parent[a] = parent[parent[a]]
            a = parent[a]
        return a

    def union(a, b):
        ra, rb = find(a), find(b)
        if ra != rb:
            parent[rb] = ra

    for keeper, neighbours in index.neighbors_map.items():
        ki = id_to_idx.get(keeper)
        if ki is None:
            continue
        for dup_id, _dist in neighbours:
            di = id_to_idx.get(dup_id)
            if di is not None:
                union(ki, di)

    fo.delete_dataset(name)

    groups: dict[int, list[int]] = collections.defaultdict(list)
    for i in range(len(pool)):
        groups[find(i)].append(i)
    return list(groups.values())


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
    ap.add_argument("--threshold", type=float, default=THRESHOLD)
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
            f"[09] {backup} already exists, so a previous carve has not been "
            f"dealt with yet.",
            file=sys.stderr,
        )
        print(
            "[09] Delete it once you are satisfied with the current held-out "
            "set, or move it somewhere safe. Refusing to overwrite it.",
            file=sys.stderr,
        )
        return 1

    raw_root = paths.path("data_root") / "raw"
    pool, names = build_pool(raw_root)
    print(f"[09] pool: {len(pool)} labelled images from {raw_root}")

    clusters = cluster(pool, args.threshold)
    multi = sum(1 for c in clusters if len(c) > 1)
    print(f"[09] {len(clusters)} clusters, {multi} of them with more than one image")

    chosen, reps, have, target, totals = carve(pool, clusters, names, seed=args.seed)

    held_idx = [reps[ci] for ci in chosen]
    # Everything else in a chosen cluster is dropped: it measures what the
    # representative already measures, and would only pad the denominator.
    burned = sum(len(clusters[ci]) for ci in chosen) - len(held_idx)

    print(f"\n[09] held-out: {len(held_idx)} images from {len(chosen)} clusters")
    print(f"[09] {burned} near-duplicate siblings dropped rather than counted")
    print(f"\n{'class':<22}{'pool':>8}{'target':>8}{'held':>8}   status")
    print("-" * 62)
    unmeasurable = []
    for cid, name in enumerate(names):
        t, g, p = target.get(cid, 0), have.get(cid, 0), totals.get(cid, 0)
        status = ""
        if not is_measurable(g):
            status = "UNMEASURABLE -- too few to score"
            unmeasurable.append(name)
        elif g < t:
            status = "short of target; pool exhausted"
        print(f"{name:<22}{p:>8}{t:>8}{g:>8}   {status}")

    if unmeasurable:
        print(
            f"\n[09] {len(unmeasurable)} class(es) cannot be evaluated at any split: "
            f"{', '.join(unmeasurable)}"
        )
        print("[09] They need more source data, not a different carve.")

    if args.json:
        args.json.write_text(json.dumps({
            "held_out": [str(pool[i]["pair"].image) for i in held_idx],
            "per_class": {names[c]: have.get(c, 0) for c in range(len(names))},
            "unmeasurable": unmeasurable,
        }, indent=2), encoding="utf-8")
        print(f"[09] plan -> {args.json}")

    if args.dry_run:
        print("\n[09] dry run; nothing written")
        return 0

    if test_dir.exists():
        shutil.move(str(test_dir), str(backup))
        print(f"[09] previous held-out set moved to {backup}")

    (test_dir / "images").mkdir(parents=True)
    (test_dir / "labels").mkdir(parents=True)
    for i in held_idx:
        pair = pool[i]["pair"]
        shutil.copy2(pair.image, test_dir / "images" / pair.image.name)
        if pair.label is not None and pair.label.exists():
            shutil.copy2(pair.label, test_dir / "labels" / pair.label.name)

    count = write_manifest(
        sorted((test_dir / "images").glob("*")),
        note=f"carved by 05_carve_heldout.py, threshold={args.threshold}, seed={args.seed}",
    )
    print(f"[09] wrote {count} images and re-stamped the manifest")
    print("[09] re-run `make data` so the merge sees the new split.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
