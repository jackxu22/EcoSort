"""Roboflow YOLO exports -> EcoSort's classes, YOLOv5 export.

Serves every Roboflow project imported so far, each described by one `Export`
in EXPORTS below. They share everything that is about the FORMAT -- a
data.yaml, train/valid/test folders, polygons mixed in with boxes, images
that need resizing on the way in, and a novelty file saying which images are
worth importing. What differs per project is small and listed on the Export:
its class list, its novelty file, and whether any class is decided image by
image instead of by name. Add a project there, not in a new module.

    roboflow          ai-smart-recycling-assitant, below
    roboflow_plastic  plastic-jsgxs-b58ov, added 2026-09-22 -- see its Export
    roboflow_battery  battery-kxr6t-fbbnr, added 2026-09-26 -- see its Export

The account below is the first one's, and is why the machinery exists.

goeys-workspace/ai-smart-recycling-assitant, CC BY 4.0. 14,466 images already
annotated in YOLO format across 25 classes, of which only 1,992 carry anything
new: 4,718 duplicate Drinking Waste byte for byte and 7,552 are Roboflow's own
augmented copies of images already in the set.

Which is why this fetcher, alone among the five, filters on novelty before it
imports anything. ai/data/roboflow_novelty.txt records what the clustering
pass concluded about every source image, and only `new_candidate` is taken.
Leaving it to the near-duplicate pass instead was tried and measured: 9,036
images reached raw/, 7,748 of them already known to be redundant, and the pass
at threshold 0.2 still let 399 through, because an augmented copy sits further
from its original in embedding space than the threshold reaches. That is 26%
of what was kept, and padding a class with copies of its own images is exactly
what left cardboard_box with more training data than any other class and a
score that has never once reflected it.

This module does NOT go through FiftyOne, unlike every other source here, and
that is deliberate. The archive is 16.5 GB unpacked and its largest image is
108 MP; loading it into a dataset and exporting it at full size would put tens
of GB into raw/ before anything could shrink it, on a WSL instance with 24 GB
and a training config that sets `cache: ram`. So the resize happens on the way
in, in the same pass that writes the file.

That has a consequence worth stating plainly, because getting it wrong fails
silently. There are two hash spaces:

    zoo/ hashes  ->  roboflow_verdicts.txt, read BEFORE the resize
    raw/ hashes  ->  excluded_*.txt, test_manifest.txt, coverage stamps,
                     computed AFTER the import, on what the merge reads

Resizing changes the bytes and therefore the hash. Look a resized image up in
the verdicts and every lookup misses, nothing is raised, and 285 hand-reviewed
cans come in under whatever label_map.yaml happens to say. The verdict lookup
below runs on the original bytes, before a single pixel moves.

Two of the source's classes cannot be mapped by name at all -- `can` holds
drink cans and food tins, `plastic_box` holds takeaway containers, cups,
cutlery boxes and storage crates -- so they were reviewed image by image and
are absent from label_map.yaml on purpose. Ten more classes are mapped nowhere
and their boxes are dropped. See the roboflow block in label_map.yaml.
"""

from __future__ import annotations

import hashlib
import shutil
from collections import Counter
from dataclasses import dataclass, field
from pathlib import Path

import yaml

from ecosort.classes import class_to_id, load_classes
from ecosort.integrity import (
    DATA_DIR,
    NOVELTY_KEEP,
    NOVELTY_PATH,
    VERDICTS_PATH,
    read_novelty,
    read_verdicts,
)
from ecosort.paths import ensure_fiftyone_env
from ecosort.sources import LabelMap, mapping_for, prepare_export_dir

# The longest edge any image may carry into raw/. See the module docstring for
# why this is not optional. 1280 is chosen against imgsz=320 training: four
# times the training resolution leaves room to raise imgsz later without
# re-fetching, and still turns a 108 MP photograph into roughly 1 MP.
MAX_SIDE = 1280

# Roboflow splits its export three ways. EcoSort does its own splitting in
# 07_merge_split.py, against a held-out set carved by 06_carve_heldout.py, so
# the source's split is not merely unnecessary -- honouring it would put images
# on both sides of a boundary that later gets redrawn.
SOURCE_SPLITS = ("train", "valid", "test")

IMAGE_SUFFIXES = {".jpg", ".jpeg", ".png"}

