#!/usr/bin/env python3
"""Generate the Android labels.txt from classes.yaml and verify the models/ contract.

labels.txt is never written by hand (invariant 2). Editing it does not raise --
it just makes the app label every plastic bottle "paper".

    python ai/scripts/11_gen_labels_txt.py --version 0.1.0     # generate
    python ai/scripts/11_gen_labels_txt.py --verify-all        # verify the triple
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from ecosort.classes import load_classes, write_labels_txt  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
MODELS_DIR = REPO_ROOT / "models"
REQUIRED = ("ecosort.tflite", "labels.txt", "model_card.json")


def verify(model_dir: Path) -> list[str]:
    """Check one models/<version>/ directory. Empty list means it passed."""
    problems: list[str] = []
    expected = load_classes()

    for name in REQUIRED:
        if not (model_dir / name).exists():
            problems.append(f"missing {name}")
    if problems:
        return problems

    # The team spans Windows and Linux, where editors readily add a BOM. A BOM
    # in labels.txt makes the Android side read class 0 as U+FEFF followed by
    # "paper": it never raises, it just never matches. Report that specifically
    # rather than only saying "mismatch".
    labels_bytes = (model_dir / "labels.txt").read_bytes()
    if labels_bytes.startswith(b"\xef\xbb\xbf"):
        problems.append(
            "labels.txt has a UTF-8 BOM; the Android side would read '\\ufeffpaper'"
        )
    if b"\r" in labels_bytes:
        problems.append(
            "labels.txt uses CRLF line endings; class names would carry a "
            "trailing '\\r'"
        )

    actual = labels_bytes.decode("utf-8-sig").splitlines()
    actual = [line.strip() for line in actual if line.strip()]
    if actual != expected:
        problems.append(
            f"labels.txt does not match classes.yaml\n"
            f"      classes.yaml: {expected}\n"
            f"      labels.txt:   {actual}"
        )

    try:
        card = json.loads(
            (model_dir / "model_card.json").read_text(encoding="utf-8-sig")
        )
    except json.JSONDecodeError as exc:
        problems.append(f"model_card.json is not valid JSON: {exc}")
        return problems

    if card.get("classes") != expected:
        problems.append(
            f"model_card.json classes do not match classes.yaml: {card.get('classes')}"
        )
    for key in ("version", "input", "output", "quantize"):
        if key not in card:
            problems.append(f"model_card.json is missing field `{key}`")

    problems += _check_card_consistency(card, model_dir)
    return problems


def _check_card_consistency(card: dict, model_dir: Path) -> list[str]:
    """Relationships a card must satisfy that its own structure cannot express.

    `docs/model_card.schema.json` describes the shape of a valid card, and these
    are deliberately not in it: every one is a relationship between two fields,
    or between a field and the filesystem, which JSON Schema cannot state. The
    schema even permits the first of them outright.

    All four fail silently. None would stop the export, and the Android side
    would receive a card that looks complete.
    """
    problems: list[str] = []
    inp = card.get("input") or {}
    out = card.get("output") or {}

    # The nested fields the Android side actually reads. A missing one is as
    # bad as a wrong one and reads as "the card is fine, this feature just
    # isn't documented". Checked here rather than by validating against
    # docs/model_card.schema.json, which would mean depending on jsonschema to
    # catch a case a generated card can only hit if the exporter breaks.
    for section, keys in (
        ("input", ("shape", "layout", "dtype", "normalize")),
        ("output", ("shape", "format", "coords", "nms_required")),
    ):
        for key in keys:
            if key not in (card.get(section) or {}):
                problems.append(f"model_card.json is missing `{section}.{key}`")

    # The schema's enum allows "unknown" because _layout() has to return
    # something when the tensor is neither NCHW nor NHWC. That is fine as a
    # value and unacceptable as a deliverable: it is the artifact stating it
    # does not know its own input layout, which is the one field
    # docs/decisions/0001 exists for.
    if inp.get("layout") == "unknown":
        problems.append(
            "model_card.json input.layout is 'unknown' -- the export could not "
            "tell NCHW from NHWC, so this card cannot be handed over. Check the "
            "exported tensor shape rather than filling the field in by hand."
        )

    # A card carries its own version, and nothing ties that to where it sits.
    # Copying or renaming a version directory silently produces a card that
    # describes a different release than the .tflite next to it.
    if card.get("version") != model_dir.name:
        problems.append(
            f"model_card.json says version {card.get('version')!r} but sits in "
            f"models/{model_dir.name}/ -- one of the two is wrong"
        )

    # 09_eval_heldout.py can be pointed at either inference head. Scoring the
    # head that was not exported writes numbers that describe a model nobody
    # runs -- off by a couple of mAP points, which reads as normal variation.
    metrics = card.get("metrics") or {}
    scored_head, shipped_head = metrics.get("heldout_head"), out.get("head")
    if scored_head is not None and shipped_head is not None and scored_head != shipped_head:
        problems.append(
            f"metrics were measured on the {scored_head!r} head but the export "
            f"is {shipped_head!r} -- re-run 09_eval_heldout.py --write-card"
        )

    # nms_required and coords are measured by a probe forward pass, which leaves
    # its evidence in the card. That makes hand-editing the conclusion
    # detectable: the stated value and the measured one stop agreeing.
    probe = out.get("probe") or {}
    for field in ("nms_required", "coords"):
        stated, measured = out.get(field), probe.get(field)
        if measured is not None and stated != measured:
            problems.append(
                f"model_card.json output.{field} is {stated!r} but the export "
                f"probe measured {measured!r}. The probe is the evidence; do "
                f"not edit the conclusion by hand."
            )

    return problems


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--version", help="write to models/<version>/labels.txt")
    ap.add_argument("--out", type=Path, help="explicit output path, overrides --version")
    ap.add_argument(
        "--verify-all", action="store_true", help="verify every version dir in models/"
    )
    args = ap.parse_args()

    if args.verify_all:
        dirs = [d for d in sorted(MODELS_DIR.glob("*")) if d.is_dir()]
        if not dirs:
            print("[06] no version directories under models/ yet; nothing to verify")
            return 0
        failed = False
        for d in dirs:
            problems = verify(d)
            if problems:
                failed = True
                print(f"[06] FAIL {d.name}")
                for p in problems:
                    print(f"      - {p}")
            else:
                print(f"[06] ok   {d.name}")
        return 1 if failed else 0

    if args.out:
        target = args.out
    elif args.version:
        target = MODELS_DIR / args.version / "labels.txt"
    else:
        print("[06] need --version or --out (or --verify-all)", file=sys.stderr)
        return 1

    path = write_labels_txt(target)
    print(f"[06] {path}")
    for i, name in enumerate(load_classes()):
        print(f"[06]   {i}  {name}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
