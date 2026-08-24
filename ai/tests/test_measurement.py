"""Tests for the shared definition of "measurable".

The one that matters is `test_a_two_instance_class_cannot_move_the_headline`:
it reconstructs, in miniature, the models/0.1.0 report that said 0.520 over 13
classes when the answer was 0.629 over 9. A test that only checks the helpers
return plausible numbers would stay green through the exact bug this module
exists to prevent.
"""

from __future__ import annotations

from pathlib import Path

import pytest

from ecosort.measurement import (
    MIN_HELDOUT_INSTANCES,
    count_instances,
    is_measurable,
    label_dir_for,
    partition,
    subset_mean,
)


def _labels(directory: Path, name: str, rows: list[str]) -> Path:
    path = directory / f"{name}.txt"
    path.write_text("\n".join(rows) + "\n", encoding="utf-8")
    return path


@pytest.fixture
def labels_dir(tmp_path):
    """A held-out root laid out the way 06_carve_heldout.py writes one."""
    root = tmp_path / "test"
    (root / "images").mkdir(parents=True)
    directory = root / "labels"
    directory.mkdir()
    return root, directory


def test_threshold_is_inclusive_at_its_own_boundary():
    assert not is_measurable(MIN_HELDOUT_INSTANCES - 1)
    assert is_measurable(MIN_HELDOUT_INSTANCES)
    assert is_measurable(MIN_HELDOUT_INSTANCES + 1)


def test_no_instances_is_not_measurable():
    assert not is_measurable(0)


def test_partition_keeps_the_class_order_it_was_given():
    instances = {"a": 250, "b": 2, "c": 40, "d": 0}

    measurable, unmeasurable = partition(instances)

    assert measurable == ["a", "c"]
    assert unmeasurable == ["b", "d"]


def test_a_two_instance_class_cannot_move_the_headline():
    """The models/0.1.0 regression, at a scale you can check by eye.

    `sparse` scores a perfect 1.0 on two instances, by luck. Averaging it in
    lifts the reported figure by 0.2 without anything about the model having
    changed -- which is what "0.520 over 13 of 13 classes" was.
    """
    scored = {"solid": {"map50": 0.6}, "sparse": {"map50": 1.0}}
    instances = {"solid": 250, "sparse": 2}

    measurable, unmeasurable = partition(instances)

    assert measurable == ["solid"]
    assert unmeasurable == ["sparse"]
    assert subset_mean(scored, measurable, "map50") == 0.6
    assert subset_mean(scored, list(instances), "map50") == 0.8


def test_subset_mean_ignores_classes_that_were_never_scored():
    """A measurable class absent from the results is not a zero in the mean."""
    scored = {"a": {"map50": 0.8}}

    assert subset_mean(scored, ["a", "b"], "map50") == 0.8


def test_subset_mean_is_none_when_nothing_is_measurable():
    """Better no number than a number averaged over nothing."""
    assert subset_mean({"a": {"map50": 0.8}}, [], "map50") is None
    assert subset_mean({}, ["a"], "map50") is None


def test_count_instances_reports_every_class_including_the_empty_ones(labels_dir):
    _, directory = labels_dir
    _labels(directory, "one", ["0 0.5 0.5 0.2 0.2", "2 0.1 0.1 0.1 0.1"])
    _labels(directory, "two", ["0 0.5 0.5 0.2 0.2"])

    counts = count_instances(directory, ["a", "b", "c"])

    assert counts == {"a": 2, "b": 0, "c": 1}


def test_count_instances_keeps_classes_yaml_order(labels_dir):
    _, directory = labels_dir
    _labels(directory, "one", ["2 0.5 0.5 0.2 0.2"])

    assert list(count_instances(directory, ["a", "b", "c"])) == ["a", "b", "c"]


def test_count_instances_ignores_blank_lines(labels_dir):
    _, directory = labels_dir
    (directory / "one.txt").write_text("0 0.5 0.5 0.2 0.2\n\n\n", encoding="utf-8")

    assert count_instances(directory, ["a"]) == {"a": 1}


def test_count_instances_tolerates_a_bom(labels_dir):
    _, directory = labels_dir
    (directory / "one.txt").write_text("0 0.5 0.5 0.2 0.2\n", encoding="utf-8-sig")

    assert count_instances(directory, ["a"]) == {"a": 1}


def test_a_class_id_past_the_class_list_raises(labels_dir):
    """Stale held-out labels. In range for the list they were written against,
    out of range for this one, and silent everywhere else."""
    _, directory = labels_dir
    _labels(directory, "one", ["7 0.5 0.5 0.2 0.2"])

    with pytest.raises(ValueError, match="class id 7"):
        count_instances(directory, ["a", "b"])


def test_a_negative_class_id_raises(labels_dir):
    _, directory = labels_dir
    _labels(directory, "one", ["-1 0.5 0.5 0.2 0.2"])

    with pytest.raises(ValueError, match="class id -1"):
        count_instances(directory, ["a", "b"])


def test_labels_are_found_beside_the_held_out_root(labels_dir):
    root, directory = labels_dir

    assert label_dir_for(root) == directory


def test_labels_are_found_beside_an_images_directory(labels_dir):
    """ultralytics accepts a `test:` pointing straight at the images."""
    root, directory = labels_dir

    assert label_dir_for(root / "images") == directory


def test_a_split_with_no_labels_raises_rather_than_counting_zero(tmp_path):
    """Counting zero everywhere would mark every class unmeasurable, which
    looks like a data problem rather than a wrong path."""
    (tmp_path / "images").mkdir()

    with pytest.raises(FileNotFoundError, match="no labels/ directory"):
        label_dir_for(tmp_path / "images")