# Guarded rather than trusted. If the export is regenerated with a class added,
# removed or reordered, every id in every label file shifts, and the verdicts
# and the label_map entries would quietly attach to different objects. The list
# is read from the export's own data.yaml and compared against this one.
EXPECTED_CLASSES = (
    "1 Glass", "2 HDPE", "aluminum_can", "battery", "can", "cardboard_bowl",
    "cardboard_box", "chemical_plastic_bottle", "chemical_plastic_gallon",
    "chemical_spray_can", "light_bulb", "paint_bucket", "plastic_bag",
    "plastic_bottle", "plastic_bottle_cap", "plastic_box", "plastic_cultery",
    "plastic_cup", "plastic_cup_lid", "reuseable_paper", "scrap_paper",
    "scrap_plastic", "snack_bag", "stick", "straw",
)

# Decided per image, never by name. Absent from label_map.yaml on purpose, and
# a box of either class with no verdict is dropped rather than guessed at.
PER_IMAGE_CLASSES = frozenset({"can", "plastic_box"})

# plastic-jsgxs-b58ov's data.yaml, in its order. Guarded exactly as above.
PLASTIC_CLASSES = (
    "object", "plastic bag", "plastic bottle", "plastic container",
    "plastic cup", "plastic straw", "plastic utensil",
)

# battery-kxr6t-fbbnr's data.yaml, in its order. Guarded exactly as above.
BATTERY_CLASSES = (
    "Pouch battery", "battery", "cylindrical battery", "drycell",
    "prismatic battery",
)


@dataclass(frozen=True)
class Export:
    """One Roboflow project: what is specific to it, and nothing else.

    `source` is used everywhere the project is named -- its key in
    label_map.yaml, zoo/<source>/, raw/<source>/ -- and must be the same
    string in all of them. The one source where those drifted apart
    (openimages_v7 vs openimages) needs a comment at every call site to stop
    someone passing the wrong one.
    """

    source: str
    workspace: str
    expected_classes: tuple[str, ...]
    novelty_path: Path
    per_image_classes: frozenset[str] = frozenset()
    verdicts_path: Path | None = None


EXPORTS = {
    "roboflow": Export(
        source="roboflow",
        workspace="goeys-workspace/ai-smart-recycling-assitant",
        expected_classes=EXPECTED_CLASSES,
        novelty_path=NOVELTY_PATH,
        per_image_classes=PER_IMAGE_CLASSES,
        verdicts_path=VERDICTS_PATH,
    ),
    # 8,468 files that are about 1,790 photographs. Most were augmented
    # upstream -- rotated with filled corners, re-lit -- before they reached
    # this export, whose own README says no augmentation was applied, which
    # is true of the export and not of the images. The embedding pass at 0.2
    # caught about 77% of the copies; the rest share a Roboflow filename stem
    # and were caught on that instead. See ai/scripts/probe_source.py.
    #
    # No per-image classes: nothing here is ambiguous by name the way `can`
    # and `plastic_box` were. What IS here that EcoSort no longer has -- cup,
    # straw, utensil -- is simply unmapped, and label_map.yaml says why.
    "roboflow_plastic": Export(
        source="roboflow_plastic",
        workspace="goeys-workspace/plastic-jsgxs-b58ov",
        expected_classes=PLASTIC_CLASSES,
        novelty_path=DATA_DIR / "roboflow_plastic_novelty.txt",
    ),
    # 999 files, 588 originals. The README says no augmentation again, and
    # again that is true of the export only: 394 files are copies of another
    # original, caught on embedding distance and filename stem. The source's
    # five classes are kinds of battery and all map to one EcoSort class --
    # see label_map.yaml. No per-image classes.
    "roboflow_battery": Export(
        source="roboflow_battery",
        workspace="goeys-workspace/battery-kxr6t-fbbnr",
        expected_classes=BATTERY_CLASSES,
        novelty_path=DATA_DIR / "roboflow_battery_novelty.txt",
    ),
}


