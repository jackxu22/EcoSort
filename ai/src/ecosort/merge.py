"""Merge each source's export into one dataset: dedupe, split, write dataset.yaml.

Two rules this module exists to enforce:

1. **The split must be reproducible.** train/val membership is decided by the
   image's content SHA256 -- not a random number, not file ordering. Anyone who
   clones the repo and re-runs `make data` gets the identical split, which is
   what makes the experiments comparable.
2. **The leakage check runs before anything is written.** Checking after the
   export is worthless: the dirty data is already on disk and the next person
   to run `make train` picks it up anyway.
"""

from __future__ import annotations

import hashlib
import os
import shutil
from collections import Counter
from dataclasses import dataclass
from pathlib import Path

from ecosort.classes import class_to_id, load_classes
from ecosort.labels import LABEL_FIELDS, iter_label_lines, read_class_ids
from ecosort.integrity import (
    IMAGE_SUFFIXES,
    MANIFEST_PATH,
    assert_no_leakage,
    read_manifest,
    assert_test_set_current,
    compare_raw_fingerprint,
    read_excluded_duplicates,
    read_excluded_manual,
    read_raw_fingerprint,
    source_fingerprints,
    sha256_of,
)


@dataclass(frozen=True)
class Pair:
    """An image and its YOLO annotation. The label may be absent (negative)."""

    image: Path
    label: Path | None


def find_export_dirs(raw_root: Path) -> list[Path]:
    """Every YOLOv5 export under raw_root, at any depth.

    Sources write to <raw>/<source>/<split>/, so the exports sit one level
    deeper than the per-source directory -- and each new source would otherwise
    have to be added to 07_merge_split.py by hand, which is exactly how TACO
    came to be silently left out of the merge. Discover them instead.
    """
    raw_root = Path(raw_root)
    if not raw_root.is_dir():
        return []
    return sorted(
        images.parent for images in raw_root.rglob("images") if images.is_dir()
    )


def collect_pairs(raw_dir: Path) -> list[Pair]:
    """Collect (image, label) pairs from a YOLOv5-format export directory.

    FiftyOne exports images/<split>/xxx.jpg alongside labels/<split>/xxx.txt,
    but the split subdirectory name varies across versions, so this walks the
    images recursively and pairs each one with the same-named .txt.
    """
    raw_dir = Path(raw_dir)
    images_root = raw_dir / "images"
    labels_root = raw_dir / "labels"
    if not images_root.is_dir():
        raise FileNotFoundError(
            f"{raw_dir} has no images/ -- does not look like a YOLOv5 export"
        )

    pairs: list[Pair] = []
    seen_stems: dict[str, Path] = {}
    for image in sorted(images_root.rglob("*")):
        if image.suffix.lower() not in IMAGE_SUFFIXES:
            continue

        # Images are matched to labels by stem, so two images sharing one is
        # not a cosmetic clash: both resolve to the same .txt and one silently
        # inherits the other's boxes. Compare case-insensitively -- foo.jpg and
        # foo.JPG coexist on Linux but collide everywhere else.
        key = str(image.relative_to(images_root).with_suffix("")).lower()
        if key in seen_stems:
            raise RuntimeError(
                f"two images share the stem {key!r} in {raw_dir}:\n"
                f"  {seen_stems[key]}\n  {image}\n"
                f"They would resolve to the same label file, so one would take "
                f"the other's boxes. Give the source's exporter unique names."
            )
        seen_stems[key] = image

        rel = image.relative_to(images_root).with_suffix(".txt")
        label = labels_root / rel
        pairs.append(Pair(image=image, label=label if label.exists() else None))
    return pairs


def dedupe(pairs: list[Pair]) -> tuple[list[tuple[str, Pair]], int]:
    """Deduplicate by image content hash. Returns [(hash, pair)] and the count
    of duplicates dropped.

    It has to be by content rather than filename: the same image appearing in
    both Open Images and COCO, or a retried download leaving two filenames, are
    both common.
    """
    seen: dict[str, Pair] = {}
    dropped = 0
    for pair in pairs:
        digest = sha256_of(pair.image)
        if digest in seen:
            dropped += 1
            continue
        seen[digest] = pair
    return list(seen.items()), dropped


