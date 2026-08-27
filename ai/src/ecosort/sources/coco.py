"""COCO 2017 -> EcoSort's classes, exported as YOLOv5 format.

Same shape-vs-material mismatch as Open Images, and slightly sneakier here:
`cup` covers ceramic mugs, glass tumblers, paper cups and plastic cups, and
ceramic is not one of our classes. See docs/decisions/0002-label-mapping.md;
COCO is disabled because of it.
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
    load_label_map,
    prepare_export_dir,
    report_stage,
)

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

    # Keep it inspectable in the FiftyOne App after the process exits.
    dataset.persistent = True

    field = detections_field(dataset)
    print(f"[coco] filter funnel ({len(dataset)} images downloaded):")
    view = report_stage(
        dataset.filter_labels(field, F("label").is_in(sorted(mapping))),
        field,
        "class whitelist",
    )

    # COCO has no IsGroupOf / IsDepiction / IsInside; only iscrowd and
    # min_box_area have equivalents here.
    view = report_stage(
        view.filter_labels(field, F("iscrowd") != 1, only_matches=False),
        field,
        "not iscrowd",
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

    # Materialize before relabelling -- see the note in openimages.py: a lazy
    # view filtered on label values cannot survive having those values rewritten.
    # Mirrors drop_existing_dataset above: these scripts must be re-runnable.
    export_name = f"ecosort-coco-{split}-export"
    if fo.dataset_exists(export_name):
        fo.delete_dataset(export_name)
    exported = view.clone(name=export_name, persistent=True)
    _relabel(exported, field, mapping)

    out = prepare_export_dir(Path(out_dir) / split)
    exported.export(
        export_dir=str(out),
        dataset_type=fo.types.YOLOv5Dataset,
        label_field=field,
        classes=load_classes(),  # class order has exactly one source
        split="val",
    )

    n_images, n_labels = assert_export_landed(out, len(exported), SOURCE)
    print(f"[coco] exported {n_images} images / {n_labels} label files -> {out}")
    return out


def _relabel(view, field: str, mapping: dict[str, str]) -> None:
    for sample in view.iter_samples(progress=True, autosave=True):
        dets = sample[field]
        if dets is None:
            continue
        for det in dets.detections:
            det.label = mapping[det.label]