@dataclass
class Funnel:
    """Every image and box the import saw, and where each one went.

    Printed rather than summarised. Three earlier rounds each turned up
    something only a funnel would show -- a filter that matched nothing, a
    relabel that silently emptied a view, a class whose boxes were all being
    dropped by an area bound nobody had checked against that source.
    """

    export: Export
    images_seen: int = 0
    images_redundant: int = 0
    images_unknown_novelty: int = 0
    images_duplicate: int = 0
    images_no_boxes: int = 0
    images_written: int = 0
    images_resized: int = 0
    images_copied: int = 0
    images_stripped: int = 0
    boxes_seen: int = 0
    boxes_from_polygon: int = 0
    boxes_kept: int = 0
    boxes_discarded_class: int = 0
    boxes_no_verdict: int = 0
    boxes_below_min_area: int = 0
    boxes_above_max_area: int = 0
    boxes_clipped: int = 0
    boxes_degenerate: int = 0
    per_class: Counter = field(default_factory=Counter)

    def report(self) -> None:
        p = f"[{self.export.source}]"
        print(f"{p} images: {self.images_seen} seen")
        print(
            f"{p}   {self.images_redundant} dropped, the clustering pass found "
            f"them redundant"
        )
        if self.images_unknown_novelty:
            print(
                f"{p}   {self.images_unknown_novelty} dropped, absent from "
                f"{self.export.novelty_path.name} (never clustered)"
            )
        print(f"{p}   {self.images_duplicate} dropped, byte-identical to one already taken")
        print(f"{p}   {self.images_no_boxes} dropped, nothing left to label")
        print(
            f"{p}   {self.images_written} written "
            f"({self.images_resized} resized, {self.images_copied} copied unchanged)"
        )
        print(f"{p} boxes: {self.boxes_seen} seen")
        if self.boxes_from_polygon:
            print(
                f"{p}   {self.boxes_from_polygon} of them reduced from a "
                f"segmentation polygon to its bounding box"
            )
        print(f"{p}   {self.boxes_discarded_class} in a class mapped nowhere")
        if self.export.per_image_classes:
            names = "/".join(sorted(self.export.per_image_classes))
            print(f"{p}   {self.boxes_no_verdict} {names} with no per-image verdict")
        print(f"{p}   {self.boxes_below_min_area} under min_box_area")
        print(f"{p}   {self.boxes_above_max_area} over max_box_area")
        if self.boxes_degenerate:
            print(f"{p}   {self.boxes_degenerate} empty once clipped to the frame")
        print(f"{p}   {self.boxes_kept} kept")
        if self.boxes_clipped:
            print(f"{p} clipped {self.boxes_clipped} box(es) back inside the frame")
        if self.images_stripped:
            # The area bounds drop a box without dropping its image, which is
            # the one thing label_map.yaml's class_caps note says not to do:
            # "an unlabelled object in a kept image teaches the detector that
            # the object is background, which is worse than the imbalance".
            # The bounds are global and this source is where the small objects
            # live, so the count is printed rather than buried. If it is large,
            # this source's block in label_map.yaml can carry its own `filters:`
            # override -- that mechanism exists for exactly this.
            print(
                f"{p} NOTE: {self.images_stripped} kept image(s) lost a box to the "
                f"area bounds and now hold an unlabelled object"
            )
        print(f"{p} boxes per class:")
        for name, n in sorted(self.per_class.items(), key=lambda kv: -kv[1]):
            print(f"{p}   {name:<24} {n:5d}")


def export_dir(export: Export) -> Path:
    """The unpacked export under <zoo>/<source>/.

    Globbed rather than named: the directory carries the project's display
    name, spaces and all, and that name changes when the export is regenerated.
    """
    zoo = Path(ensure_fiftyone_env()["FIFTYONE_DATASET_ZOO_DIR"]) / export.source
    found = [d for d in sorted(zoo.glob("*")) if d.is_dir() and (d / "data.yaml").is_file()]
    if not found:
        raise FileNotFoundError(
            f"no unpacked Roboflow export under {zoo}. Download the YOLO26 zip "
            f"from https://universe.roboflow.com/{export.workspace} and unzip it "
            f"there. The export directory is the one holding data.yaml."
        )
    if len(found) > 1:
        raise RuntimeError(
            f"{zoo} holds {len(found)} unpacked exports: {[d.name for d in found]}. "
            f"Keep one. The class order in data.yaml is what every label file's "
            f"ids mean, and two exports can disagree about it."
        )
    return found[0]


