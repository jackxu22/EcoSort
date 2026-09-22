#!/usr/bin/env python3
"""Cluster a candidate source against the library before importing any of it.

The first rule of adding data here, learned on the Roboflow set: it looked like
14,466 images and was 86% redundant -- 4,718 byte-identical to Drinking Waste,
7,552 its own augmented copies -- and the class-mapping review happened before
that was measured, so most of it was spent on images that were never going to
be imported. Count what is actually new first. Decide the mapping second.

That probe was built by hand and never written down. This is it, written down,
for any source laid out as <zoo>/<source>/**/images/*.

    python ai/scripts/probe_source.py roboflow_plastic           # probe + report
    python ai/scripts/probe_source.py roboflow_plastic --write   # + novelty file

Every candidate image gets one verdict, the same four the Roboflow import
already understands:

    exact_duplicate      byte-identical to an image already in raw/
    shared_with_library  in a near-duplicate cluster with a library image
    internal_duplicate   another copy of an original kept under a different file
    new_candidate        the one copy kept of each original

The library in the probe is ALL of raw/, excluded images included. A candidate
that duplicates something already rejected by hand must not come back in under
another filename.

WHAT COUNTS AS ONE ORIGINAL. A Roboflow export names every copy of one upload
`<stem>.rf.<hash>`, so for a Roboflow source an original is a stem plus a
class list -- the class list, because two different uploads can share a short
name like `212.jpg`, and one of those in roboflow_plastic is a bottle and the
other a cup. That is the signal the embedding lacks: at 0.2 it caught 90.4% of
augmented copies on the first Roboflow set and only about 77% here, where the
copies were rotated much further. A source without Roboflow names falls back
to the embedding's own grouping, one keeper per cluster.

DO NOT JOIN THE TWO SIGNALS TRANSITIVELY. That was tried on 2026-09-22 with a
union-find, "same original if the embedding says so OR the stem says so", and
it percolated: 8,258 images collapsed to 692 originals, and the largest
component was 145 separate phone photographs of plastic bags -- timestamped
filenames seconds apart, different bags, five different floors -- counted as
one. Photographs from one shooting session sit close in embedding space, every
stem group is 9 to 28 images wide, and so every group touches some other.
Near-copies ACROSS photographs, like burst shots, are real, but they are the
near-duplicate pass's job after import (review.py --near-duplicates), and that
pass does not chain. This tool removes the augmented copies it cannot catch.

THE LIBRARY IS CHECKED PER ORIGINAL, not per file. If any copy of an original
is byte-identical to, or clusters with, a library image, the whole original is
out. Checking per file would drop the one copy that happened to match and
import its siblings, which is the same original arriving anyway.

WHICH COPY IS KEPT: the one with the most boxes, then the least rotated.
Augmentation that rotates an object off the edge drops its label, so some
copies carry fewer boxes than the original -- keep one of those and the
fetcher finds nothing to import, and the original is lost. Rotation is judged
by the corners: a rotated copy's corners are a flat fill, a real photograph's
have texture.

--write records the verdicts in ai/data/<source>_novelty.txt, keyed on the hash
of the file under zoo/ -- the source bytes, before any fetcher touches them.
That file needs its own negation in .gitignore, like every hash-keyed file in
ai/data; this script checks and says so.
"""

from __future__ import annotations

import argparse
import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

import _bootstrap
import yaml

from ecosort.integrity import DATA_DIR, IMAGE_SUFFIXES, NOVELTY_KEEP, sha256_of
from ecosort.merge import collect_pairs, find_export_dirs
from ecosort.paths import ensure_fiftyone_env, load_paths

TAG = _bootstrap.tag(__file__)

# Most novel first. When byte-identical copies inside the candidate get
# different verdicts, the file, being keyed by content, records the most novel:
# if any copy is worth importing, the image is.
VERDICTS = ("new_candidate", "internal_duplicate", "shared_with_library",
            "exact_duplicate")
assert VERDICTS[0] == NOVELTY_KEEP

GITIGNORE = Path(__file__).resolve().parents[2] / ".gitignore"
RF_STEM = re.compile(r"\.rf\.[0-9a-f]+.*$")


def roboflow_stem(name: str) -> str | None:
    """`1002_jpg.rf.<hash>.jpg` -> `1002_jpg`; None if not a Roboflow name."""
    return RF_STEM.sub("", name) if RF_STEM.search(name) else None


def candidate_images(root: Path) -> list[Path]:
    return sorted(
        p for p in root.rglob("*")
        if p.is_file() and "images" in p.parts
        and p.suffix.lower() in IMAGE_SUFFIXES and ":" not in p.name
    )