def split_by_hash(
    items: list[tuple[str, Pair]], val_frac: float = 0.1, buckets: int = 1000
) -> dict[str, list[Pair]]:
    """Deterministic train/val split driven by the content hash.

    An image always lands on the same side no matter how many times it is
    collected or in what order.
    """
    if not 0.0 < val_frac < 1.0:
        raise ValueError(f"val_frac must be in (0, 1), got {val_frac}")

    cutoff = int(val_frac * buckets)
    out: dict[str, list[Pair]] = {"train": [], "val": []}
    for digest, pair in items:
        bucket = int(digest[:8], 16) % buckets
        out["val" if bucket < cutoff else "train"].append(pair)

    if not out["train"] or not out["val"]:
        raise RuntimeError(
            f"produced an empty split (train={len(out['train'])}, "
            f"val={len(out['val'])}): too few samples or an unreasonable val_frac"
        )
    return out


def validate_labels(pairs: list[Pair], num_classes: int) -> None:
    """Class ids must fall in [0, num_classes) and coordinates must be normalized.

    This is the last net against class id drift. Drift does not make training
    fail, it just makes the model call every plastic bottle "paper" -- better to
    blow up here than to debug it two weeks from now.
    """
    for pair in pairs:
        if pair.label is None:
            continue
        for lineno, parts in iter_label_lines(pair.label):
            if len(parts) != LABEL_FIELDS:
                raise ValueError(
                    f"{pair.label}:{lineno} is not a "
                    f"{LABEL_FIELDS}-column YOLO label: {' '.join(parts)!r}"
                )
            cid = int(parts[0])
            if not 0 <= cid < num_classes:
                raise ValueError(
                    f"{pair.label}:{lineno} class id {cid} out of range "
                    f"(classes.yaml defines {num_classes} classes)"
                )
            for value in map(float, parts[1:]):
                if not 0.0 <= value <= 1.0:
                    raise ValueError(
                        f"{pair.label}:{lineno} coordinate {value} is outside "
                        f"[0,1]; the annotation is not normalized"
                    )


def apply_relabels(
    pairs: list[Pair], relabels: dict[str, dict[str, str]]
) -> tuple[int, int, Counter]:
    """Rewrite label files in place per a relabel table. Returns (images, boxes, per rule).

    Operates on the tree it is given, so the same call corrects raw/ and the
    held-out copy. Everything downstream inherits it: the merge hard-links
    label files rather than generating them, and the eval reads the held-out
    tree directly.

    Idempotent by construction -- a rule rewrites the `from` class, so once
    that class is gone from an image the rule matches nothing. Running it twice
    is safe; running it after a re-fetch is how the correction comes back.

    Only the class id changes. Coordinates are copied through untouched, and a
    file with nothing to change is not rewritten at all, so mtimes stay honest
    about what was actually corrected.
    """
    to_id = class_to_id()
    changed_images = changed_boxes = 0
    per_rule: Counter = Counter()

    for pair in pairs:
        if pair.label is None:
            continue
        rules = relabels.get(sha256_of(pair.image))
        if not rules:
            continue
        by_id = {}
        for source, target in rules.items():
            if source not in to_id or target not in to_id:
                raise ValueError(
                    f"relabel rule {source}={target} names a class that is not "
                    f"in classes.yaml, for {pair.image.name}"
                )
            by_id[to_id[source]] = (to_id[target], f"{source}={target}")

        out, hits = [], 0
        for _, parts in iter_label_lines(pair.label):
            cid = int(parts[0])
            if cid in by_id:
                new_id, rule = by_id[cid]
                parts[0] = str(new_id)
                per_rule[rule] += 1
                hits += 1
            out.append(" ".join(parts))

        if hits:
            pair.label.write_text("\n".join(out) + "\n", encoding="utf-8", newline="\n")
            changed_images += 1
            changed_boxes += hits

    return changed_images, changed_boxes, per_rule


