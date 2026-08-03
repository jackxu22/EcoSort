"""The one entry point for class order.

Anywhere in the project that needs to know whether paper is 0 or 4 must call
these functions rather than writing the list out again. See the comments in
configs/classes.yaml for why: a class id mismatch does not raise, it just makes
the model label every plastic bottle "paper" forever, and it is very hard to
track down.
"""

from __future__ import annotations

from functools import lru_cache
from pathlib import Path

import yaml

# classes.py lives in ai/src/ecosort/, so parents[2] is ai/
CONFIG_PATH = Path(__file__).resolve().parents[2] / "configs" / "classes.yaml"


@lru_cache(maxsize=None)
def _load(path: Path = CONFIG_PATH) -> tuple[str, tuple[str, ...]]:
    """Read classes.yaml and return (version, classes). Cached; called often."""
    if not path.exists():
        raise FileNotFoundError(f"class source of truth not found: {path}")

    doc = yaml.safe_load(path.read_text(encoding="utf-8-sig")) or {}
    version = doc.get("version")
    names = doc.get("classes")

    if not isinstance(names, list) or not names:
        raise ValueError(f"`classes` in {path} must be a non-empty list")
    if not all(isinstance(n, str) and n for n in names):
        raise ValueError(f"every class name in {path} must be a non-empty string")
    if len(set(names)) != len(names):
        raise ValueError(f"duplicate class names in {path}: {names}")
    if not isinstance(version, str) or not version:
        raise ValueError(f"{path} is missing a `version` field")

    return version, tuple(names)


def load_classes(path: Path = CONFIG_PATH) -> list[str]:
    """Class names in order. The index is the class id."""
    return list(_load(path)[1])


def class_to_id(path: Path = CONFIG_PATH) -> dict[str, int]:
    """Class name -> class id."""
    return {name: i for i, name in enumerate(_load(path)[1])}


def id_to_class(path: Path = CONFIG_PATH) -> dict[int, str]:
    """Class id -> class name."""
    return dict(enumerate(_load(path)[1]))


def classes_version(path: Path = CONFIG_PATH) -> str:
    """The version string from classes.yaml, recorded in the model card."""
    return _load(path)[0]


def write_labels_txt(path: Path | str, source: Path = CONFIG_PATH) -> Path:
    """Generate the labels.txt consumed by the Android side.

    One class name per line, order equals id. Never write this file by hand
    (invariant 2). No header, no comments, no numbering -- one extra line
    shifts every id by one.

    LF is forced: the Android side reads this line by line, and CRLF would
    leave a trailing '\\r' on every class name.
    """
    out = Path(path)
    out.parent.mkdir(parents=True, exist_ok=True)
    names = load_classes(source)
    out.write_text("\n".join(names) + "\n", encoding="utf-8", newline="\n")
    return out
