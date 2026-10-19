#!/usr/bin/env python3
"""Select, convert and copy Daily Quiz pool images from two Roboflow exports.

One-off selection step behind seed-daily-quiz-pool.cjs (see this directory's
README and android/FIRESTORE.md). Prerequisites, unzipped as YOLOv8 exports
under ai/data/roboflow_exports/ (gitignored -- these are raw dataset dumps,
never committed):

    ai/data/roboflow_exports/Waste_v1/      goeys-workspace/waste-hsysm-a1tue
    ai/data/roboflow_exports/battery_v1/    goeys-workspace/battery-kxr6t-fbbnr

Run from anywhere; paths below are relative to this file, not the caller's cwd:

    python3 build_daily_quiz_pool_manifest.py

Writes PER_CATEGORY images per WasteCategory bucket into
android/public/daily_quiz_images/pool/ and a manifest
(daily_quiz_pool_manifest.json, next to this script and already committed --
small text, not image bytes) for seed-daily-quiz-pool.cjs to read. Re-running
reshuffles the sample (same SEED, so it is in fact deterministic) and
overwrites both the pool images and the manifest; it does not clean up a
previous run's files under a different naming scheme.
"""
import json
import random
import shutil
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
EXPORTS = ROOT / "ai" / "data" / "roboflow_exports"
POOL_DIR = ROOT / "android" / "public" / "daily_quiz_images" / "pool"
MANIFEST_PATH = Path(__file__).resolve().parent / "daily_quiz_pool_manifest.json"

PER_CATEGORY = 20
SEED = 20261010

WASTE_CLASSES = {
    0: ("metal", "metal"),
    1: ("paper_paper", "paper"),
    2: ("plastic", "plastic"),
    4: ("paper_cardboard", "paper"),
    5: ("glass", "glass"),
}
BATTERY_CLASSES = {
    0: ("battery", "e_waste"),
    1: ("battery", "e_waste"),
    2: ("battery", "e_waste"),
    3: ("battery", "e_waste"),
    4: ("battery", "e_waste"),
}


def iter_single_object_labels(dataset_dir, class_map):
    for split in ("train", "valid", "test"):
        labels_dir = dataset_dir / split / "labels"
        images_dir = dataset_dir / split / "images"
        if not labels_dir.exists():
            continue
        for label_path in sorted(labels_dir.glob("*.txt")):
            text = label_path.read_text().strip()
            if not text:
                continue
            lines = [ln for ln in text.splitlines() if ln.strip()]
            if len(lines) != 1:
                continue
            parts = lines[0].split()
            class_id = int(parts[0])
            if class_id not in class_map:
                continue
            coords = [float(v) for v in parts[1:]]
            if len(coords) == 4:
                # plain YOLO bbox: cx, cy, w, h -> four corner points
                cx, cy, w, h = coords
                xs = [cx - w / 2, cx + w / 2]
                ys = [cy - h / 2, cy + h / 2]
            elif len(coords) >= 6 and len(coords) % 2 == 0:
                xs = coords[0::2]
                ys = coords[1::2]
            else:
                continue
            image_path = images_dir / (label_path.stem + ".jpg")
            if not image_path.exists():
                found = False
                for ext in (".jpeg", ".png"):
                    candidate = images_dir / (label_path.stem + ext)
                    if candidate.exists():
                        image_path = candidate
                        found = True
                        break
                if not found:
                    continue
            yield image_path, class_id, class_map[class_id], xs, ys


def bbox_from_points(xs, ys):
    left = max(0.0, min(xs))
    right = min(1.0, max(xs))
    top = max(0.0, min(ys))
    bottom = min(1.0, max(ys))
    return {"left": round(left, 6), "top": round(top, 6), "right": round(right, 6), "bottom": round(bottom, 6)}


def collect(dataset_dir, class_map):
    buckets = {}
    labels = {}
    for image_path, class_id, (bucket, category), xs, ys in iter_single_object_labels(dataset_dir, class_map):
        bbox = bbox_from_points(xs, ys)
        if (bbox["right"] - bbox["left"]) * (bbox["bottom"] - bbox["top"]) > 0.97:
            continue
        buckets.setdefault(bucket, []).append((image_path, bbox))
        labels[bucket] = category
    return buckets, labels


def main():
    random.seed(SEED)
    POOL_DIR.mkdir(parents=True, exist_ok=True)

    waste_buckets, waste_labels = collect(EXPORTS / "Waste_v1", WASTE_CLASSES)
    battery_buckets, battery_labels = collect(EXPORTS / "battery_v1", BATTERY_CLASSES)

    print("Candidate counts:")
    for bucket, items in waste_buckets.items():
        print(f"  {bucket} ({waste_labels[bucket]}): {len(items)}")
    for bucket, items in battery_buckets.items():
        print(f"  {bucket} ({battery_labels[bucket]}): {len(items)}")

    by_category = {}
    for bucket, items in waste_buckets.items():
        by_category.setdefault(waste_labels[bucket], []).append((bucket, items))
    for bucket, items in battery_buckets.items():
        by_category.setdefault(battery_labels[bucket], []).append((bucket, items))

    manifest = []
    counters = {}

    for category, bucket_lists in sorted(by_category.items()):
        n_sub = len(bucket_lists)
        per_sub = [PER_CATEGORY // n_sub] * n_sub
        for i in range(PER_CATEGORY - sum(per_sub)):
            per_sub[i % n_sub] += 1

        chosen = []
        for (bucket, items), want in zip(bucket_lists, per_sub):
            pool = items[:]
            random.shuffle(pool)
            chosen.extend(pool[:want])

        for image_path, bbox in chosen:
            counters[category] = counters.get(category, 0) + 1
            seq = counters[category]
            dest_name = f"{category}_{seq:02d}{image_path.suffix.lower()}"
            dest_path = POOL_DIR / dest_name
            shutil.copyfile(image_path, dest_path)
            manifest.append({
                "id": f"{category}_{seq:02d}",
                "filename": dest_name,
                "category": category,
                "bounding_box": bbox,
                "source_file": image_path.name,
            })

    MANIFEST_PATH.write_text(json.dumps(manifest, indent=2))

    print("\nSelected per category:")
    for category, count in sorted(counters.items()):
        print(f"  {category}: {count}")
    print(f"\n{len(manifest)} images copied into {POOL_DIR}")
    print(f"Manifest written to {MANIFEST_PATH}")


if __name__ == "__main__":
    main()