def materialize(splits: dict[str, list[Pair]], dataset_dir: Path) -> None:
    """Place the split files into the final dataset directory.

    Hard links by preference: copying hundreds of thousands of images is slow
    and doubles disk usage, and we never modify images in place. Falls back to
    copying across filesystems.
    """
    dataset_dir = Path(dataset_dir)
    for split, pairs in splits.items():
        img_dir = dataset_dir / "images" / split
        lbl_dir = dataset_dir / "labels" / split
        for d in (img_dir, lbl_dir):
            if d.exists():
                shutil.rmtree(d)
            d.mkdir(parents=True)

        for pair in pairs:
            # Name files by content hash: no cross-source collisions, and the
            # filename stops carrying accidental source information.
            stem = sha256_of(pair.image)[:16]
            _link_or_copy(pair.image, img_dir / f"{stem}{pair.image.suffix.lower()}")
            if pair.label is not None:
                _link_or_copy(pair.label, lbl_dir / f"{stem}.txt")


def _link_or_copy(src: Path, dst: Path) -> None:
    try:
        os.link(src, dst)
    except OSError:
        shutil.copy2(src, dst)


def crowd_limits_by_id(limits: dict[str, int]) -> dict[int, int]:
    """label_map.yaml's crowd_limits, keyed by class id rather than name."""
    to_id = class_to_id()
    return {to_id[name]: n for name, n in limits.items()}


def is_crowded(counts: dict[int, int], limits_by_id: dict[int, int]) -> bool:
    """Whether any limited class appears at least its limit times in one image.

    Shared by the merge and the carve, so that the training set and the
    held-out set are cut by exactly the same rule. If only the merge applied
    it, the next carve would draw crowded scenes straight back into the set
    that scores the model.
    """
    return any(counts.get(cid, 0) >= n for cid, n in limits_by_id.items())


def drop_crowded(
    unique: list[tuple[str, Pair]], crowd_limits: dict[str, int]
) -> tuple[list[tuple[str, Pair]], dict[str, tuple[int, int]]]:
    """Drop whole images crowded with one class. Returns kept, {class: (images, boxes)}.

    What "crowded" means and why it is excluded is recorded beside the limit
    in label_map.yaml. In short: for cardboard_box, a photo of a warehouse or
    a room full of moving boxes is nothing like one item held up to a phone,
    and those photos are where the model's recall collapsed -- 83% on images
    holding one box, 28% on images holding four or more.

    Whole images, never individual boxes, for the reason apply_class_caps
    gives: an object left unlabelled in a kept image teaches the detector that
    the object is background.

    Runs before the class caps. A cap is about how the classes balance in what
    actually trains, so it should be computed over the images that survive
    this, not over ones about to leave anyway.
    """
    if not crowd_limits:
        return unique, {}

    limits = crowd_limits_by_id(crowd_limits)
    names = load_classes()
    kept: list[tuple[str, Pair]] = []
    images: Counter = Counter()
    boxes: Counter = Counter()

    for digest, pair in unique:
        counts: dict[int, int] = {}
        if pair.label is not None and pair.label.exists():
            counts = dict(Counter(read_class_ids(pair.label)))
        if not is_crowded(counts, limits):
            kept.append((digest, pair))
            continue
        for cid, limit in limits.items():
            if counts.get(cid, 0) >= limit:
                images[names[cid]] += 1
                boxes[names[cid]] += counts[cid]

    return kept, {name: (images[name], boxes[name]) for name in images}


