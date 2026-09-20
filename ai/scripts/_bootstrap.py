"""Make `ecosort` importable, and give a script its log tag.

Everything in this directory runs as a file rather than as a module, so
`ai/src` is not on `sys.path` until something puts it there. Importing this
module does that as a side effect, which is the whole reason it exists: the
`from ecosort...` lines below it are then ordinary imports at the top of the
file, instead of imports sitting under a bare `sys.path.insert` statement.

The underscore says the same thing the missing number does -- this is not a
pipeline step.
"""

from __future__ import annotations

import sys
from pathlib import Path

_SRC = Path(__file__).resolve().parents[1] / "src"
if str(_SRC) not in sys.path:
    sys.path.insert(0, str(_SRC))


def tag(script: str) -> str:
    """The bracketed prefix a script prints, derived from its own filename.

    `[01]` for 01_fetch_openimages.py, `[review]` for review.py. Pass __file__.

    Derived rather than typed, because a typed one does not survive a
    renumbering and nothing catches it when it stops matching. Before
    2026-09-21 eleven of the thirteen scripts printed a tag belonging to a
    different file, and 05_fetch_roboflow.py and 10_export_litert.py both
    printed `[05]`, so a line of output could not be traced to the script that
    wrote it. Inserting a step now renames the tags with the files.
    """
    stem = Path(script).stem
    number = stem.partition("_")[0]
    return f"[{number}]" if number.isdigit() else f"[{stem}]"
