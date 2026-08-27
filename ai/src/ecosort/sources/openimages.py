"""Open Images V7 -> EcoSort's classes, exported as YOLOv5 format.

Open Images classes describe SHAPE (Bottle, Box); ours describe MATERIAL
(plastic_bottle, glass_bottle). No amount of code fixes that mismatch -- see
docs/decisions/0002-label-mapping.md, and the STILL OPEN note at the bottom of
configs/label_map.yaml for the one mapping that survived it. This module only
executes the mapping the config states, and makes no clever inferences of its
own.
"""

from __future__ import annotations

from pathlib import Path

from ecosort.classes import load_classes
from ecosort.paths import ensure_fiftyone_env
from ecosort.sources import (
    LabelMap,
    assert_export_landed,
    assert_labels_remain,
    attribute_present,
    detections_field,
    load_label_map,
    prepare_export_dir,
    report_stage,
)

SOURCE = "openimages_v7"
ZOO_NAME = "open-images-v7"


def fetch(
    out_dir: Path,
    split: str = "train",
    max_samples: int | None = None,
    label_map: LabelMap | None = None,
    seed: int = 0,
) -> Path:
    """Download -> filter -> relabel -> export YOLOv5 into out_dir/<split>.

    Returns the export directory. max_samples=None means the full split, which
    is large -- use a small sample for the visual spot check first.
    """
    # Must happen before fiftyone is imported: it reads the env var at import.
    ensure_fiftyone_env()

    import fiftyone as fo
    import fiftyone.zoo as foz
    from fiftyone import ViewField as F

    lm = label_map or load_label_map()
    mapping = lm.mapping(SOURCE)
    if not mapping:
        raise RuntimeError(
            f"{SOURCE} is disabled or has an empty map in label_map.yaml; "
            f"nothing to fetch"
        )

    dataset = foz.load_zoo_dataset(
        ZOO_NAME,
        split=split,
        label_types=["detections"],
        classes=sorted(mapping),
        max_samples=max_samples,
        seed=seed,
        shuffle=max_samples is not None,
        dataset_name=f"ecosort-oiv7-{split}",
        drop_existing_dataset=True,
    )

    # Keep it around after the process exits so `fiftyone app launch` can show
    # it -- that is the whole point of the small-sample visual spot check.
    dataset.persistent = True

    field = detections_field(dataset)
    print(f"[openimages] filter funnel ({len(dataset)} images downloaded):")
    view = report_stage(
        dataset.filter_labels(field, F("label").is_in(sorted(mapping))),
        field,
        "class whitelist",
    )

    f = lm.filters_for(SOURCE)
    # These attributes are Open Images' annotation-quality flags. Compare with
    # `!= True` rather than `== False`: a missing value is None, and None means
    # "this problem was not flagged", which should pass.
    if f.exclude_is_group_of:
        view = report_stage(
            view.filter_labels(field, F("IsGroupOf") != True, only_matches=False),  # noqa: E712
            field,
            "not IsGroupOf",
        )
    if f.exclude_is_depiction:
        view = report_stage(
            view.filter_labels(field, F("IsDepiction") != True, only_matches=False),  # noqa: E712
            field,
            "not IsDepiction",
        )
    if f.exclude_is_inside:
        view = report_stage(
            view.filter_labels(field, F("IsInside") != True, only_matches=False),  # noqa: E712
            field,
            "not IsInside",
        )
    if f.openimages_source_whitelist:
        # An empty whitelist means "do not filter" (see the config comment).
        # FiftyOne's importer drops Open Images' `Source` column, and filtering
        # on an attribute that is not there matches nothing -- which silently
        # deletes every label instead of failing. Check before filtering.
        if not attribute_present(dataset, field, "Source"):
            raise RuntimeError(
                "configs/label_map.yaml sets openimages_source_whitelist="
                f"{list(f.openimages_source_whitelist)}, but FiftyOne's Open "
                "Images importer does not carry a `Source` attribute on "
                "detections, so this filter would remove every label. Set it "
                "to [] , or filter the raw annotation CSV yourself."
            )
        allowed = list(f.openimages_source_whitelist)
        view = report_stage(
            view.filter_labels(field, F("Source").is_in(allowed), only_matches=False),
            field,
            "Source whitelist",
        )
    # bounding_box is [x, y, w, h] in normalized coords, so w*h is the fraction
    # of the image the box covers.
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

    # Drop images left with no boxes at all after filtering.
    view = report_stage(
        view.match(F(f"{field}.detections").length() > 0), field, "images with boxes"
    )
    assert_labels_remain(view, field, SOURCE)

    # Materialize before relabelling. FiftyOne views are lazy: they re-evaluate
    # against the database whenever they are used. This view is defined by
    # `label in ("Bottle", "Tin can", ...)`, and _relabel rewrites exactly those
    # values to paper/plastic/metal/..., so exporting the view afterwards would
    # match nothing and silently write an empty dataset.
    # Mirrors drop_existing_dataset above: these scripts must be re-runnable.
    export_name = f"ecosort-oiv7-{split}-export"
    if fo.dataset_exists(export_name):
        fo.delete_dataset(export_name)
    exported = view.clone(name=export_name, persistent=True)
    _relabel(exported, field, mapping)

    out = prepare_export_dir(Path(out_dir) / split)
    exported.export(
        export_dir=str(out),
        dataset_type=fo.types.YOLOv5Dataset,
        label_field=field,
        classes=load_classes(),  # force our class order; never let the exporter sort
        split="val",  # YOLOv5Dataset only knows train/val; merge re-splits anyway
    )

    n_images, n_labels = assert_export_landed(out, len(exported), SOURCE)
    print(f"[openimages] exported {n_images} images / {n_labels} label files -> {out}")
    return out


def _relabel(view, field: str, mapping: dict[str, str]) -> None:
    """Rewrite Open Images' native class names into EcoSort names in place."""
    for sample in view.iter_samples(progress=True, autosave=True):
        dets = sample[field]
        if dets is None:
            continue
        for det in dets.detections:
            det.label = mapping[det.label]
