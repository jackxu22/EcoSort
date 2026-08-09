"""TACO (Trash Annotations in Context) -> EcoSort's 5 classes, YOLOv5 export.

Why this source exists: Open Images and COCO organise classes by SHAPE, so
`Bottle` covers both plastic and glass and there is no way to recover the
difference. TACO is a litter dataset, so its taxonomy is already material-aware
-- `Clear plastic bottle`, `Glass bottle` and `Drink can` are separate
categories. That is exactly the axis EcoSort needs.

Unlike Open Images and COCO, TACO is not in the FiftyOne zoo, so the download
is ours to do: annotations come from GitHub (COCO format, MIT licence) and the
images from Flickr URLs listed inside them.
"""

from __future__ import annotations

import json
import random
import shutil
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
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

SOURCE = "taco"
REPO_DATA = "https://raw.githubusercontent.com/pedropro/TACO/master/data"
ANNOTATIONS = "annotations.json"

# Flickr occasionally 404s on individual images; a handful of losses is normal
# and not worth failing the run over. A large fraction means something else is
# wrong (network, rate limiting) and should stop the pipeline.
MAX_DOWNLOAD_FAILURE_RATE = 0.10
_TIMEOUT = 30


def _cache_dir() -> Path:
    """TACO lives beside the FiftyOne zoo, under data_root -- not in the repo."""
    zoo = ensure_fiftyone_env()["FIFTYONE_DATASET_ZOO_DIR"]
    cache = Path(zoo) / "taco"
    cache.mkdir(parents=True, exist_ok=True)
    return cache


def _fetch_annotations(cache: Path) -> dict:
    """Download annotations.json once, then reuse it."""
    path = cache / ANNOTATIONS
    if not path.exists():
        print(f"[taco] downloading {ANNOTATIONS}")
        urllib.request.urlretrieve(f"{REPO_DATA}/{ANNOTATIONS}", path)  # noqa: S310
    return json.loads(path.read_text(encoding="utf-8"))


def _subset(doc: dict, keep_categories: set[int], max_samples: int | None, seed: int) -> dict:
    """Restrict the COCO document to images that carry a category we want.

    Done before downloading anything: TACO's images are full-resolution phone
    photos, and there is no reason to pull the ones made entirely of cigarette
    butts when the mapping does not use that category.
    """
    wanted_ann = [a for a in doc["annotations"] if a["category_id"] in keep_categories]
    image_ids = {a["image_id"] for a in wanted_ann}

    images = [im for im in doc["images"] if im["id"] in image_ids]
    if max_samples is not None and max_samples < len(images):
        random.Random(seed).shuffle(images)
        images = images[:max_samples]
        image_ids = {im["id"] for im in images}
        wanted_ann = [a for a in wanted_ann if a["image_id"] in image_ids]

    # TACO's file names are only unique within their batch directory
    # (batch_1/000097.jpg and batch_2/000097.JPG both exist), and the YOLOv5
    # exporter flattens directories. Flatten the name ourselves, keeping the
    # batch in it, so nothing downstream can collide -- including on
    # case-insensitive filesystems, hence the lowercased suffix.
    seen: set[str] = set()
    for im in images:
        raw = Path(im["file_name"])
        flat = f"{'__'.join(raw.parts[:-1] + (raw.stem,))}{raw.suffix.lower()}"
        if flat in seen:
            raise RuntimeError(f"TACO file name still collides after flattening: {flat}")
        seen.add(flat)
        im["flat_name"] = flat

    return {
        "info": doc.get("info", {}),
        "licenses": doc.get("licenses", []),
        "categories": [c for c in doc["categories"] if c["id"] in keep_categories],
        "images": images,
        "annotations": wanted_ann,
    }


def _download_images(images: list[dict], data_dir: Path, workers: int = 16) -> tuple[int, int]:
    """Fetch the images referenced by the annotations. Returns (ok, failed).

    Prefers flickr_640_url: we train at 320px, so the VGA copies carry every
    pixel the model will ever see and download several times faster than the
    originals.
    """

    def one(image: dict) -> bool:
        dest = data_dir / image["flat_name"]
        if dest.exists() and dest.stat().st_size > 0:
            return True
        url = image.get("flickr_640_url") or image.get("flickr_url")
        if not url:
            return False
        dest.parent.mkdir(parents=True, exist_ok=True)
        tmp = dest.with_suffix(dest.suffix + ".part")
        try:
            urllib.request.urlretrieve(url, tmp)  # noqa: S310
            tmp.replace(dest)
            return True
        except (urllib.error.URLError, urllib.error.HTTPError, OSError):
            tmp.unlink(missing_ok=True)
            return False

    ok = failed = 0
    with ThreadPoolExecutor(max_workers=workers) as pool:
        futures = [pool.submit(one, im) for im in images]
        for i, fut in enumerate(as_completed(futures), 1):
            if fut.result():
                ok += 1
            else:
                failed += 1
            if i % 100 == 0 or i == len(futures):
                print(f"[taco] images {i}/{len(futures)}  ok={ok} failed={failed}")
    return ok, failed


