"""Hugging Face garbage detection parquet -> EcoSort's 5 classes, YOLOv5 export.

Source: dmedhi/garbage-image-classification-detection (CC-BY-4.0), 3094 train
rows of 640x640 tabletop photographs with material-level classes -- Glass,
Paper, Plastic, Metal, Cardboard. It is here to fix what TACO cannot: TACO
contributes only 83 glass annotations, this one has 736.

Its domain also sits closer to EcoSort's: single objects photographed close up
on a plain surface, rather than TACO's litter shot from standing height.

Two things were verified before writing this, because both fail silently:
  - bbox is COCO xywh, not xyxy. Assuming xyxy satisfies a plausibility check
    on 74% of boxes while still being wrong on all of them.
  - Public HF parquet files download without authentication, so no credential
    handling is involved.
"""

from __future__ import annotations

import io
import urllib.request
from pathlib import Path

from ecosort.classes import load_classes
from ecosort.paths import ensure_fiftyone_env
from ecosort.sources import (
    LabelMap,
    assert_export_landed,
    assert_labels_remain,
    detections_field,
    load_label_map,
    prepare_export_dir,
    report_stage,
)

SOURCE = "hf_garbage"
REPO = "dmedhi/garbage-image-classification-detection"
PARQUET_URL = "https://huggingface.co/datasets/{repo}/resolve/main/data/{split}-00000-of-00001.parquet"
SPLIT_FILES = {"train": "train", "validation": "validation"}


def _cache_dir() -> Path:
    zoo = ensure_fiftyone_env()["FIFTYONE_DATASET_ZOO_DIR"]
    cache = Path(zoo) / "hf_garbage"
    (cache / "images").mkdir(parents=True, exist_ok=True)
    return cache


def _parquet(cache: Path, split: str) -> Path:
    remote = SPLIT_FILES.get(split)
    if remote is None:
        raise ValueError(f"unknown split {split!r}; expected one of {sorted(SPLIT_FILES)}")
    path = cache / f"{remote}.parquet"
    if not path.exists():
        url = PARQUET_URL.format(repo=REPO, split=remote)
        print(f"[hf_garbage] downloading {url}")
        urllib.request.urlretrieve(url, path)  # noqa: S310
    return path


def fetch(
    out_dir: Path,
    split: str = "train",
    max_samples: int | None = None,
    label_map: LabelMap | None = None,
    seed: int = 0,
) -> Path:
    """Decode the parquet to disk, filter, relabel, export YOLOv5."""
    ensure_fiftyone_env()

    import fiftyone as fo
    import pandas as pd
    from fiftyone import ViewField as F
    from PIL import Image

    lm = label_map or load_label_map()
    mapping = lm.mapping(SOURCE)
    if not mapping:
        raise RuntimeError(f"{SOURCE} is disabled or has an empty map in label_map.yaml")

    cache = _cache_dir()
    df = pd.read_parquet(_parquet(cache, split))

    unknown = sorted(set(mapping) - set(df["class_name"].unique()))
    if unknown:
        raise ValueError(
            f"label_map.yaml maps classes absent from {REPO}: {unknown}. "
            f"Present: {sorted(df['class_name'].unique())}"
        )

    df = df[df["class_name"].isin(mapping)]
    if max_samples is not None and max_samples < len(df):
        df = df.sample(n=max_samples, random_state=seed)
    if df.empty:
        raise RuntimeError(f"no {REPO} rows match the mapping in label_map.yaml")

    images_dir = cache / "images" / split
    images_dir.mkdir(parents=True, exist_ok=True)

    name = f"ecosort-hfgarbage-{split}"
    if fo.dataset_exists(name):
        fo.delete_dataset(name)
    dataset = fo.Dataset(name)

    samples = []
    skipped = 0
    for _, row in df.iterrows():
        blob = row["image"]["bytes"]
        image = Image.open(io.BytesIO(blob))
        width, height = image.size
        dest = images_dir / f"{split}_{int(row['label']):02d}_{len(samples):05d}.jpg"
        if not dest.exists():
            image.convert("RGB").save(dest, quality=92)

        detections = []
        for box in row["bbox"]:
            # COCO xywh in absolute pixels -> FiftyOne's normalized [x, y, w, h]
            x, y, w, h = (float(v) for v in box)
            if w <= 0 or h <= 0:
                skipped += 1
                continue
            detections.append(
                fo.Detection(
                    label=str(row["class_name"]),
                    bounding_box=[x / width, y / height, w / width, h / height],
                )
            )
        if detections:
            samples.append(
                fo.Sample(filepath=str(dest), ground_truth=fo.Detections(detections=detections))
            )

    if skipped:
        print(f"[hf_garbage] skipped {skipped} boxes with non-positive width/height")
    dataset.add_samples(samples)
    dataset.persistent = True

    field = detections_field(dataset)
    print(f"[hf_garbage] filter funnel ({len(dataset)} images decoded):")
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
    print(f"[hf_garbage] exported {n_images} images / {n_labels} label files -> {out}")
    return out


def _relabel(view, field: str, mapping: dict[str, str]) -> None:
    for sample in view.iter_samples(progress=True, autosave=True):
        dets = sample[field]
        if dets is None:
            continue
        for det in dets.detections:
            det.label = mapping[det.label]
