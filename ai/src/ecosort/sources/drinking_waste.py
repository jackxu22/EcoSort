"""Drinking Waste Classification (Kaggle) -> EcoSort's 5 classes, YOLOv5 export.

arkadiyhacks/drinking-waste-classification: ~4800 photographs of single drink
containers, already annotated in YOLO format. It is the closest public source
to how EcoSort is actually used -- one container held up and photographed --
and it is where the metal class finally gets enough data: 1059 aluminium can
boxes against 606 from TACO and the HF source combined.

Downloading needs a Kaggle login. The CLI's OAuth flow (`kaggle auth login`)
caches credentials locally, so nothing here handles a token.

The archive ships class ids, not names. The id -> name mapping was recovered by
cross-referencing the filename prefix of every label file with the ids inside
it, not assumed:

    0 AluCan   1 Glass   2 HDPEM   3 PET
"""

from __future__ import annotations

from pathlib import Path

from ecosort.classes import load_classes
from ecosort.paths import ensure_fiftyone_env
from ecosort.sources import (
    LabelMap,
    assert_export_landed,
    assert_labels_remain,
    detections_field,
    drop_duplicate_images,
    load_label_map,
    prepare_export_dir,
    report_stage,
)

SOURCE = "drinking_waste"
KAGGLE_REF = "arkadiyhacks/drinking-waste-classification"

# Verified against the data, see the module docstring.
CLASS_IDS = {0: "AluCan", 1: "Glass", 2: "HDPEM", 3: "PET"}

IMAGE_SUFFIXES = {".jpg", ".jpeg", ".png"}


def _yolo_dir() -> Path:
    zoo = ensure_fiftyone_env()["FIFTYONE_DATASET_ZOO_DIR"]
    root = Path(zoo) / "drinking_waste" / "Images_of_Waste" / "YOLO_imgs"
    if not root.is_dir():
        raise FileNotFoundError(
            f"{root} not found. Download it first:\n"
            f"  kaggle datasets download {KAGGLE_REF} --unzip "
            f"-p {Path(zoo) / 'drinking_waste'}"
        )
    return root


def _read_label(path: Path) -> tuple[list[tuple[str, list[float]]], int, int]:
    """YOLO cx,cy,w,h (normalised) -> FiftyOne's top-left x,y,w,h.

    Returns (boxes, clipped, dropped).

    3.9% of this archive's boxes run past the image edge. Most overshoot by a
    fraction of a pixel, but some are substantial -- one aluminium can is
    annotated 1.047 of the image tall. They are clipped rather than kept: the
    object really does touch the edge, so the box should stop there, and
    merge.validate_labels refuses anything outside [0,1] anyway.
    """
    out: list[tuple[str, list[float]]] = []
    clipped = dropped = 0

    for lineno, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = raw.strip()
        if not line:
            continue
        parts = line.split()
        if len(parts) != 5:
            raise ValueError(f"{path}:{lineno} is not a 5-column YOLO label: {raw!r}")
        cid = int(parts[0])
        if cid not in CLASS_IDS:
            raise ValueError(
                f"{path}:{lineno} has class id {cid}, but this archive only "
                f"defines {sorted(CLASS_IDS)}"
            )
        cx, cy, w, h = (float(v) for v in parts[1:])

        x1, y1 = cx - w / 2, cy - h / 2
        x2, y2 = cx + w / 2, cy + h / 2
        if x1 < 0 or y1 < 0 or x2 > 1 or y2 > 1:
            clipped += 1
            x1, y1 = max(0.0, x1), max(0.0, y1)
            x2, y2 = min(1.0, x2), min(1.0, y2)

        if x2 - x1 <= 0 or y2 - y1 <= 0:
            dropped += 1
            continue
        out.append((CLASS_IDS[cid], [x1, y1, x2 - x1, y2 - y1]))

    return out, clipped, dropped


