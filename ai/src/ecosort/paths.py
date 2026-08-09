"""Read configs/paths.yaml -- machine-local absolute paths, not in git.

Why this exists: datasets and virtualenvs must live outside the repo on WSL's
ext4, so the paths cannot be hardcoded, and they differ per machine.
"""

from __future__ import annotations

import os
from pathlib import Path

import yaml

CONFIG_DIR = Path(__file__).resolve().parents[2] / "configs"
PATHS_FILE = CONFIG_DIR / "paths.yaml"
EXAMPLE_FILE = CONFIG_DIR / "paths.example.yaml"

_REQUIRED = ("data_root", "runs_root", "dataset", "test_images")


class Paths(dict):
    """Thin dict wrapper; attribute access just saves typing."""

    def __getattr__(self, key: str):
        try:
            return self[key]
        except KeyError as exc:
            raise AttributeError(key) from exc

    def path(self, *keys: str) -> Path:
        """Follow a key chain to a path, expanding ~."""
        node = self
        for k in keys:
            node = node[k]
        return Path(str(node)).expanduser()


def load_paths(path: Path = PATHS_FILE) -> Paths:
    if not path.exists():
        raise FileNotFoundError(
            f"{path} is missing. Run:\n"
            f"  cp {EXAMPLE_FILE} {path}\n"
            f"then replace <you> with your WSL username."
        )

    doc = yaml.safe_load(path.read_text(encoding="utf-8-sig")) or {}
    missing = [k for k in _REQUIRED if k not in doc]
    if missing:
        raise ValueError(f"{path} is missing fields: {', '.join(missing)}")

    for key in _REQUIRED:
        value = str(doc[key])
        if "<you>" in value:
            raise ValueError(
                f"`{key}` in {path} is still the template placeholder; "
                f"set a real path"
            )
        if value.startswith("/mnt/"):
            raise ValueError(
                f"`{key}` in {path} points at {value}. Do not put data on a 9P "
                f"mount such as /mnt/c/ -- reading small images there is an "
                f"order of magnitude slower. Move it under ~."
            )

    return Paths(doc)


# FiftyOne keeps its state in two separate places, and setting only one of them
# is easy to miss: the database is small, the zoo is where the tens of GB of
# downloaded images actually land.
_FIFTYONE_DIRS = {
    "FIFTYONE_DATABASE_DIR": ".fiftyone",  # MongoDB instance, hundreds of MB
    "FIFTYONE_DATASET_ZOO_DIR": "zoo",  # downloaded images, tens of GB
}


def ensure_fiftyone_env(paths: Paths | None = None) -> dict[str, Path]:
    """Point FiftyOne's storage at our data directory. Call BEFORE importing fiftyone.

    ai/ENVIRONMENT.md tells you to export FIFTYONE_DATABASE_DIR from ~/.bashrc,
    and that works when a human types commands into a terminal. It does not work
    for anything script-driven: Ubuntu's ~/.bashrc returns early when the shell
    is non-interactive, so `bash -lc`, make recipes and CI never see the export.

    It also only covers the database. The zoo directory defaults to ~/fiftyone,
    which is neither in the repo nor under data_root, so it survives every
    cleanup you would think to do and quietly grows to tens of GB.

    Both failures are silent, which is why this is enforced in code rather than
    trusted to a dotfile. Values already present in the environment always win,
    so overriding either one still works.
    """
    resolved: dict[str, Path] = {}
    loaded: Paths | None = paths

    for var, subdir in _FIFTYONE_DIRS.items():
        existing = os.environ.get(var)
        if existing:
            resolved[var] = Path(existing)
            continue
        if loaded is None:
            loaded = load_paths()
        target = loaded.path("data_root") / subdir
        target.mkdir(parents=True, exist_ok=True)
        os.environ[var] = str(target)
        resolved[var] = target

    return resolved
