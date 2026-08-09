"""Fetching and normalization for each public dataset source.

All data comes from public datasets (Open Images V7 / COCO / Objects365).
Self-collected data is not allowed.

Each source module does exactly one job: pull the source down, rewrite its
native class names into EcoSort's 5 classes per label_map.yaml, and export
YOLOv5 format. Cross-source merging, dedupe, splitting and the leakage check
all happen in ecosort.merge.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path

import yaml

CONFIG_PATH = Path(__file__).resolve().parents[3] / "configs" / "label_map.yaml"


@dataclass(frozen=True)
class Filters:
    """Parsed `filters:` block from label_map.yaml."""

    exclude_is_group_of: bool = True
    exclude_is_depiction: bool = True
    exclude_is_inside: bool = True
    min_box_area: float = 0.0
    openimages_source_whitelist: tuple[str, ...] = ()


@dataclass(frozen=True)
class LabelMap:
    version: str
    filters: Filters
    sources: dict = field(default_factory=dict)

    def mapping(self, source: str) -> dict[str, str]:
        """Native class name -> EcoSort class name. Empty when the source is
        disabled."""
        spec = self.sources.get(source) or {}
        if not spec.get("enabled", False):
            return {}
        return dict(spec.get("map") or {})


def load_label_map(path: Path = CONFIG_PATH) -> LabelMap:
    from ecosort.classes import load_classes

    doc = yaml.safe_load(Path(path).read_text(encoding="utf-8-sig")) or {}
    raw_filters = doc.get("filters") or {}

    filters = Filters(
        exclude_is_group_of=bool(raw_filters.get("exclude_is_group_of", True)),
        exclude_is_depiction=bool(raw_filters.get("exclude_is_depiction", True)),
        exclude_is_inside=bool(raw_filters.get("exclude_is_inside", True)),
        min_box_area=float(raw_filters.get("min_box_area", 0.0)),
        openimages_source_whitelist=tuple(
            raw_filters.get("openimages_source_whitelist") or ()
        ),
    )

    label_map = LabelMap(
        version=str(doc.get("version", "unknown")),
        filters=filters,
        sources=doc.get("sources") or {},
    )

    # Every mapping target must exist in classes.yaml, otherwise the export
    # silently drops those annotations.
    known = set(load_classes())
    for source_name, spec in label_map.sources.items():
        for native, ours in (spec.get("map") or {}).items():
            if ours not in known:
                raise ValueError(
                    f"label_map.yaml: {source_name}.{native} -> {ours!r}, but "
                    f"{ours!r} is not in classes.yaml (valid: {sorted(known)})"
                )

    return label_map


def report_stage(view, field: str, label: str):
    """Print how many labels survive one filter stage, and return the view.

    This exists because of a real failure: the openimages_source_whitelist
    filter matched nothing, silently removed all 427 labels, and 01 still
    printed "done" and exited 0 after exporting an empty dataset. Per-stage
    counts make an over-aggressive filter obvious the moment it happens.
    """
    count = view.count(f"{field}.detections")
    print(f"    {label:<26} labels={count:>7}  images={len(view)}")
    return view


def assert_labels_remain(view, field: str, source: str) -> None:
    """Refuse to export an empty dataset."""
    if view.count(f"{field}.detections") == 0:
        raise RuntimeError(
            f"{source}: the filters in configs/label_map.yaml removed every "
            f"label. The per-stage counts above show which one. Refusing to "
            f"export an empty dataset -- fix the filters and re-run."
        )


def assert_export_landed(out: Path, expected_images: int, source: str) -> tuple[int, int]:
    """Verify the export actually reached disk. Returns (images, label files).

    Checking the in-memory view is not enough. Twice now a view reported
    hundreds of surviving labels and still wrote nothing: once because a filter
    matched an attribute FiftyOne does not carry, once because relabelling
    invalidated the lazy view that was being exported. Both times the script
    exited 0. Count the files instead of trusting the object.
    """
    images = [p for p in (out / "images").rglob("*") if p.is_file()]
    label_dir = out / "labels"
    labels = [p for p in label_dir.rglob("*.txt")] if label_dir.is_dir() else []

    if not images or not labels:
        raise RuntimeError(
            f"{source}: {expected_images} images passed the filters, but the "
            f"export wrote {len(images)} image(s) and {len(labels)} label "
            f"file(s) to {out}. Refusing to report success on an empty export."
        )
    return len(images), len(labels)


def attribute_present(dataset, field: str, name: str) -> bool:
    """Does this detection attribute actually exist on the loaded data?

    FiftyOne's zoo importers do not necessarily carry every column of the
    source dataset. Open Images' CSVs have a `Source` column; the importer
    drops it. Filtering on an absent attribute is always false, so it removes
    everything rather than erroring.
    """
    for sample in dataset.iter_samples():
        dets = sample[field]
        if dets is None or not dets.detections:
            continue
        return name in dets.detections[0].to_dict()
    return False


def detections_field(dataset) -> str:
    """Work out which field holds Detections on a FiftyOne dataset.

    Open Images uses `detections`, COCO uses `ground_truth`. Hardcoding either
    breaks the moment you switch sources, so this inspects the schema instead.
    """
    import fiftyone as fo

    candidates = [
        name
        for name, f in dataset.get_field_schema().items()
        if isinstance(f, fo.EmbeddedDocumentField)
        and issubclass(f.document_type, fo.Detections)
    ]
    if not candidates:
        raise RuntimeError(f"dataset {dataset.name} has no Detections field")
    # Prefer the well-known names, otherwise take the first.
    for preferred in ("ground_truth", "detections"):
        if preferred in candidates:
            return preferred
    return candidates[0]
