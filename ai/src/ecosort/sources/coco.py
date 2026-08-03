"""COCO 2017 -> EcoSort's 5 classes, exported as YOLOv5 format.

Same shape-vs-material mismatch as Open Images, and slightly sneakier here:
`cup` covers ceramic mugs, glass tumblers, paper cups and plastic cups, and
ceramic is not one of our 5 classes. See the TODO at the bottom of
configs/label_map.yaml.
"""

from __future__ import annotations

from pathlib import Path

from ecosort.classes import load_classes
from ecosort.paths import ensure_fiftyone_env
from ecosort.sources import LabelMap, detections_field, load_label_map

SOURCE = "coco"
ZOO_NAME = "coco-2017"


def fetch(
    out_dir: Path,
    split: str = "train",
    max_samples: int | None = None,
    label_map: LabelMap | None = None,
    seed: int = 0,
) -> Path:
    """Download -> filter -> relabel -> export YOLOv5 into out_dir/<split>."""
    # Must happen before fiftyone is imported: it reads the env var at import.
    ensure_fiftyone_env()

    import fiftyone as fo
    import fiftyone.zoo as foz
    from fiftyone import ViewField as F

    lm = label_map or load_label_map()
    mapping = lm.mapping(SOURCE)
    if not mapping:
        raise RuntimeError(f"{SOURCE} is disabled or has an empty map in label_map.yaml")

    dataset = foz.load_zoo_dataset(
        ZOO_NAME,
        split=split,
        label_types=["detections"],
        classes=sorted(mapping),
        max_samples=max_samples,
        seed=seed,
        shuffle=max_samples is not None,
        dataset_name=f"ecosort-coco-{split}",
        drop_existing_dataset=True,
    )

    field = detections_field(dataset)
    view = dataset.filter_labels(field, F("label").is_in(sorted(mapping)))

    # COCO has no IsGroupOf / IsDepiction / IsInside; only iscrowd and
    # min_box_area have equivalents here.
    view = view.filter_labels(field, F("iscrowd") != 1, only_matches=False)

    min_area = lm.filters.min_box_area
    if min_area > 0:
        area = F("bounding_box")[2] * F("bounding_box")[3]
        view = view.filter_labels(field, area >= min_area, only_matches=False)

    view = view.match(F(f"{field}.detections").length() > 0)

    _relabel(view, field, mapping)

    out = Path(out_dir) / split
    out.mkdir(parents=True, exist_ok=True)
    view.export(
        export_dir=str(out),
        dataset_type=fo.types.YOLOv5Dataset,
        label_field=field,
        classes=load_classes(),  # class order has exactly one source
        split="val",
    )
    return out


def _relabel(view, field: str, mapping: dict[str, str]) -> None:
    for sample in view.iter_samples(progress=True, autosave=True):
        dets = sample[field]
        if dets is None:
            continue
        for det in dets.detections:
            det.label = mapping[det.label]
