"""Read configs/paths.yaml -- machine-local absolute paths, not in git.

Why this exists: datasets and virtualenvs must live outside the repo on WSL's
ext4, so the paths cannot be hardcoded, and they differ per machine.
"""

from __future__ import annotations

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
