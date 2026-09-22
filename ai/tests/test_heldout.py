"""The held-out selection in ecosort.heldout.

The property that matters most is the one the hand review depends on:
rejecting a planned image replaces that image and nothing else. The rest are
the rules the module docstring lists, each pinned at its boundary."""

from __future__ import annotations

from ecosort.heldout import MIN_BOX_AREA, Candidate, is_eligible, select, target_for

FRUIT, BOTTLE, SNACK = 7, 0, 10


def _pool(n, cls=FRUIT, source="oi", boxes=1, prefix="f"):
    return [Candidate(f"{prefix}{i:04d}", source, {cls: boxes}) for i in range(n)]


def _keys(pool, sel):
    return {pool[i].key for i in sel.chosen}


def test_rejecting_a_planned_image_replaces_only_that_image():
    """The previous carve drew from one shared random stream: one rejection
    re-drew 918 of 1,110 planned images, so a review could never converge."""
    pool = _pool(2000) + _pool(900, BOTTLE, "dw", prefix="b")
    before = _keys(pool, select(pool))

    rejected = set(sorted(before)[::40])
    reviewed = [c for c in pool if c.key not in rejected]
    after = _keys(reviewed, select(reviewed))

    assert before - rejected <= after
    assert len(after - before) == len(rejected)


def test_selection_does_not_depend_on_input_order():
    pool = _pool(500) + _pool(300, BOTTLE, "dw", prefix="b")
    forward = _keys(pool, select(pool))
    backward_pool = list(reversed(pool))
    assert _keys(backward_pool, select(backward_pool)) == forward


def test_crowded_images_are_never_held_out():
    """Four boxes of one class is a crowd; three is not."""
    crowded = [Candidate(f"c{i}", "oi", {FRUIT: 4}) for i in range(500)]
    three = [Candidate(f"t{i}", "oi", {FRUIT: 3}) for i in range(500)]
    pool = crowded + three
    chosen = _keys(pool, select(pool))

    assert chosen and all(k.startswith("t") for k in chosen)
    assert is_eligible(Candidate("a", "oi", {FRUIT: 3}))
    assert not is_eligible(Candidate("a", "oi", {FRUIT: 4}))


def test_a_crowd_of_another_class_also_disqualifies():
    assert not is_eligible(Candidate("a", "oi", {BOTTLE: 1, FRUIT: 5}))


def test_an_image_holding_anything_tiny_is_out_whole():
    """A speck of litter on grass is not what the app sees, and the label file
    carries it whatever class the image was drawn for."""
    big, small = MIN_BOX_AREA, MIN_BOX_AREA - 0.001
    assert is_eligible(Candidate("a", "oi", {FRUIT: 1}, big))  # the bar is inclusive
    assert not is_eligible(Candidate("a", "oi", {FRUIT: 1}, small))
    # smallest_box is the smallest of them all, so a big box cannot rescue it
    assert not is_eligible(Candidate("a", "oi", {FRUIT: 1, BOTTLE: 1}, small))


def test_tiny_images_are_left_out_of_the_draw():
    pool = ([Candidate(f"s{i}", "oi", {FRUIT: 1}, 0.001) for i in range(500)]
            + [Candidate(f"o{i}", "oi", {FRUIT: 1}, 0.5) for i in range(500)])
    chosen = _keys(pool, select(pool))
    assert chosen and all(k.startswith("o") for k in chosen)


def test_the_quota_counts_images_not_boxes():
    """Three-box images do not fill a class three times faster."""
    pool = _pool(1000, boxes=3)
    sel = select(pool)
    assert sel.images[FRUIT] == sel.target[FRUIT] == 120
    assert sel.boxes[FRUIT] == 360


def test_sources_are_drawn_in_proportion():
    pool = _pool(600, source="oi") + _pool(200, source="rf", prefix="r")
    sel = select(pool)
    rf = sum(1 for i in sel.chosen if pool[i].source == "rf")
    assert sel.images[FRUIT] == 120
    assert rf == 30  # 200 of 800 eligible images, a quarter


def test_target_scales_then_caps():
    assert target_for(400) == 60  # 15%
    assert target_for(5000) == 120  # the cap


def test_small_class_floor_never_takes_more_than_a_quarter():
    assert target_for(178) == 40  # snack_bag: 15% would be 27
    assert target_for(100) == 25  # the floor, held to a quarter
    assert target_for(318) == 48  # already above the floor


def test_a_class_with_few_images_takes_what_its_target_allows():
    pool = _pool(2000) + _pool(60, SNACK, "rf", prefix="s")
    sel = select(pool)
    assert sel.images[SNACK] == 15  # a quarter of 60


def test_a_skipped_class_is_not_measured_at_all():
    """Not merely undrawn: a held-out label file carries every box in its
    image, so an image taken for another class would score the skipped one on
    labels nobody has reviewed."""
    shared = Candidate("shared", "dw", {FRUIT: 1, BOTTLE: 1})
    pool = _pool(300) + _pool(300, BOTTLE, "dw", prefix="b") + [shared]
    sel = select(pool, skip=frozenset({FRUIT}))

    assert sel.images.get(FRUIT, 0) == 0 and sel.boxes.get(FRUIT, 0) == 0
    assert "shared" not in _keys(pool, sel)
    assert sel.images[BOTTLE] == 45  # 15% of the 300 that hold no fruit
