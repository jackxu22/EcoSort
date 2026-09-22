"""Fetching and normalization for each public dataset source.

All data comes from public datasets. Self-collected data is not allowed.

    openimages_v7    FiftyOne zoo, shape-labelled -- only `Box` and the
                     organic classes survived 0002
    taco             annotations from GitHub, images from Flickr URLs
    hf_garbage       a public parquet on the Hugging Face hub
    drinking_waste   Kaggle; must be downloaded by hand first
    roboflow         a manual download, and the only one that does not go
                     through FiftyOne
    coco             mapped but `enabled: false`, kept for a per-image review

Each source module does exactly one job: pull the source down, rewrite its
native class names into EcoSort's classes per label_map.yaml, and export
YOLOv5 format. Cross-source merging, dedupe, splitting and the leakage check
all happen in ecosort.merge -- and nothing downstream of raw/ knows which of
these produced a directory, which is what lets a source be added or retired
without touching the merge.
"""

from __future__ import annotations

import shutil
from dataclasses import dataclass, field
from pathlib import Path

import yaml

CONFIG_PATH = Path(__file__).resolve().parents[3] / "configs" / "label_map.yaml"


@dataclass(frozen=True)
class Filters:
    """Parsed `filters:` block from label_map.yaml.

    min/max_box_area are fractions of the image. Both bounds matter, for
    different reasons -- see the derivation in configs/label_map.yaml.
    """

    exclude_is_group_of: bool = True
    exclude_is_depiction: bool = True
    exclude_is_inside: bool = True
    min_box_area: float = 0.0
    max_box_area: float = 1.0
    openimages_source_whitelist: tuple[str, ...] = ()

    def __post_init__(self) -> None:
        if not 0.0 <= self.min_box_area < self.max_box_area <= 1.0:
            raise ValueError(
                f"need 0 <= min_box_area ({self.min_box_area}) < max_box_area "
                f"({self.max_box_area}) <= 1"
            )


def _build_filters(raw: dict, base: Filters | None = None) -> Filters:
    """Parse a filters block, falling back to `base` for anything unset."""
    b = base or Filters()
    return Filters(
        exclude_is_group_of=bool(raw.get("exclude_is_group_of", b.exclude_is_group_of)),
        exclude_is_depiction=bool(raw.get("exclude_is_depiction", b.exclude_is_depiction)),
        exclude_is_inside=bool(raw.get("exclude_is_inside", b.exclude_is_inside)),
        min_box_area=float(raw.get("min_box_area", b.min_box_area)),
        max_box_area=float(raw.get("max_box_area", b.max_box_area)),
        openimages_source_whitelist=tuple(
            raw.get("openimages_source_whitelist", b.openimages_source_whitelist)
        ),
    )


@dataclass(frozen=True)
class LabelMap:
    version: str
    filters: Filters
    sources: dict = field(default_factory=dict)
    class_caps: dict = field(default_factory=dict)
    crowd_limits: dict = field(default_factory=dict)

    def mapping(self, source: str) -> dict[str, str]:
        """Native class name -> EcoSort class name. Empty when the source is
        disabled."""
        spec = self.sources.get(source) or {}
        if not spec.get("enabled", False):
            return {}
        return dict(spec.get("map") or {})

    def filters_for(self, source: str) -> Filters:
        """Global filters, with any per-source overrides applied.

        Sources photograph genuinely different things -- TACO's median box is
        34px at imgsz=320, Open Images' is 83px -- so a source occasionally
        needs to deviate. The global block stays the definition of what a
        deployment-like box looks like; an override is a documented exception.
        """
        spec = self.sources.get(source) or {}
        override = spec.get("filters")
        if not override:
            return self.filters
        return _build_filters(override, base=self.filters)


def load_label_map(path: Path = CONFIG_PATH) -> LabelMap:
    from ecosort.classes import load_classes

    doc = yaml.safe_load(Path(path).read_text(encoding="utf-8-sig")) or {}

    label_map = LabelMap(
        version=str(doc.get("version", "unknown")),
        filters=_build_filters(doc.get("filters") or {}),
        sources=doc.get("sources") or {},
        class_caps={str(k): int(v) for k, v in (doc.get("class_caps") or {}).items()},
        crowd_limits={
            str(k): int(v) for k, v in (doc.get("crowd_limits") or {}).items()
        },
    )

    # Validate every per-source override now, so a typo fails at load time
    # rather than midway through a multi-GB download.
    for source_name in label_map.sources:
        label_map.filters_for(source_name)

    # Every mapping target must exist in classes.yaml, otherwise the export
    # silently drops those annotations.
    known = set(load_classes())
    for block in ("class_caps", "crowd_limits"):
        for name in getattr(label_map, block):
            if name not in known:
                raise ValueError(
                    f"label_map.yaml: {block} names {name!r}, which is not in "
                    f"classes.yaml (valid: {sorted(known)})"
                )
    for name, limit in label_map.crowd_limits.items():
        # A limit of 1 would drop every image holding the class at all, which
        # is deleting the class by a side door. 2 is the least that still
        # means "crowded".
        if limit < 2:
            raise ValueError(
                f"label_map.yaml: crowd_limits.{name} is {limit}; it must be at "
                f"least 2, or it removes every image of the class"
            )
    for source_name, spec in label_map.sources.items():
        for native, ours in (spec.get("map") or {}).items():
            if ours not in known:
                raise ValueError(
                    f"label_map.yaml: {source_name}.{native} -> {ours!r}, but "
                    f"{ours!r} is not in classes.yaml (valid: {sorted(known)})"
                )

    return label_map


def mapping_for(
    source: str, label_map: LabelMap | None = None
) -> tuple[LabelMap, dict[str, str]]:
    """The label map, and this source's native-name -> EcoSort-class mapping.

    Every fetcher opens with this. It raises rather than returning an empty
    mapping, because `enabled: false` and a missing `map:` both mean "do not
    fetch this", and a fetcher that exported nothing would otherwise look like
    a successful run that happened to find no data.

    Not bundled with ensure_fiftyone_env(), which the modules still call
    themselves: that one has to happen before `import fiftyone`, because
    fiftyone reads those env vars at import time, and hiding an ordering
    constraint inside a helper is how it stops being obeyed.
    """
    lm = label_map or load_label_map()
    mapping = lm.mapping(source)
    if not mapping:
        raise RuntimeError(
            f"{source} is disabled or has an empty map in label_map.yaml; "
            f"nothing to fetch"
        )
    return lm, mapping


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


def drop_duplicate_images(samples: list) -> tuple[list, int]:
    """Keep one sample per unique image content. Returns (kept, dropped).

    Two of the three sources ship the same photograph under two filenames --
    75 such pairs in Drinking Waste, 302 in the HF garbage set. Nothing
    downstream notices until the held-out split is carved by filename, which
    puts one copy in training and the other in test; assert_no_leakage then
    correctly refuses to proceed. Deduplicate before a split exists to be
    confused by.
    """
    from ecosort.integrity import sha256_of

    seen: set[str] = set()
    kept = []
    for sample in samples:
        digest = sha256_of(Path(sample.filepath))
        if digest in seen:
            continue
        seen.add(digest)
        kept.append(sample)
    return kept, len(samples) - len(kept)


def prepare_export_dir(out: Path) -> Path:
    """Empty the export directory before writing to it.

    FiftyOne's exporter merges into whatever is already there. Re-running with
    different filters therefore leaves the previously-exported images behind,
    and a stale image with no matching label file is not inert -- YOLO reads it
    as a background sample.
    """
    out = Path(out)
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    return out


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
