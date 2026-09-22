#!/usr/bin/env python3
"""Evaluate a trained .pt against the held-out test set and record the result.

    python ai/scripts/09_eval_heldout.py ~/ecosort-runs/<run>/weights/best.pt
    python ai/scripts/09_eval_heldout.py <weights> --write-card 0.1.0

This exists because the numbers that get quoted in the report were, until now,
produced by an ad-hoc `yolo val` invocation and written down by hand. A number
nobody can re-derive is not a result.

Runs in the training venv (~/ecosort-venv), not the export venv -- it needs
ultralytics with a working torch, and the export venv deliberately has neither
a GPU nor the training dependency set.

Three things this reports that ultralytics does not:

1. **Classes with no held-out instances at all**, called out by name. Averaging
   silently skips them, so a class can be trained on thousands of boxes, never
   evaluated, and still leave a healthy-looking overall figure behind.
2. **The overall mAP50 alongside the count of classes it actually averages**,
   because that is the number most likely to be quoted without its caveat.
3. **An overall that excludes classes with too few held-out instances to
   score.** `06_carve_heldout.py` already marks those UNMEASURABLE; this script
   used to average them in regardless, which for the 13-class model of
   2026-08-24 meant reporting 0.520 over 13 classes when the nine measurable
   ones averaged 0.629. Both
   scripts now take the threshold from `ecosort.measurement`, which is the
   whole point -- there is deliberately no flag to override it here, because a
   threshold two scripts can disagree about is how this went wrong the first
   time.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

import yaml

import _bootstrap

from ecosort.classes import load_classes
from ecosort.integrity import MANIFEST_PATH, assert_test_set_current, read_not_measured
from ecosort.measurement import (
    MIN_HELDOUT_INSTANCES,
    count_instances,
    unmeasurable_label,
    label_dir_for,
    partition,
    subset_mean,
)
from ecosort.paths import load_paths

TAG = _bootstrap.tag(__file__)

REPO_ROOT = Path(__file__).resolve().parents[2]
MODELS_DIR = REPO_ROOT / "models"


def heldout_root(dataset_yaml: Path) -> Path:
    """Where dataset.yaml points `test:`, which is what `model.val` just read.

    Deliberately not `paths.yaml`'s `test_images`: the two are written from the
    same value today, but the instances counted here have to be the instances
    that were scored, and only dataset.yaml can say what those were.
    """
    doc = yaml.safe_load(dataset_yaml.read_text(encoding="utf-8-sig")) or {}
    entry = doc.get("test")
    if not entry:
        raise ValueError(
            f"{dataset_yaml} has no `test:` split. Re-run `make data` with a "
            f"held-out set carved by 06_carve_heldout.py."
        )
    test_path = Path(str(entry).strip()).expanduser()
    if not test_path.is_absolute():
        root = Path(str(doc.get("path", dataset_yaml.parent))).expanduser()
        test_path = root / test_path
    return test_path


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("weights", type=Path, help="best.pt from a training run")
    ap.add_argument("--imgsz", type=int, default=320)
    ap.add_argument("--batch", type=int, default=64)
    ap.add_argument("--manifest", type=Path, default=MANIFEST_PATH)
    ap.add_argument(
        "--write-card",
        metavar="VERSION",
        help="write the metrics into models/<VERSION>/model_card.json, and take "
        "the inference head to score from that card",
    )
    ap.add_argument("--json", type=Path, help="also dump the full result as JSON")
    ap.add_argument(
        "--head",
        choices=["end2end", "one2many+nms"],
        default=None,
        help="which inference head to score. Defaults to the one recorded in "
        "the model card when --write-card is given, otherwise the weights' own.",
    )
    ap.add_argument(
        "--nms-iou",
        type=float,
        default=None,
        help="IoU for the one2many+nms head; defaults to the card's value",
    )
    args = ap.parse_args()

    if not args.weights.exists():
        print(f"{TAG} weights not found: {args.weights}", file=sys.stderr)
        return 1

    # The same guard the merge uses. Evaluation is where a stale held-out set
    # does its damage: the old ids stay in range, nothing raises, and the model
    # is scored against ground truth that means something else. That is not
    # hypothetical -- it once produced a confident mAP50 of 0.008.
    assert_test_set_current(args.manifest)

    paths = load_paths()
    dataset_yaml = paths.path("dataset") / "dataset.yaml"
    if not dataset_yaml.exists():
        print(f"{TAG} {dataset_yaml} not found; run `make data` first", file=sys.stderr)
        return 1

    names = load_classes()

    # The weights carry the NMS-free head; the shipped export usually does not.
    # Scoring the wrong one writes numbers into the card that describe a model
    # nobody is going to run -- and it would not look wrong, just optimistic or
    # pessimistic by a couple of points. So the card decides.
    card_path = MODELS_DIR / args.write_card / "model_card.json" if args.write_card else None
    card = None
    if card_path is not None:
        if not card_path.exists():
            print(f"{TAG} no model card at {card_path}", file=sys.stderr)
            return 1
        card = json.loads(card_path.read_text(encoding="utf-8-sig"))

    head = args.head or (card or {}).get("output", {}).get("head") or "end2end"
    nms_iou = args.nms_iou
    if nms_iou is None:
        nms_iou = (card or {}).get("output", {}).get("nms_iou") or 0.6

    from ultralytics import YOLO

    print(f"{TAG} {args.weights}")
    print(f"{TAG} held-out split of {dataset_yaml} @ imgsz={args.imgsz}")
    model = YOLO(str(args.weights))

    if head == "end2end":
        print(f"{TAG} head=end2end (NMS-free); iou is not used")
        val_kwargs = {}
    else:
        # DetectionModel.end2end is a property whose setter propagates to the
        # detect head, and DetectValidator reads it to decide whether to run NMS.
        model.model.end2end = False
        if model.model.end2end:
            print(f"{TAG} could not switch the head off end2end", file=sys.stderr)
            return 1
        print(f"{TAG} head=one2many+nms iou={nms_iou}")
        val_kwargs = {"iou": nms_iou}

    res = model.val(
        data=str(dataset_yaml),
        split="test",
        imgsz=args.imgsz,
        batch=args.batch,
        verbose=False,
        project=str(paths.path("runs_root")),
        name="heldout_eval",
        exist_ok=True,
        **val_kwargs,
    )

    scored: dict[str, dict[str, float]] = {}
    for slot, class_id in enumerate(res.box.ap_class_index):
        scored[names[class_id]] = {
            "map50": round(float(res.box.ap50[slot]), 4),
            "map50_95": round(float(res.box.ap[slot]), 4),
        }

    # Counted from the ground truth rather than read off the validator, so the
    # denominator behind every figure below can be re-derived by anyone holding
    # the split.
    instances = count_instances(label_dir_for(heldout_root(dataset_yaml)), names)
    measurable, unmeasurable = partition(instances)
    scored_measurable = [n for n in measurable if n in scored]

    # ap_class_index only lists classes the held-out set actually contains.
    # Anything missing from it was never evaluated, which is different from
    # scoring zero and must not be reported as if it were.
    unevaluated = [n for n in names if n not in scored]

    print(f"\n{TAG} {'class':<22}{'instances':>10}{'mAP50':>9}{'mAP50-95':>11}   status")
    print(f"{TAG} " + "-" * 71)
    for name in names:
        row = scored.get(name)
        if row is None:
            status = "not evaluated"
        elif name not in measurable:
            status = unmeasurable_label()
        else:
            status = ""
        cells = (
            (f"{row['map50']:>9.3f}{row['map50_95']:>11.3f}")
            if row is not None
            else f"{'--':>9}{'--':>11}"
        )
        print(f"{TAG} {name:<22}{instances[name]:>10}{cells}   {status}")

    headline = {
        "map50": subset_mean(scored, measurable, "map50"),
        "map50_95": subset_mean(scored, measurable, "map50_95"),
    }
    # ultralytics' own overall: every class present in the split, however few
    # instances it has. Reported second, and never on its own.
    all_classes = {
        "map50": round(float(res.box.map50), 4),
        "map50_95": round(float(res.box.map), 4),
    }

    if headline["map50"] is None:
        print(
            f"\n{TAG} NOTHING IS MEASURABLE: no class reached "
            f"{MIN_HELDOUT_INSTANCES} held-out instances, so there is no "
            f"figure here worth quoting. Re-carve, or get more source data."
        )
    else:
        print(
            f"\n{TAG} mAP50 {headline['map50']:.3f} "
            f"(mAP50-95 {headline['map50_95']:.3f}) over the "
            f"{len(scored_measurable)} class(es) with at least "
            f"{MIN_HELDOUT_INSTANCES} held-out instances."
        )
        print(f"{TAG} That is the number to quote.")

    # A class with no instances because the carve skipped it is a decision;
    # one with too few because the sources hold too few is a data problem.
    # Reporting the first as the second sends the reader looking for a dataset
    # that was never missing.
    skipped = sorted(read_not_measured() & set(names))
    thin = [n for n in unmeasurable if n not in skipped]

    if skipped:
        print(
            f"\n{TAG} {len(skipped)} class(es) were skipped at the carve, so "
            f"they are not measured here on purpose: {', '.join(skipped)}"
        )
        print(
            f"{TAG} They still train. This run says nothing about them, "
            f"neither that they work nor that they do not."
        )

    if thin:
        listed = ", ".join(f"{n} ({instances[n]})" for n in thin)
        print(
            f"\n{TAG} {len(thin)} class(es) are excluded from it, with "
            f"fewer than {MIN_HELDOUT_INSTANCES} held-out instances: {listed}"
        )
        print(
            f"{TAG} Averaging them in as well gives {all_classes['map50']:.3f}, "
            f"which is ultralytics' own overall. That figure does not measure "
            f"those classes -- it measures which handful of images happened to "
            f"land in the split. They need more source data, not a different "
            f"carve."
        )

    silent = [n for n in unevaluated if n not in skipped]
    if silent:
        print(
            f"{TAG} {len(silent)} class(es) have no held-out instances at "
            f"all, so they are absent from every average above rather than "
            f"scored zero in one: {', '.join(silent)}"
        )

    payload = {
        "source_weights": str(args.weights),
        "split": "test (held-out)",
        "imgsz": args.imgsz,
        "heldout_head": head,
        # The headline pair. Deliberately the measurable-only mean, because
        # this is the key anything downstream reaches for first.
        "heldout_map50": headline["map50"],
        "heldout_map50_95": headline["map50_95"],
        "heldout_classes_scored": len(scored_measurable),
        "heldout_classes_total": len(names),
        "heldout_min_instances": MIN_HELDOUT_INSTANCES,
        "heldout_map50_all_classes": all_classes["map50"],
        "heldout_map50_95_all_classes": all_classes["map50_95"],
        "heldout_unmeasurable": unmeasurable,
        "heldout_unevaluated": unevaluated,
        "heldout_instances": instances,
        "heldout_per_class": {n: scored.get(n) for n in names},
    }

    if args.json:
        args.json.parent.mkdir(parents=True, exist_ok=True)
        args.json.write_text(
            json.dumps(payload, indent=2) + "\n", encoding="utf-8", newline="\n"
        )
        print(f"{TAG} wrote {args.json}")

    if args.write_card:
        assert card is not None and card_path is not None  # loaded above

        if card.get("classes") != names:
            print(
                f"{TAG} {card_path} was exported for a different class list; "
                f"re-export before attaching metrics to it",
                file=sys.stderr,
            )
            return 1

        metrics = dict(card.get("metrics") or {})
        metrics.update({k: v for k, v in payload.items() if k.startswith("heldout_")})
        card["metrics"] = metrics
        card_path.write_text(
            json.dumps(card, indent=2) + "\n", encoding="utf-8", newline="\n"
        )
        print(f"{TAG} metrics written into {card_path}")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
