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