def apply_class_caps(
    unique: list[tuple[str, Pair]],
    caps: dict[str, int],
    seed: int = 0,
) -> tuple[list[tuple[str, Pair]], dict[str, tuple[int, int]]]:
    """Drop whole images to bring over-represented classes down to a cap.

    Why a cap is needed at all: the fetchers run independently and none of them
    knows what the others contributed, so a class fed by a generous source can
    quietly come to dominate. Enabling two Open Images categories took `fruit`
    and `food_waste` from 1870 boxes to 14845 -- 58% of the entire training set,
    for two classes that have, in the target market, no separate household
    collection to sort into. (They do have held-out instances now -- the carve
    balances by class -- so read that clause as about disposal, not coverage.)

    Why whole images, and never label-stripping: an object left unlabelled in a
    kept image is not neutral, it teaches the detector that this object is
    background. Removing `fruit` boxes from an image that still shows fruit
    would do more damage than the imbalance being fixed.

    So an image is only ever droppable when EVERY class in it is still above
    its cap. An image holding one capped class and one scarce class survives,
    which is the behaviour that matters -- the scarce classes are the ones this
    is trying to protect.

    Returns the surviving pairs and {class: (before, after)} for the ones capped.
    """
    if not caps:
        return unique, {}

    names = load_classes()
    counts_per_image: list[dict[int, int]] = []
    for _, pair in unique:
        per: dict[int, int] = {}
        if pair.label is not None and pair.label.exists():
            for cid in read_class_ids(pair.label):
                per[cid] = per.get(cid, 0) + 1
        counts_per_image.append(per)

    cap_by_id = {names.index(c): n for c, n in caps.items() if c in names}
    total: dict[int, int] = {}
    for per in counts_per_image:
        for cid, n in per.items():
            total[cid] = total.get(cid, 0) + n
    before = dict(total)

    # The order images are considered in, keyed on each image's own content
    # hash and NOT on its position in the list. It used to be a shuffle of
    # range(len(unique)): same seed, but a list one image longer gives a
    # completely different permutation, so adding a source with no fruit in it
    # at all silently re-drew which fruit and food_waste images trained. Seen
    # on 2026-09-22 as 50 images an experiment could not account for. Ranked
    # this way, an image that cannot be dropped -- one holding any uncapped
    # class -- never moves the decision for any image that can.
    def rank(i: int) -> bytes:
        return hashlib.sha256(f"{seed}:{unique[i][0]}".encode()).digest()

    order = sorted(range(len(unique)), key=rank)

    dropped: set[int] = set()
    for idx in order:
        per = counts_per_image[idx]
        if not per:
            continue
        # Droppable only if every class present is still over its own cap.
        if all(
            cid in cap_by_id and total.get(cid, 0) - n >= cap_by_id[cid]
            for cid, n in per.items()
        ):
            for cid, n in per.items():
                total[cid] -= n
            dropped.add(idx)

    kept = [u for i, u in enumerate(unique) if i not in dropped]
    report = {
        names[cid]: (before.get(cid, 0), total.get(cid, 0))
        for cid in cap_by_id
        if before.get(cid, 0) != total.get(cid, 0)
    }
    return kept, report


def write_dataset_yaml(dataset_dir: Path, test_images: Path | None = None) -> Path:
    """Write the dataset.yaml ultralytics consumes. Names come from classes.yaml."""
    dataset_dir = Path(dataset_dir)
    names = load_classes()
    lines = [
        "# Generated by ai/scripts/07_merge_split.py -- do not edit by hand.",
        "# Class order comes from ai/configs/classes.yaml (invariant 1).",
        f"path: {dataset_dir}",
        "train: images/train",
        "val: images/val",
    ]
    if test_images is not None:
        lines.append(f"test: {test_images}   # held-out, never trained on")
    lines.append("names:")
    lines += [f"  {i}: {name}" for i, name in enumerate(names)]

    out = dataset_dir / "dataset.yaml"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    return out