def source_classes(
    root: Path, expected: tuple[str, ...] = EXPECTED_CLASSES
) -> tuple[str, ...]:
    """Class id -> name, read from the export's data.yaml and verified.

    The ids inside every label file index into this list. If it stops matching
    `expected` the review is invalid rather than merely stale, so this raises
    instead of warning.
    """
    doc = yaml.safe_load((root / "data.yaml").read_text(encoding="utf-8-sig")) or {}
    names = doc.get("names")
    if not isinstance(names, list) or not names:
        raise ValueError(f"{root / 'data.yaml'} has no usable `names` list")
    names = tuple(str(n) for n in names)
    if names != expected:
        added = sorted(set(names) - set(expected))
        gone = sorted(set(expected) - set(names))
        raise RuntimeError(
            f"{root / 'data.yaml'} does not match the reviewed export.\n"
            f"  added:     {added or 'none'}\n"
            f"  removed:   {gone or 'none'}\n"
            f"  reordered: {not added and not gone}\n"
            f"Every id in every label file indexes this list, and "
            f"the novelty file -- and for `roboflow`, roboflow_verdicts.txt -- "
            f"was written against the old one. Re-run "
            f"ai/scripts/probe_source.py <source> before importing."
        )
    return names


def _read_boxes(
    path: Path, names: tuple[str, ...]
) -> tuple[list[tuple[str, float, float, float, float]], int]:
    """One label file -> ([(source class, cx, cy, w, h)], polygons converted).

    The export mixes two line formats, which is not what a YOLO export usually
    does and is not what this was first written to expect:

        class cx cy w h              a detection box, 93.7% of 20,262 lines
        class x1 y1 x2 y2 ...        a segmentation polygon, the other 6.3%

    A polygon is reduced to its axis-aligned bounding box. EcoSort trains a
    detector, so the mask is not usable as it stands, and its extent is the
    part that carries over. That loses the shape and nothing else -- the box
    it yields is the same box an annotator drawing a rectangle would have got.

    Five columns is read as a box rather than as a two-point polygon. That is
    the YOLO convention, and it agrees with the data: every 5-column line here
    has a width and height that make sense as one.

    Coordinates are left exactly as the source wrote them. They are fractions
    of the image, so a proportional resize does not touch them -- which is the
    whole reason resizing on import is safe.
    """
    out = []
    polygons = 0
    for lineno, raw in enumerate(path.read_text(encoding="utf-8-sig").splitlines(), 1):
        line = raw.strip()
        if not line:
            continue
        parts = line.split()
        if len(parts) < 5 or len(parts) % 2 == 0:
            raise ValueError(
                f"{path}:{lineno} is neither a 5-column box nor an odd-column "
                f"polygon: {raw!r}"
            )
        cid = int(parts[0])
        if not 0 <= cid < len(names):
            raise ValueError(
                f"{path}:{lineno} has class id {cid}, but data.yaml defines "
                f"{len(names)} classes"
            )

        if len(parts) == 5:
            cx, cy, w, h = (float(v) for v in parts[1:])
        else:
            coords = [float(v) for v in parts[1:]]
            xs, ys = coords[0::2], coords[1::2]
            x1, x2 = min(xs), max(xs)
            y1, y2 = min(ys), max(ys)
            cx, cy, w, h = (x1 + x2) / 2, (y1 + y2) / 2, x2 - x1, y2 - y1
            polygons += 1

        out.append((names[cid], cx, cy, w, h))
    return out, polygons


def _clip(
    cx: float, cy: float, w: float, h: float
) -> tuple[tuple[float, float, float, float] | None, bool]:
    """Clip a normalised centre box into the frame -> (box or None, was clipped).

    An overhanging box is not a reason to drop the object -- it really does
    touch the edge, so the box should stop there -- but merge.validate_labels
    refuses any coordinate outside [0,1], so it has to stop here instead.

    A box already inside the frame is returned untouched rather than rebuilt
    from its corners. Rebuilding it looks harmless and is not: (x1+x2)/2 does
    not always give back exactly cx in floating point, so every box would
    report itself as clipped and the count would say 83% when the true figure
    is a fraction of that.
    """
    x1, y1 = cx - w / 2, cy - h / 2
    x2, y2 = cx + w / 2, cy + h / 2
    if x1 >= 0.0 and y1 >= 0.0 and x2 <= 1.0 and y2 <= 1.0:
        return (cx, cy, w, h), False

    x1, y1 = max(0.0, x1), max(0.0, y1)
    x2, y2 = min(1.0, x2), min(1.0, y2)
    if x2 - x1 <= 0 or y2 - y1 <= 0:
        return None, True
    return ((x1 + x2) / 2, (y1 + y2) / 2, x2 - x1, y2 - y1), True


