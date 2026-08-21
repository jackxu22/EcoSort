#!/usr/bin/env python3
"""Evaluate a trained .pt against the held-out test set and record the result.

    python ai/scripts/08_eval_heldout.py ~/ecosort-runs/<run>/weights/best.pt
    python ai/scripts/08_eval_heldout.py <weights> --write-card 0.1.0

This exists because the numbers that get quoted in the report were, until now,
produced by an ad-hoc `yolo val` invocation and written down by hand. A number
nobody can re-derive is not a result.

Runs in the training venv (~/ecosort-venv), not the export venv -- it needs
ultralytics with a working torch, and the export venv deliberately has neither
a GPU nor the training dependency set.

Two things this reports that ultralytics does not:

1. **Classes with no held-out instances at all**, called out by name. Averaging
   silently skips them, so a class can be trained on thousands of boxes, never
   evaluated, and still leave a healthy-looking overall figure behind.
2. **The overall mAP50 alongside the count of classes it actually averages**,
   because that is the number most likely to be quoted without its caveat.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort.classes import load_classes  # noqa: E402
from ecosort.integrity import MANIFEST_PATH, assert_test_set_current  # noqa: E402
from ecosort.paths import load_paths  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
MODELS_DIR = REPO_ROOT / "models"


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
        print(f"[08] weights not found: {args.weights}", file=sys.stderr)
        return 1

    # The same guard the merge uses. Evaluation is where a stale held-out set
    # does its damage: the old ids stay in range, nothing raises, and the model
    # is scored against ground truth that means something else. That is not
    # hypothetical -- it once produced a confident mAP50 of 0.008.
    assert_test_set_current(args.manifest)

    paths = load_paths()
    dataset_yaml = paths.path("dataset") / "dataset.yaml"
    if not dataset_yaml.exists():
        print(f"[08] {dataset_yaml} not found; run `make data` first", file=sys.stderr)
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
            print(f"[08] no model card at {card_path}", file=sys.stderr)
            return 1
        card = json.loads(card_path.read_text(encoding="utf-8-sig"))

    head = args.head or (card or {}).get("output", {}).get("head") or "end2end"
    nms_iou = args.nms_iou
    if nms_iou is None:
        nms_iou = (card or {}).get("output", {}).get("nms_iou") or 0.6

    from ultralytics import YOLO

    print(f"[08] {args.weights}")
    print(f"[08] held-out split of {dataset_yaml} @ imgsz={args.imgsz}")
    model = YOLO(str(args.weights))

    if head == "end2end":
        print("[08] head=end2end (NMS-free); iou is not used")
        val_kwargs = {}
    else:
        # DetectionModel.end2end is a property whose setter propagates to the
        # detect head, and DetectValidator reads it to decide whether to run NMS.
        model.model.end2end = False
        if model.model.end2end:
            print("[08] could not switch the head off end2end", file=sys.stderr)
            return 1
        print(f"[08] head=one2many+nms iou={nms_iou}")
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

    # ap_class_index only lists classes the held-out set actually contains.
    # Anything missing from it was never evaluated, which is different from
    # scoring zero and must not be reported as if it were.
    unevaluated = [n for n in names if n not in scored]

    print(f"\n[08] {'class':<16}{'mAP50':>9}{'mAP50-95':>11}")
    for name in names:
        row = scored.get(name)
        if row is None:
            print(f"[08] {name:<16}{'--':>9}{'not evaluated':>15}")
        else:
            print(f"[08] {name:<16}{row['map50']:>9.3f}{row['map50_95']:>11.3f}")

    overall = {
        "map50": round(float(res.box.map50), 4),
        "map50_95": round(float(res.box.map), 4),
    }
    print(
        f"\n[08] overall mAP50 {overall['map50']:.3f} "
        f"(mAP50-95 {overall['map50_95']:.3f}), averaged over "
        f"{len(scored)} of {len(names)} classes"
    )

    if unevaluated:
        print(
            f"[08] WARNING: {len(unevaluated)} class(es) have no held-out "
            f"instances and are absent from that average, NOT scored zero in "
            f"it: {', '.join(unevaluated)}"
        )
        print(
            "[08] They are trained but unmeasured. Either extend the held-out "
            "set (03_merge_split.py --rebuild-test-manifest) or state the gap "
            "wherever these numbers are quoted."
        )

    payload = {
        "source_weights": str(args.weights),
        "split": "test (held-out)",
        "imgsz": args.imgsz,
        "heldout_head": head,
        "heldout_map50": overall["map50"],
        "heldout_map50_95": overall["map50_95"],
        "heldout_classes_scored": len(scored),
        "heldout_classes_total": len(names),
        "heldout_unevaluated": unevaluated,
        "heldout_per_class": {n: scored.get(n) for n in names},
    }

    if args.json:
        args.json.parent.mkdir(parents=True, exist_ok=True)
        args.json.write_text(
            json.dumps(payload, indent=2) + "\n", encoding="utf-8", newline="\n"
        )
        print(f"[08] wrote {args.json}")

    if args.write_card:
        assert card is not None and card_path is not None  # loaded above

        if card.get("classes") != names:
            print(
                f"[08] {card_path} was exported for a different class list; "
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
        print(f"[08] metrics written into {card_path}")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
