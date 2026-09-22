"""Tests for the Python copy of the app's preprocessing and decoding.

Every number score_litert.py prints rests on this module doing what
`Letterbox.kt` and `DetectionDecoder.kt` do. A mistake here would not raise; it
would shift every box by a few pixels, or score a sideways image against
upright labels, and read as a worse model.
"""

from __future__ import annotations

import numpy as np
import pytest
from PIL import Image

from ecosort.litert import (
    PAD_GREY,
    Letterbox,
    anchor_count,
    calibration_images,
    decode,
    float_region,
    letterbox,
    load_frame,
    to_input,
)


@pytest.mark.parametrize(
    "size, expected",
    [
        # (source w, h) -> (width, height, pad_left, pad_top) inside 320
        ((640, 480), (320, 240, 0, 40)),
        ((480, 640), (240, 320, 40, 0)),
        ((320, 320), (320, 320, 0, 0)),
        ((100, 50), (320, 160, 0, 80)),
    ],
)
def test_fit_scales_to_fit_and_centres(size, expected):
    box = Letterbox.fit(*size, 320)
    assert (box.width, box.height, box.pad_left, box.pad_top) == expected


def test_to_source_undoes_the_letterbox():
    box = Letterbox.fit(640, 480, 320)
    # A box at (100, 60)-(300, 200) in the frame lands at half scale, 40 down.
    model = np.array([[50.0, 70.0, 150.0, 140.0]])
    np.testing.assert_allclose(box.to_source(model), [[100.0, 60.0, 300.0, 200.0]])


def test_to_source_clamps_to_the_frame_and_orders_corners():
    box = Letterbox.fit(640, 480, 320)
    # Swapped corners and a box running into the top bar.
    model = np.array([[150.0, 10.0, 50.0, 140.0]])
    np.testing.assert_allclose(box.to_source(model), [[100.0, 0.0, 300.0, 200.0]])


def test_letterbox_pads_with_the_grey_the_model_was_trained_on():
    image = Image.new("RGB", (640, 480), (255, 0, 0))
    square, box = letterbox(image, 320)
    assert square.shape == (320, 320, 3) and square.dtype == np.uint8
    assert tuple(square[0, 0]) == (PAD_GREY,) * 3  # top bar
    assert tuple(square[160, 160]) == (255, 0, 0)  # the frame, in RGB order
    x = to_input(square)
    assert x.shape == (1, 320, 320, 3) and x.dtype == np.float32
    assert x.max() == pytest.approx(1.0)


def test_load_frame_applies_exif_orientation(tmp_path):
    """A frame stored sideways with an EXIF rotation must come back upright.

    ultralytics reads through cv2, which applies the tag, so every label was
    drawn on the rotated image. Scoring the stored pixels instead would put
    each box on the wrong part of the photo.
    """
    path = tmp_path / "sideways.jpg"
    exif = Image.Exif()
    exif[0x0112] = 6  # rotate 90 CW to display
    Image.new("RGB", (400, 300)).save(path, exif=exif)
    assert load_frame(path).size == (300, 400)


def test_decode_keeps_what_the_app_keeps():
    box = Letterbox.fit(640, 480, 320)
    rows = np.array(
        [
            [50, 70, 150, 140, 0.90, 2],  # kept
            [50, 70, 150, 140, 0.10, 2],  # under the floor
            [50, 70, 150, 140, np.nan, 2],  # padding row holding NaN
            [50, 70, 150, 140, 0.90, 11],  # class id out of range
            [50, 0, 150, 30, 0.90, 1],  # entirely inside the top grey bar
            [0, 0, 0, 0, 0.0, 0],  # zeroed padding
        ]
    )
    boxes, scores, classes = decode(rows, box, conf=0.25, n_classes=11)
    np.testing.assert_allclose(boxes, [[100.0, 60.0, 300.0, 200.0]])
    assert scores.tolist() == [0.90]
    assert classes.tolist() == [2]


def test_anchor_count_at_320():
    assert anchor_count(320) == 2100