def fetch(
    out_dir: Path,
    split: str = "train",
    max_samples: int | None = None,
    label_map: LabelMap | None = None,
    seed: int = 0,
) -> Path:
    """Read the downloaded archive, filter, relabel, export YOLOv5."""
    ensure_fiftyone_env()

    import fiftyone as fo
    from fiftyone import ViewField as F

    lm = label_map or load_label_map()
    mapping = lm.mapping(SOURCE)
    if not mapping:
        raise RuntimeError(f"{SOURCE} is disabled or has an empty map in label_map.yaml")

    unknown = sorted(set(mapping) - set(CLASS_IDS.values()))
    if unknown:
        raise ValueError(
            f"label_map.yaml maps {SOURCE} classes that do not exist: {unknown}. "
            f"Valid: {sorted(CLASS_IDS.values())}"
        )

    root = _yolo_dir()
    label_files = sorted(p for p in root.glob("*.txt"))
    if max_samples is not None and max_samples < len(label_files):
        import random

        random.Random(seed).shuffle(label_files)
        label_files = sorted(label_files[:max_samples])

    name = f"ecosort-drinkingwaste-{split}"
    if fo.dataset_exists(name):
        fo.delete_dataset(name)
    dataset = fo.Dataset(name)

    samples = []
    missing_image = skipped_suffix = total_clipped = total_dropped = 0
    for label_path in label_files:
        image_path = None
        for suffix in (".jpg", ".JPG", ".jpeg", ".png"):
            candidate = label_path.with_suffix(suffix)
            if candidate.exists():
                image_path = candidate
                break
        if image_path is None:
            # A few HEIC files ship without a JPEG twin; PIL cannot read them.
            if any(label_path.with_suffix(s).exists() for s in (".HEIC", ".heic")):
                skipped_suffix += 1
            else:
                missing_image += 1
            continue

        boxes, clipped, dropped = _read_label(label_path)
        total_clipped += clipped
        total_dropped += dropped
        detections = [fo.Detection(label=native, bounding_box=box) for native, box in boxes]
        if detections:
            samples.append(
                fo.Sample(
                    filepath=str(image_path),
                    ground_truth=fo.Detections(detections=detections),
                )
            )

    if missing_image or skipped_suffix:
        print(
            f"[drinking_waste] skipped {missing_image} labels with no image and "
            f"{skipped_suffix} HEIC-only entries"
        )
    if total_clipped or total_dropped:
        print(
            f"[drinking_waste] clipped {total_clipped} boxes to the image bounds, "
            f"dropped {total_dropped} that were empty afterwards"
        )
    samples, duplicates = drop_duplicate_images(samples)
    if duplicates:
        print(f"[drinking_waste] dropped {duplicates} images duplicated under another name")

    dataset.add_samples(samples)
    dataset.persistent = True

    field = detections_field(dataset)
    print(f"[drinking_waste] filter funnel ({len(dataset)} images):")
    view = report_stage(
        dataset.filter_labels(field, F("label").is_in(sorted(mapping))),
        field,
        "class whitelist",
    )

    f = lm.filters_for(SOURCE)
    area = F("bounding_box")[2] * F("bounding_box")[3]
    if f.min_box_area > 0:
        view = report_stage(
            view.filter_labels(field, area >= f.min_box_area, only_matches=False),
            field,
            f"area >= {f.min_box_area}",
        )
    if f.max_box_area < 1.0:
        view = report_stage(
            view.filter_labels(field, area <= f.max_box_area, only_matches=False),
            field,
            f"area <= {f.max_box_area}",
        )

    view = report_stage(
        view.match(F(f"{field}.detections").length() > 0), field, "images with boxes"
    )
    assert_labels_remain(view, field, SOURCE)

    export_name = f"{name}-export"
    if fo.dataset_exists(export_name):
        fo.delete_dataset(export_name)
    exported = view.clone(name=export_name, persistent=True)
    _relabel(exported, field, mapping)

    out = prepare_export_dir(Path(out_dir) / split)
    exported.export(
        export_dir=str(out),
        dataset_type=fo.types.YOLOv5Dataset,
        label_field=field,
        classes=load_classes(),
        split="val",
    )

    n_images, n_labels = assert_export_landed(out, len(exported), SOURCE)
    print(f"[drinking_waste] exported {n_images} images / {n_labels} label files -> {out}")
    return out


def _relabel(view, field: str, mapping: dict[str, str]) -> None:
    for sample in view.iter_samples(progress=True, autosave=True):
        dets = sample[field]
        if dets is None:
            continue
        for det in dets.detections:
            det.label = mapping[det.label]