def source_classes(root: Path) -> list[str]:
    found = sorted(root.rglob("data.yaml"))
    if not found:
        return []
    doc = yaml.safe_load(found[0].read_text(encoding="utf-8-sig")) or {}
    names = doc.get("names") or []
    return list(names.values()) if isinstance(names, dict) else list(names)


def classes_in(image: Path, names: list[str]) -> list[str]:
    """Class names on an image, read from its label file one line at a time.

    Per file and never by concatenating files: Roboflow writes label files
    without a trailing newline, so `cat` glues the last line of one file to the
    first of the next and every count built on it is wrong. That happened once.
    """
    parts = list(image.parts)
    i = len(parts) - 1 - parts[::-1].index("images")
    parts[i] = "labels"
    label = Path(*parts).with_suffix(".txt")
    if not label.exists():
        return []
    out = []
    for line in label.read_text(encoding="utf-8").splitlines():
        fields = line.split()
        if fields:
            cid = int(float(fields[0]))
            out.append(names[cid] if cid < len(names) else f"id{cid}")
    return out


def corner_texture(image: Path) -> float:
    """Mean pixel spread in the four corner triangles; low means a flat fill.

    Only ever compared between copies of one original, so no threshold is
    needed: the copy whose corners carry the most real texture is the one
    least likely to have been rotated.
    """
    import numpy as np
    from PIL import Image

    a = np.asarray(Image.open(image).convert("L").resize((64, 64)), dtype=float)
    yy, xx = np.mgrid[0:64, 0:64]
    k = 14
    spreads = [
        a[mask].std()
        for mask in (xx + yy < k, (63 - xx) + yy < k,
                     xx + (63 - yy) < k, (63 - xx) + (63 - yy) < k)
    ]
    return float(sum(spreads) / 4)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("source", help="directory name under <zoo>/, e.g. roboflow_plastic")
    ap.add_argument("--threshold", type=float, default=0.2,
                    help="near-duplicate distance; the library's own pass uses 0.2")
    ap.add_argument("--write", action="store_true",
                    help="write ai/data/<source>_novelty.txt from the verdicts")
    ap.add_argument("--reuse", action="store_true",
                    help="reuse the clusters stored on an existing probe dataset "
                         "instead of re-embedding, which is the slow part")
    args = ap.parse_args()

    env = ensure_fiftyone_env()
    import fiftyone as fo
    import fiftyone.brain as fob

    zoo = Path(env["FIFTYONE_DATASET_ZOO_DIR"])
    root = zoo / args.source
    if not root.is_dir():
        print(f"{TAG} no such source directory: {root}", file=sys.stderr)
        return 1

    names = source_classes(root)
    cand = candidate_images(root)
    raw_root = load_paths().path("data_root") / "raw"
    library = [p.image for d in find_export_dirs(raw_root) for p in collect_pairs(d)]
    print(f"{TAG} candidate {args.source}: {len(cand)} images, classes {names}")
    print(f"{TAG} library raw/: {len(library)} images")

    print(f"{TAG} hashing ...", flush=True)
    lib_hash = {sha256_of(p) for p in library}
    cand_hash = {p: sha256_of(p) for p in cand}

    name = f"ecosort-probe-{args.source}"
    if args.reuse:
        if not fo.dataset_exists(name):
            print(f"{TAG} --reuse, but {name!r} does not exist", file=sys.stderr)
            return 1
        ds = fo.load_dataset(name)
        print(f"{TAG} reusing {name!r} ({len(ds)} samples)")
    else:
        if fo.dataset_exists(name):
            fo.delete_dataset(name)
        ds = fo.Dataset(name)
        # Persistent, or the clustering run is lost with the process. One probe
        # in this project already was.
        ds.persistent = True
        ds.add_samples([fo.Sample(filepath=str(p), tags=["library"]) for p in library])
        ds.add_samples([fo.Sample(filepath=str(p), tags=["candidate"]) for p in cand])

    # The clusters are stored on the samples so --reuse can rebuild the verdicts
    # without paying for the embedding again.
    if not args.reuse or not ds.has_sample_field("dup_cluster"):
        print(f"{TAG} embedding {len(ds)} images at threshold {args.threshold} ...",
              flush=True)
        index = fob.compute_near_duplicates(ds, threshold=args.threshold)
        assignment = {}
        for n, (keeper, neighbours) in enumerate(index.neighbors_map.items()):
            for sid in [keeper] + [m for m, _ in neighbours]:
                assignment[sid] = n
        # One write for every sample, not one per cluster: there are thousands.
        ds.set_values("dup_cluster", assignment, key_field="id")

    cand_by_id = {s.id: Path(s.filepath) for s in ds.match_tags("candidate").iter_samples()}
    library_ids = set(ds.match_tags("library").values("id"))
    cluster_of = dict(zip(ds.values("id"), ds.values("dup_cluster")))
    members: dict[int, list[str]] = defaultdict(list)
    for sid, c in cluster_of.items():
        if c is not None:
            members[c].append(sid)

    cls = {sid: classes_in(p, names) for sid, p in cand_by_id.items()}

    def original_of(sid: str) -> tuple:
        stem = roboflow_stem(cand_by_id[sid].name)
        if stem is not None:
            return ("stem", stem, tuple(sorted(set(cls[sid]))))
        # No Roboflow name: fall back to the embedding's own grouping, which
        # assigns each duplicate to exactly one keeper and so does not chain.
        c = cluster_of.get(sid)
        return ("cluster", c) if c is not None else ("solo", sid)

    originals: dict[tuple, list[str]] = defaultdict(list)
    for sid in cand_by_id:
        originals[original_of(sid)].append(sid)

    def touches_library(sid: str) -> bool:
        c = cluster_of.get(sid)
        return c is not None and any(i in library_ids for i in members[c])

    verdict: dict[str, str] = {}
    lost_whole = 0
    for key, ids in originals.items():
        exact = [i for i in ids if cand_hash[cand_by_id[i]] in lib_hash]
        near = [i for i in ids if touches_library(i)]
        if exact or near:
            # Per original: the siblings of a matching copy are the same image.
            for i in ids:
                verdict[i] = "exact_duplicate" if i in exact else "shared_with_library"
            lost_whole += 1
            continue
        keep = max(ids, key=lambda i: (len(cls[i]), corner_texture(cand_by_id[i])))
        for i in ids:
            verdict[i] = NOVELTY_KEEP if i == keep else "internal_duplicate"

    for v in VERDICTS:
        ids = [sid for sid, x in verdict.items() if x == v]
        ds.select(list(cand_by_id)).untag_samples(v)
        if ids:
            ds.select(ids).tag_samples(v)

    # -- report ------------------------------------------------------------
    tally = Counter(verdict.values())
    print(f"\n{TAG} {len(cand)} candidate images -> {tally[NOVELTY_KEEP]} originals:")
    for v in VERDICTS:
        print(f"{TAG}   {v:<22}{tally[v]:>6}  ({100 * tally[v] / len(cand):5.1f}%)")
    by_stem = sum(1 for k in originals if k[0] == "stem")
    print(f"{TAG} originals: {len(originals)} ({by_stem} by Roboflow stem + class "
          f"list); {lost_whole} dropped whole because a copy matched the library")

    per_class = Counter()
    empty = 0
    for sid, v in verdict.items():
        if v != NOVELTY_KEEP:
            continue
        found = set(classes_in(cand_by_id[sid], names))
        if not found:
            empty += 1
        per_class.update(found)
    print(f"\n{TAG} originals by class (one image can count under two):")
    for c, n in per_class.most_common():
        print(f"{TAG}   {c:<22}{n:>6}")
    print(f"{TAG}   {'(no annotation)':<22}{empty:>6}")
    print(f"{TAG} probe dataset kept as {name!r} -- `fiftyone app launch` to look")

    if not args.write:
        print(f"\n{TAG} nothing written. Re-run with --write --reuse to record them.")
        return 0

    out = DATA_DIR / f"{args.source}_novelty.txt"
    rows: dict[str, str] = {}
    for sid, v in verdict.items():
        h = cand_hash[cand_by_id[sid]]
        if h not in rows or VERDICTS.index(v) < VERDICTS.index(rows[h]):
            rows[h] = v
    header = [
        f"# {args.source} novelty -- one `<sha256>  <verdict>` per source image.",
        "# DERIVED by ai/scripts/probe_source.py, not a judgement: re-running the",
        "# probe rebuilds it. Hashes are of the files under zoo/, before any",
        "# fetcher resizes them -- NOT raw/ hashes.",
        f"# threshold {args.threshold}, library {len(library)} images, "
        f"candidate {len(cand)} files, {len(rows)} distinct by content, "
        f"{tally[NOVELTY_KEEP]} kept",
        "",
    ]
    out.write_text("\n".join(header + [f"{h}  {rows[h]}" for h in sorted(rows)]) + "\n",
                   encoding="utf-8", newline="\n")
    print(f"\n{TAG} wrote {len(rows)} verdicts -> {out}")

    negation = f"!ai/data/{out.name}"
    if negation not in GITIGNORE.read_text(encoding="utf-8").splitlines():
        print(f"{TAG} WARNING: .gitignore excludes ai/data/* and has no `{negation}`.")
        print(f"{TAG} Add it, or this file will never reach anyone else's clone.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