def _write_image(src: Path, dst_dir: Path, stem: str, funnel: Funnel) -> Path:
    """Write the image, shrinking it first if its longest edge exceeds MAX_SIDE.

    An image already within the bound is copied byte for byte rather than
    re-encoded -- re-encoding costs quality for nothing, and that is most of
    the archive -- so it keeps its own suffix. Only a resized image is written
    as JPEG, and only then does the extension become .jpg.
    """
    from PIL import Image

    # PIL refuses images over 2x its 89 MP bomb threshold and warns over 1x.
    # This source's largest image is 108 MP -- exactly the case this module
    # exists to shrink -- so it warns on every run today and would raise
    # outright on anything past 179 MP. The images are a known archive on
    # local disk, not untrusted input, so the guard buys nothing here and the
    # cap is lifted rather than worked around.
    Image.MAX_IMAGE_PIXELS = None

    with Image.open(src) as im:
        longest = max(im.size)
        if longest > MAX_SIDE:
            scale = MAX_SIDE / longest
            size = (max(1, round(im.width * scale)), max(1, round(im.height * scale)))
            dst = dst_dir / f"{stem}.jpg"
            im.convert("RGB").resize(size, Image.LANCZOS).save(
                dst, format="JPEG", quality=92, optimize=True
            )
            funnel.images_resized += 1
            return dst

    dst = dst_dir / f"{stem}{src.suffix.lower()}"
    shutil.copyfile(src, dst)
    funnel.images_copied += 1
    return dst