def _head_graph():
    """The export's head in miniature: 2 classes, 10 anchors.

    conv(box) -> reshape -> sub (anchors) -> mul (stride) --+
                                                            concat -> transpose -> nms -> gather
    conv(cls) -> reshape -> sigmoid ------------------------+
    plus a backbone concat of an unrelated shape.
    """
    def op(index, name, inputs, outputs):
        return {"index": index, "op_name": name, "inputs": inputs, "outputs": outputs}

    ops = [
        op(0, "CONCATENATION", [0, 0], [12]),  # backbone, not the head
        op(1, "CONV_2D", [12], [1]),
        op(2, "CONV_2D", [12], [2]),
        op(3, "RESHAPE", [1], [3]),
        op(4, "SUB", [3], [4]),
        op(5, "MUL", [4], [5]),
        op(6, "RESHAPE", [2], [6]),
        op(7, "LOGISTIC", [6], [7]),
        op(8, "CONCATENATION", [5, 7], [8]),
        op(9, "TRANSPOSE", [8], [9]),
        op(10, "NON_MAX_SUPPRESSION_V4", [9], [10]),
        op(11, "GATHER", [9, 10], [11]),
    ]
    shapes = {
        0: [1, 20, 20, 3], 12: [1, 20, 20, 6],
        1: [1, 5, 2, 4], 2: [1, 5, 2, 2],
        3: [1, 4, 10], 4: [1, 4, 10], 5: [1, 4, 10],
        6: [1, 2, 10], 7: [1, 2, 10],
        8: [1, 6, 10], 9: [1, 10, 6], 10: [10], 11: [10, 6],
    }
    return ops, shapes


def test_float_region_is_the_box_decode_and_everything_after_the_head():
    ops, shapes = _head_graph()
    region = float_region(ops, shapes, n_classes=2, anchors=10)
    # box branch after its conv, the head concat, and the fused NMS
    assert region == {3, 4, 5, 8, 9, 10, 11}


def test_float_region_leaves_the_convs_and_class_branch_quantized():
    ops, shapes = _head_graph()
    region = float_region(ops, shapes, n_classes=2, anchors=10)
    assert not region & {0, 1, 2, 6, 7}


def test_float_region_refuses_a_graph_without_the_head():
    ops, shapes = _head_graph()
    with pytest.raises(ValueError, match="head concat"):
        float_region(ops, shapes, n_classes=3, anchors=10)


def _library(tmp_path, labelled: dict[str, list[int]], unlabelled: list[str] = ()):
    images = tmp_path / "images" / "train"
    labels = tmp_path / "labels" / "train"
    images.mkdir(parents=True)
    labels.mkdir(parents=True)
    for name, classes in labelled.items():
        (images / f"{name}.jpg").write_bytes(b"")
        (labels / f"{name}.txt").write_text(
            "".join(f"{c} 0.5 0.5 0.1 0.1\n" for c in classes), encoding="utf-8"
        )
    for name in unlabelled:
        (images / f"{name}.jpg").write_bytes(b"")
    return images, labels


def test_calibration_covers_every_class_up_to_the_quota(tmp_path):
    labelled = {f"a{i}": [0] for i in range(20)}
    labelled.update({f"b{i}": [1] for i in range(20)})
    labelled.update({f"c{i}": [2] for i in range(2)})  # a class with too few
    images, labels = _library(tmp_path, labelled)

    chosen = calibration_images(images, labels, n_classes=3, per_class=5)

    prefixes = [p.stem[0] for p in chosen]
    assert prefixes.count("a") == 5
    assert prefixes.count("b") == 5
    assert prefixes.count("c") == 2


def test_calibration_skips_images_without_labels(tmp_path):
    images, labels = _library(tmp_path, {"x": [0]}, unlabelled=["y", "z"])
    assert [p.stem for p in calibration_images(images, labels, 1, 5)] == ["x"]


def test_calibration_draw_does_not_depend_on_listing_order(tmp_path):
    """The same files, created in opposite orders, draw the same images.

    `rglob` returns whatever order the filesystem does, so an unkeyed draw
    would calibrate a different model on ext4 than on a copy of the same tree.
    """
    labelled = {f"img{i:02d}": [i % 3] for i in range(30)}
    forward = _library(tmp_path / "forward", labelled)
    backward = _library(tmp_path / "backward", dict(reversed(labelled.items())))

    first = [p.name for p in calibration_images(*forward, n_classes=3, per_class=4)]
    second = [p.name for p in calibration_images(*backward, n_classes=3, per_class=4)]
    assert first == second
    assert len(first) == 12
