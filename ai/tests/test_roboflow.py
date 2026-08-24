"""Tests for the Roboflow import's parsing and geometry.

Two of these are regression tests for bugs a dry run caught and reading the
code did not.

`test_a_polygon_is_reduced_to_its_bounding_box`: the export was assumed to be
plain YOLO boxes, and 6.3% of its 20,262 annotation lines are segmentation
polygons instead. The first version raised on the very first file.

`test_a_box_inside_the_frame_is_returned_untouched`: the clip helper rebuilt
every box from its corners, and (x1+x2)/2 does not always give back exactly cx
in floating point, so the funnel reported 83% of boxes as clipped when the
real figure was one in 347. Nothing was wrong with the data and nothing was
wrong with the output -- only with the number a human would have used to
decide whether the import was sane.
"""

from __future__ import annotations

import pytest
import yaml

from ecosort.sources.roboflow import (
    EXPECTED_CLASSES,
    _clip,
    _read_boxes,
    source_classes,
)

NAMES = EXPECTED_CLASSES


# --------------------------------------------------------------------------
# Label parsing: the export mixes detection boxes and segmentation polygons


def test_a_five_column_line_is_a_box(tmp_path):
    f = tmp_path / "a.txt"
    f.write_text("2 0.5 0.5 0.25 0.4\n", encoding="utf-8")

    boxes, polygons = _read_boxes(f, NAMES)

    assert boxes == [("aluminum_can", 0.5, 0.5, 0.25, 0.4)]
    assert polygons == 0


def test_a_polygon_is_reduced_to_its_bounding_box(tmp_path):
    """Nine columns is a four-point polygon, and its extent is what carries
    over to a detector. The shape is what is lost, and only the shape."""
    f = tmp_path / "a.txt"
    f.write_text("2 0.2 0.4 0.6 0.4 0.6 0.8 0.2 0.8\n", encoding="utf-8")

    boxes, polygons = _read_boxes(f, NAMES)

    (label, cx, cy, w, h) = boxes[0]
    assert label == "aluminum_can"
    assert (cx, cy) == pytest.approx((0.4, 0.6))
    assert (w, h) == pytest.approx((0.4, 0.4))
    assert polygons == 1


def test_a_file_may_hold_both_formats(tmp_path):
    """The real export does exactly this, so reading one format per file --
    which is the tempting simplification -- would drop annotations."""
    f = tmp_path / "a.txt"
    f.write_text(
        "2 0.5 0.5 0.25 0.4\n12 0.1 0.1 0.3 0.1 0.3 0.5 0.1 0.5\n", encoding="utf-8"
    )

    boxes, polygons = _read_boxes(f, NAMES)

    assert [b[0] for b in boxes] == ["aluminum_can", "plastic_bag"]
    assert polygons == 1


def test_an_even_column_line_raises(tmp_path):
    """A polygon has one class plus coordinate pairs, so the count is always
    odd. An even one means the file is not what it claims to be."""
    f = tmp_path / "a.txt"
    f.write_text("2 0.2 0.4 0.6\n", encoding="utf-8")

    with pytest.raises(ValueError, match="neither a 5-column box"):
        _read_boxes(f, NAMES)


def test_a_class_id_outside_data_yaml_raises(tmp_path):
    """Out-of-range ids are how a regenerated export with a different class
    list announces itself, if the data.yaml guard is somehow bypassed."""
    f = tmp_path / "a.txt"
    f.write_text(f"{len(NAMES)} 0.5 0.5 0.2 0.2\n", encoding="utf-8")

    with pytest.raises(ValueError, match="class id"):
        _read_boxes(f, NAMES)


# --------------------------------------------------------------------------
# Clipping into the frame


def test_a_box_inside_the_frame_is_returned_untouched(tmp_path):
    """Identity, not approximate identity. A rebuilt box differs in the last
    bits and makes every box count as clipped."""
    box, was_clipped = _clip(0.5, 0.5, 0.2, 0.2)

    assert box == (0.5, 0.5, 0.2, 0.2)
    assert was_clipped is False


def test_an_overhanging_box_is_clipped_and_reported():
    """The object really does touch the edge, so the box should stop there --
    and merge.validate_labels refuses anything outside [0,1] anyway."""
    box, was_clipped = _clip(0.05, 0.5, 0.2, 0.2)

    assert was_clipped is True
    cx, cy, w, h = box
    assert cx - w / 2 == pytest.approx(0.0)
    assert cx + w / 2 == pytest.approx(0.15)
    assert (cy, h) == pytest.approx((0.5, 0.2))


def test_a_box_entirely_outside_the_frame_is_dropped():
    box, was_clipped = _clip(-0.5, 0.5, 0.2, 0.2)

    assert box is None
    assert was_clipped is True


# --------------------------------------------------------------------------
# The data.yaml guard
#
# Every id in every label file indexes data.yaml's `names`. If that list is
# ever reordered, roboflow_verdicts.txt attaches its 524 judgements to
# different objects, and nothing downstream notices.


def _write_data_yaml(tmp_path, names):
    (tmp_path / "data.yaml").write_text(
        yaml.safe_dump({"names": list(names), "nc": len(names)}), encoding="utf-8"
    )
    return tmp_path


def test_the_reviewed_class_list_is_accepted(tmp_path):
    assert source_classes(_write_data_yaml(tmp_path, NAMES)) == NAMES


def test_a_reordered_class_list_raises(tmp_path):
    """Same names, different order -- the case that does the damage silently,
    because no name is missing for a reader to notice."""
    shuffled = (NAMES[1], NAMES[0]) + NAMES[2:]

    with pytest.raises(RuntimeError, match="does not match the reviewed export"):
        source_classes(_write_data_yaml(tmp_path, shuffled))


def test_an_added_class_raises(tmp_path):
    with pytest.raises(RuntimeError, match="added"):
        source_classes(_write_data_yaml(tmp_path, NAMES + ("new_thing",)))


def test_a_data_yaml_without_names_raises(tmp_path):
    (tmp_path / "data.yaml").write_text("nc: 25\n", encoding="utf-8")

    with pytest.raises(ValueError, match="no usable `names` list"):
        source_classes(tmp_path)