def fetch(
    out_dir: Path,
    split: str = "train",
    max_samples: int | None = None,
    label_map: LabelMap | None = None,
    seed: int = 0,
) -> Path:
    """Download -> filter -> relabel -> export YOLOv5 into out_dir/<split>.

    `split` is a directory label only. TACO ships no official split; the
    train/val cut is made later, deterministically, by ecosort.merge.
    """
    ensure_fiftyone_env()

    import fiftyone as fo
    from fiftyone import ViewField as F

    lm = label_map or load_label_map()
    mapping = lm.mapping(SOURCE)
    if not mapping:
        raise RuntimeError(f"{SOURCE} is disabled or has an empty map in label_map.yaml")

    cache = _cache_dir()
    doc = _fetch_annotations(cache)

    by_name = {c["name"]: c["id"] for c in doc["categories"]}
    unknown = sorted(set(mapping) - set(by_name))
    if unknown:
        raise ValueError(
            f"label_map.yaml maps TACO categories that do not exist: {unknown}. "
            f"Valid names are in {cache / ANNOTATIONS} under `categories`."
        )
    keep_ids = {by_name[name] for name in mapping}

    subset = _subset(doc, keep_ids, max_samples, seed)
    print(
        f"[taco] {len(subset['images'])} images / {len(subset['annotations'])} "
        f"annotations match the mapping"
    )
    if not subset["images"]:
        raise RuntimeError("no TACO images match the mapping in label_map.yaml")

    data_dir = cache / "images"
    ok, failed = _download_images(subset["images"], data_dir)
    if ok == 0:
        raise RuntimeError(f"every TACO image download failed ({failed} attempts)")
    if failed / (ok + failed) > MAX_DOWNLOAD_FAILURE_RATE:
        raise RuntimeError(
            f"{failed}/{ok + failed} TACO image downloads failed, over the "
            f"{MAX_DOWNLOAD_FAILURE_RATE:.0%} threshold. Flickr losing a few "
            f"images is expected; losing this many is not. Check the network "
            f"and re-run -- already-downloaded files are skipped."
        )

    # Drop records whose image never arrived, or the COCO importer will fail.
    present = {im["id"] for im in subset["images"] if (data_dir / im["flat_name"]).exists()}
    subset["images"] = [im for im in subset["images"] if im["id"] in present]
    subset["annotations"] = [a for a in subset["annotations"] if a["image_id"] in present]

    # The importer resolves images by file_name, so point it at the flat names.
    for im in subset["images"]:
        im["file_name"] = im.pop("flat_name")

    labels_path = cache / f"annotations_subset_{split}.json"
    labels_path.write_text(json.dumps(subset), encoding="utf-8")

    name = f"ecosort-taco-{split}"
    if fo.dataset_exists(name):
        fo.delete_dataset(name)
    dataset = fo.Dataset.from_dir(
        dataset_type=fo.types.COCODetectionDataset,
        data_path=str(data_dir),
        labels_path=str(labels_path),
        name=name,
        label_types=["detections"],
    )
    dataset.persistent = True

    field = detections_field(dataset)
    print(f"[taco] filter funnel ({len(dataset)} images downloaded):")
    view = report_stage(
        dataset.filter_labels(field, F("label").is_in(sorted(mapping))),
        field,
        "class whitelist",
    )

    # TACO carries none of Open Images' quality flags; iscrowd and box area are
    # the only filters that transfer.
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
        classes=load_classes(),  # class order has exactly one source
        split="val",
    )

    n_images, n_labels = assert_export_landed(out, len(exported), SOURCE)
    print(f"[taco] exported {n_images} images / {n_labels} label files -> {out}")
    return out


def _relabel(view, field: str, mapping: dict[str, str]) -> None:
    for sample in view.iter_samples(progress=True, autosave=True):
        dets = sample[field]
        if dets is None:
            continue
        for det in dets.detections:
            det.label = mapping[det.label]


def clear_cache() -> None:
    """Delete the downloaded TACO images and annotations."""
    shutil.rmtree(_cache_dir(), ignore_errors=True)