def build(
    raw_dirs: list[Path],
    dataset_dir: Path,
    test_images: Path | None = None,
    manifest: Path = MANIFEST_PATH,
    val_frac: float = 0.1,
    class_caps: dict[str, int] | None = None,
    crowd_limits: dict[str, int] | None = None,
) -> dict[str, int]:
    """Full chain: collect -> dedupe -> validate -> leakage check -> write."""
    pairs: list[Pair] = []
    for raw in raw_dirs:
        found = collect_pairs(Path(raw))
        if not found:
            raise RuntimeError(
                f"{raw} contains no images -- run the fetcher for that source "
                f"first, or drop the directory"
            )
        pairs.extend(found)

    unique, dropped = dedupe(pairs)

    # Exclusions come after the automated filters, not instead of them:
    # label_map.yaml catches whole categories, these catch individual images.
    #
    # The two lists are counted separately because they answer different
    # questions. A jump in the duplicate count means a source arrived with more
    # redundancy than expected; a jump in the manual count means someone spent
    # an afternoon in the review app. Reported as one number, neither is
    # legible -- and for a long time this printed only "manually excluded",
    # while what it counted was overwhelmingly near-duplicates.
    duplicate_hashes = read_excluded_duplicates()
    manual_hashes = read_excluded_manual()
    present = {h for h, _ in unique}
    excluded_duplicates = len(present & duplicate_hashes)
    # Parenthesised because `-` binds tighter than `&`, and the whole point
    # of this line is that the two counts do not overlap.
    excluded_manual = len(present & (manual_hashes - duplicate_hashes))

    # Have the bytes moved under the hand-made judgements since they were
    # made? Reported rather than raised: a drifted source is not necessarily
    # wrong, but nobody can tell without being told it happened.
    raw_drift = (
        compare_raw_fingerprint(read_raw_fingerprint(), source_fingerprints(raw_dirs))
        if manual_hashes
        else []
    )

    excluded = duplicate_hashes | manual_hashes
    if excluded:
        unique = [(h, p) for h, p in unique if h not in excluded]
    if not unique:
        raise RuntimeError(
            "every image was excluded by ai/data/excluded_duplicates.txt and "
            "ai/data/excluded_manual.txt -- that is almost certainly a mistake "
            "in the exclusion lists rather than the data"
        )

    # Held-out removal is its own step, by the manifest, and it reports what it
    # did. It used to happen by accident: whoever carved the set added its
    # hashes to the exclusion list as well, so the images were gone before
    # assert_no_leakage() ran and the check could never fire -- 1190 of 1194
    # held-out hashes sat in that file. A guard that cannot fail is not a guard,
    # and this one was silently in that state through every run so far.
    held_out = read_manifest(manifest) if manifest.exists() else set()

    # Held-out images that have since been excluded by hand or by the duplicate
    # pass. This merge is unaffected -- the exclusion step above already took
    # them out of the training candidates -- but the held-out tree is a COPY
    # that nothing here writes to, so those images are still on disk and the
    # eval still scores them. A rejection made after the carve therefore does
    # nothing at all to the number it was meant to clean up.
    #
    # It was silent until this line existed: the only visible symptom was
    # held_out_removed coming out lower than the manifest, which reads as a
    # smaller held-out set rather than as a contradiction.
    excluded_held_out = sorted(held_out & excluded)

    before_held = len(unique)
    if held_out:
        unique = [(h, p) for h, p in unique if h not in held_out]
    held_out_removed = before_held - len(unique)

    names = load_classes()
    validate_labels([p for _, p in unique], num_classes=len(names))

    unique, crowded_report = drop_crowded(unique, crowd_limits or {})

    capped_report: dict[str, tuple[int, int]] = {}
    if class_caps:
        unique, capped_report = apply_class_caps(unique, class_caps)

    # Before anything is written to disk, not after.
    assert_no_leakage([p.image for _, p in unique], manifest)

    # And refuse to point dataset.yaml at a held-out set built for a different
    # class list -- its ids would still be in range, so nothing else catches it.
    if test_images is not None:
        assert_test_set_current(manifest)

    splits = split_by_hash(unique, val_frac=val_frac)
    materialize(splits, dataset_dir)
    write_dataset_yaml(dataset_dir, test_images)

    return {
        "collected": len(pairs),
        "duplicates_dropped": dropped,
        "raw_drift": raw_drift,
        "excluded_duplicates": excluded_duplicates,
        "excluded_manual": excluded_manual,
        "held_out_removed": held_out_removed,
        "excluded_held_out": excluded_held_out,
        "train": len(splits["train"]),
        "val": len(splits["val"]),
        "crowded": crowded_report,
        "capped": capped_report,
    }
