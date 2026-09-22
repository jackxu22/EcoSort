"""review.py's pure helpers. The FiftyOne parts are not importable without a
database; directed_rule is, and it decides what a tag means."""

from __future__ import annotations

from ecosort.classes import load_classes

import review

CLASSES = set(load_classes())


def test_a_correction_written_in_full_is_read_as_one():
    assert review.directed_rule("food_can=aluminum_can", CLASSES) == ("food_can", "aluminum_can")


def test_either_side_may_be_an_alias():
    assert review.directed_rule("food_can=aluminium_can", CLASSES) == ("food_can", "aluminum_can")
    assert review.directed_rule("plastic_container=plastic_bag", CLASSES) == (
        "plastic_food_container", "plastic_bag")


def test_spaces_around_the_sides_are_ignored():
    assert review.directed_rule(" food_can = aluminum_can ", CLASSES) == (
        "food_can", "aluminum_can")


def test_a_bare_class_tag_is_not_a_directed_rule():
    assert review.directed_rule("aluminum_can", CLASSES) is None


def test_an_unknown_class_on_either_side_is_not_a_rule():
    """So it is reported as an unrecognised tag rather than acted on."""
    assert review.directed_rule("tin_can=aluminum_can", CLASSES) is None
    assert review.directed_rule("food_can=tin_can", CLASSES) is None


def test_a_rule_to_the_same_class_is_not_a_rule():
    assert review.directed_rule("food_can=food_can", CLASSES) is None
