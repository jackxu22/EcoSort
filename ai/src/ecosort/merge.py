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

import os
import shutil
from dataclasses import dataclass
from pathlib import Path

from ecosort.classes import load_classes
from ecosort.integrity import (
    IMAGE_SUFFIXES,
    MANIFEST_PATH,
    assert_no_leakage,
    assert_test_set_current,
    read_excluded,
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
    have to be added to 03_merge_split.py by hand, which is exactly how TACO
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
        for lineno, raw in enumerate(
            pair.label.read_text(encoding="utf-8").splitlines(), 1
        ):
            line = raw.strip()
            if not line:
                continue
            parts = line.split()
            if len(parts) != 5:
                raise ValueError(
                    f"{pair.label}:{lineno} is not a 5-column YOLO label: {raw!r}"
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


def write_dataset_yaml(dataset_dir: Path, test_images: Path | None = None) -> Path:
    """Write the dataset.yaml ultralytics consumes. Names come from classes.yaml."""
    dataset_dir = Path(dataset_dir)
    names = load_classes()
    lines = [
        "# Generated by ai/scripts/03_merge_split.py -- do not edit by hand.",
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
) -> dict[str, int]:
    """Full chain: collect -> dedupe -> validate -> leakage check -> write."""
    pairs: list[Pair] = []
    for raw in raw_dirs:
        found = collect_pairs(Path(raw))
        if not found:
            raise RuntimeError(f"{raw} contains no images; run 01/02 first")
        pairs.extend(found)

    unique, dropped = dedupe(pairs)

    # Manual review comes after the automated filters, not instead of them:
    # label_map.yaml catches whole categories, this catches the individual
    # images a human looked at and rejected.
    excluded = read_excluded()
    before = len(unique)
    if excluded:
        unique = [(h, p) for h, p in unique if h not in excluded]
    manually_excluded = before - len(unique)
    if not unique:
        raise RuntimeError(
            "every image was excluded by ai/data/excluded.txt -- that is almost "
            "certainly a mistake in the exclusion list rather than the data"
        )

    names = load_classes()
    validate_labels([p for _, p in unique], num_classes=len(names))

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
        "manually_excluded": manually_excluded,
        "train": len(splits["train"]),
        "val": len(splits["val"]),
    }
