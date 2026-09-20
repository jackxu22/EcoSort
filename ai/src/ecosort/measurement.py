"""One definition of "measurable", shared by the carve and the evaluation.

`06_carve_heldout.py` prints UNMEASURABLE beside any class with too few
held-out instances to score, and says plainly what to do about it: "They need
more source data, not a different carve."

`09_eval_heldout.py` did not know that. It averaged those classes into the
overall figure like any other, so the number most likely to be quoted was the
one most distorted by classes nobody could measure.

On the 13-class model of 2026-08-24 the gap was 0.109 mAP50. Four classes had
2, 4, 8 and 12 held-out instances; `foam_food_container` -- a class deleted
unfed in 0.6.0, which is the same story from the other end -- happened to score
0.595 on its two, and the tool printed "overall mAP50 0.520, averaged over 13
of 13 classes" while the nine classes that could actually be measured averaged
0.629. The caveat lived in README.md, which is to say it lived nowhere a script
could enforce it.

(That model shipped as 0.1.0, but do not go looking: versioning is suspended
while the class list moves, so 0.1.0 is overwritten on every retrain and now
holds something else entirely.)

Neither script was wrong on its own. They each had their own idea of what
counts as measured, and only one of them said so out loud. This module is the
idea, in one place.
"""

from __future__ import annotations

from pathlib import Path

from ecosort.labels import iter_label_lines

# Below this many held-out instances a class is being sampled, not measured.
#
# The figure is the one 06_carve_heldout.py has always used; the point of
# moving it here is that there is now exactly one of it. It is not a magic
# number either -- it is roughly where a single image stops swinging the class.
# Two measurements of that, both on classes since deleted: paper_cup moved
# 0.036 -> 0.220 on 8 instances between two runs differing only in batch size,
# and plastic_cutlery read 0.927 on 11 instances one round and 0.699 on 10 the
# next, across a retrain that changed nothing about how cutlery was handled.
#
# As of classes.yaml 0.7.0 no class sits below this line -- the 15 -> 11 cut
# removed the last three, and the smallest survivor has 33. So this threshold
# currently excludes nothing, and that is the point: it is what stops a class
# from quietly re-entering the headline figure the next time one is added
# thinly, which is how every class listed above got here.
MIN_HELDOUT_INSTANCES = 30

LABEL_SUFFIX = ".txt"


def is_measurable(instances: int) -> bool:
    """Whether a class has enough held-out instances for its mAP to mean anything."""
    return instances >= MIN_HELDOUT_INSTANCES


def unmeasurable_label() -> str:
    """What the carve and the evaluation both print beside such a class.

    One string for the same reason there is one threshold: the two scripts
    used to word it differently, and only one of them named the bar, so
    whether you learned what "unmeasurable" meant depended on which script you
    happened to run.
    """
    return f"UNMEASURABLE -- under {MIN_HELDOUT_INSTANCES} held-out instances"


def partition(instances: dict[str, int]) -> tuple[list[str], list[str]]:
    """Split class names into (measurable, unmeasurable), preserving order.

    Takes a name -> instance count mapping so the caller keeps class order,
    which is always classes.yaml's order and never sorted by score.
    """
    measurable = [n for n, count in instances.items() if is_measurable(count)]
    unmeasurable = [n for n, count in instances.items() if not is_measurable(count)]
    return measurable, unmeasurable


def subset_mean(
    scored: dict[str, dict[str, float]], names: list[str], key: str
) -> float | None:
    """Mean of one metric over the named classes; None when none were scored.

    The same arithmetic ultralytics does for its own overall figure -- an
    unweighted mean of the per-class values -- just over a chosen subset, so
    the two numbers stay comparable.
    """
    values = [scored[name][key] for name in names if name in scored]
    return round(sum(values) / len(values), 4) if values else None


def label_dir_for(test_path: Path) -> Path:
    """The YOLO `labels/` directory belonging to a dataset.yaml `test:` entry.

    `test:` points at the held-out root (which holds `images/` and `labels/`),
    but ultralytics equally accepts a path straight to the images, so accept
    both rather than assume. Guessing wrong here would count zero instances
    everywhere and mark every class unmeasurable, which is a very loud failure
    -- but a confusing one, so name the paths that were tried.
    """
    for candidate in (test_path / "labels", test_path.parent / "labels"):
        if candidate.is_dir():
            return candidate
    raise FileNotFoundError(
        f"no labels/ directory beside {test_path}. Tried "
        f"{test_path / 'labels'} and {test_path.parent / 'labels'}."
    )


def count_instances(labels_dir: Path, names: list[str]) -> dict[str, int]:
    """Boxes per class across a YOLO label directory, keyed by class name.

    Counts the ground truth rather than asking ultralytics, so the number can
    be re-derived by anyone with the split and `wc -l`. Every class in [names]
    appears in the result, zero included -- a class missing from a dict is too
    easy to read as "not applicable" when it means "never evaluated".
    """
    counts = {name: 0 for name in names}
    for label_file in sorted(labels_dir.glob(f"*{LABEL_SUFFIX}")):
        for line_number, parts in iter_label_lines(label_file):
            class_id = int(float(parts[0]))
            if not 0 <= class_id < len(names):
                # Stale held-out labels: ids written against a different
                # classes.yaml stay in range often enough to pass every other
                # check, and this is the one place they cannot hide.
                raise ValueError(
                    f"{label_file}:{line_number} has class id {class_id}, but "
                    f"classes.yaml defines {len(names)} classes. The held-out "
                    f"labels were written for a different class list -- re-carve "
                    f"with 06_carve_heldout.py."
                )
            counts[names[class_id]] += 1
    return counts
