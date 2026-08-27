"""Reading a YOLO label file, in one place.

The format is four lines of code -- open it, split each line, skip the blanks
-- which is why it had been written out four times: merge.validate_labels,
merge.apply_relabels, merge.apply_class_caps and measurement.count_instances.

They had already drifted. Two opened with `utf-8` and two with `utf-8-sig`, so
a byte-order mark on a label file made half the pipeline raise `invalid
literal for int()` on the first class id and the other half carry on. This
project has a test called `test_manifest_tolerates_bom` because a Windows
editor has done that before, to a different file.

Deliberately does not validate. The callers want different things from a
malformed line -- validate_labels wants to name the file and line, the relabel
pass wants to rewrite one field and leave the rest untouched, the counters want
the class id and nothing else -- and a shared parser that also enforced a
schema would have to please all three or be bypassed by one of them.
"""

from __future__ import annotations

from pathlib import Path
from typing import Iterator

# One class id and four normalised coordinates: `cid cx cy w h`.
LABEL_FIELDS = 5


def iter_label_lines(path: Path) -> Iterator[tuple[int, list[str]]]:
    """Yield (1-based line number, whitespace-split fields) per non-blank line.

    The line number is carried because every caller that reports a problem
    reports it as `<file>:<line>`, and recovering it afterwards means counting
    the blanks the caller just skipped.
    """
    for lineno, raw in enumerate(
        path.read_text(encoding="utf-8-sig").splitlines(), start=1
    ):
        fields = raw.split()
        if fields:
            yield lineno, fields


def read_class_ids(path: Path) -> list[int]:
    """Just the class ids, in file order.

    For the two callers that only count. `int(float(...))` rather than `int()`
    because an id has been seen written as `6.0` by a third-party exporter, and
    a label file that YOLO itself would accept should not stop a count.
    """
    return [int(float(fields[0])) for _, fields in iter_label_lines(path)]