def fetch(
    out_dir: Path,
    split: str = "train",
    max_samples: int | None = None,
    label_map: LabelMap | None = None,
    seed: int = 0,
    dry_run: bool = False,
    source: str = "roboflow",
) -> Path:
    """Import one Roboflow export into raw/, resizing on the way in."""
    if source not in EXPORTS:
        raise ValueError(f"unknown Roboflow source {source!r}; known: {sorted(EXPORTS)}")
    export = EXPORTS[source]
    lm, mapping = mapping_for(export.source, label_map)

    overlap = sorted(set(mapping) & export.per_image_classes)
    if overlap:
        raise RuntimeError(
            f"label_map.yaml maps {overlap} for {export.source}, but those classes "
            f"are decided per image in {export.verdicts_path.name}. A name-level mapping "
            f"would override nothing and mislead everyone reading the file -- "
            f"remove them from the map."
        )

    root = export_dir(export)
    names = source_classes(root, export.expected_classes)
    unknown = sorted(set(mapping) - set(names))
    if unknown:
        raise ValueError(
            f"label_map.yaml maps {export.source} classes that do not exist in the "
            f"export: {unknown}"
        )

    # Only a project with per-image classes has a verdicts file, and for that
    # project it is required: without it every box of those classes drops.
    verdicts = read_verdicts(export.verdicts_path) if export.verdicts_path else {}
    if export.per_image_classes and not verdicts:
        raise RuntimeError(
            "roboflow_verdicts.txt is empty or missing. Every `can` and "
            "`plastic_box` box would be dropped and the review would be lost; "
            "regenerate it with ai/scripts/roboflow_review.py --export."
        )

    # Required, not optional. Without it this source imports 14,466 images of
    # which 1,992 carry anything new, and the near-duplicate pass does not
    # clean up after it: measured, it let 399 known-redundant images through,
    # because augmented copies sit further apart in embedding space than the
    # threshold allows for. See NOVELTY_PATH in ecosort.integrity.
    novelty = read_novelty(export.novelty_path)
    if not novelty:
        raise RuntimeError(
            f"{export.novelty_path.name} is empty or missing, so nothing says "
            f"which of this source's images are new. Roboflow exports are the "
            f"most redundant sources here -- 86% and 79% so far -- and the "
            f"near-duplicate pass does not catch augmented copies. Generate it "
            f"with ai/scripts/probe_source.py {export.source} --write."
        )

    filters = lm.filters_for(export.source)
    to_id = class_to_id()
    funnel = Funnel(export)

    images = []
    for source_split in SOURCE_SPLITS:
        image_dir = root / source_split / "images"
        if not image_dir.is_dir():
            continue
        images.extend(
            p for p in sorted(image_dir.iterdir()) if p.suffix.lower() in IMAGE_SUFFIXES
        )
    if not images:
        raise FileNotFoundError(f"{root} holds no images under {SOURCE_SPLITS}")

    if max_samples is not None and max_samples < len(images):
        import random

        random.Random(seed).shuffle(images)
        images = sorted(images[:max_samples])

    out = Path(out_dir) / split
    if not dry_run:
        prepare_export_dir(out)
        (out / "images" / "val").mkdir(parents=True)
        (out / "labels" / "val").mkdir(parents=True)

    seen_digests: set[str] = set()
    seen_stems: dict[str, Path] = {}

    for image_path in images:
        funnel.images_seen += 1

        # The zoo hash: the source bytes, before anything resizes them. This is
        # the key the novelty file and any verdicts file use.
        digest = hashlib.sha256(image_path.read_bytes()).hexdigest()

        # Novelty first, so the redundant 86% costs one hash and nothing else --
        # no label parse, no decode, no resize, no bytes in raw/.
        verdict = novelty.get(digest)
        if verdict is None:
            funnel.images_unknown_novelty += 1
            continue
        if verdict != NOVELTY_KEEP:
            funnel.images_redundant += 1
            continue

        if digest in seen_digests:
            funnel.images_duplicate += 1
            continue
        seen_digests.add(digest)
        rules = verdicts.get(digest, {})

        label_path = image_path.parent.parent / "labels" / f"{image_path.stem}.txt"
        if label_path.is_file():
            raw_boxes, polygons = _read_boxes(label_path, names)
            funnel.boxes_from_polygon += polygons
        else:
            raw_boxes = []
        funnel.boxes_seen += len(raw_boxes)

        kept: list[tuple[int, float, float, float, float]] = []
        stripped = False
        for source_class, cx, cy, w, h in raw_boxes:
            if source_class in export.per_image_classes:
                target = rules.get(source_class)
                if target is None:
                    funnel.boxes_no_verdict += 1
                    continue
            else:
                # A per-image verdict still wins if one exists, so a future
                # review round can correct a name-level mapping without having
                # to edit label_map.yaml for a handful of images.
                target = rules.get(source_class) or mapping.get(source_class)
                if target is None:
                    funnel.boxes_discarded_class += 1
                    continue

            box, was_clipped = _clip(cx, cy, w, h)
            if was_clipped:
                funnel.boxes_clipped += 1
            if box is None:
                funnel.boxes_degenerate += 1
                continue
            cx, cy, w, h = box

            area = w * h
            if area < filters.min_box_area:
                funnel.boxes_below_min_area += 1
                stripped = True
                continue
            if area > filters.max_box_area:
                funnel.boxes_above_max_area += 1
                stripped = True
                continue

            kept.append((to_id[target], cx, cy, w, h))
            funnel.per_class[target] += 1
            funnel.boxes_kept += 1

        if not kept:
            funnel.images_no_boxes += 1
            continue
        if stripped:
            funnel.images_stripped += 1

        # Stems have to be unique across the whole export: collect_pairs pairs
        # an image with a label by stem, so a clash would let one image inherit
        # the other's boxes. Roboflow's own `.rf.<hash>` suffix normally makes
        # them unique; this catches the case where it does not.
        stem = image_path.stem
        key = stem.lower()
        if key in seen_stems:
            raise RuntimeError(
                f"two images in the export share the stem {stem!r}:\n"
                f"  {seen_stems[key]}\n  {image_path}\n"
                f"They would resolve to one label file in raw/."
            )
        seen_stems[key] = image_path

        if not dry_run:
            _write_image(image_path, out / "images" / "val", stem, funnel)
            (out / "labels" / "val" / f"{stem}.txt").write_text(
                "".join(f"{cid} {cx:.6f} {cy:.6f} {w:.6f} {h:.6f}\n" for cid, cx, cy, w, h in kept),
                encoding="utf-8",
                newline="\n",
            )
        funnel.images_written += 1

    funnel.report()

    if dry_run:
        print(f"[{export.source}] dry run; nothing written")
        return out

    # names comes from load_classes(), never from a list written out here --
    # a hand-copied class order is how every id silently shifts by one.
    (out / "dataset.yaml").write_text(
        yaml.safe_dump(
            {
                "names": dict(enumerate(load_classes())),
                "path": str(out.resolve()),
                "val": "./images/val/",
            },
            sort_keys=True,
        ),
        encoding="utf-8",
        newline="\n",
    )

    written = len(list((out / "images" / "val").iterdir()))
    labels = len(list((out / "labels" / "val").iterdir()))
    if written != funnel.images_written or labels != funnel.images_written:
        raise RuntimeError(
            f"expected {funnel.images_written} images and label files in {out}, "
            f"found {written} and {labels}"
        )
    print(f"[{export.source}] exported {written} images / {labels} label files -> {out}")
    return out
