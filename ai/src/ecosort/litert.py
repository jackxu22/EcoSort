"""What the app does to a frame, reproduced in Python.

Two jobs need the phone's preprocessing exactly, and neither can borrow
ultralytics':

- **Scoring a .tflite.** `09_eval_heldout.py` scores the .pt through
  ultralytics' validator, which letterboxes each image to the smallest
  stride-32 rectangle and keeps every box down to conf 0.001. The phone feeds
  a fixed 320x320 square and never sees a box under the floor compiled into
  the graph. A .tflite scored any other way is scored on a question the app
  does not ask.
- **Calibrating full-int8 quantization.** The converter fixes every
  activation's range from the frames it is shown, so they have to look like
  the frames the app will send -- grey bars included.

Both follow `android/.../ml/Letterbox.kt` and `DetectionDecoder.kt`: scale to
fit, never stretch, centre on grey 114; then drop rows under the floor, map
back to the frame, clamp, and drop anything left with no area. The one
difference is that Kotlin draws at sub-pixel offsets and PIL pastes on whole
pixels, which moves the image by at most half a pixel.
"""

from __future__ import annotations

import hashlib
from collections import defaultdict
from dataclasses import dataclass
from pathlib import Path

import numpy as np

from ecosort.labels import read_class_ids

PAD_GREY = 114

# Columns of one output row, as the models/ contract defines them.
ROW_WIDTH = 6


@dataclass(frozen=True)
class Letterbox:
    """Where a frame landed inside the square model input."""

    source_width: int
    source_height: int
    pad_left: int
    pad_top: int
    width: int
    height: int

    @classmethod
    def fit(cls, source_width: int, source_height: int, side: int) -> "Letterbox":
        if source_width <= 0 or source_height <= 0:
            raise ValueError(f"frame is {source_width}x{source_height}")
        scale = min(side / source_width, side / source_height)
        width = min(side, max(1, round(source_width * scale)))
        height = min(side, max(1, round(source_height * scale)))
        return cls(
            source_width=source_width,
            source_height=source_height,
            pad_left=(side - width) // 2,
            pad_top=(side - height) // 2,
            width=width,
            height=height,
        )

    def to_source(self, boxes: np.ndarray) -> np.ndarray:
        """xyxy in model pixels -> xyxy in source pixels, clamped to the frame."""
        out = np.empty_like(boxes, dtype=np.float64)
        sx = self.source_width / self.width
        sy = self.source_height / self.height
        out[:, 0] = (boxes[:, 0] - self.pad_left) * sx
        out[:, 2] = (boxes[:, 2] - self.pad_left) * sx
        out[:, 1] = (boxes[:, 1] - self.pad_top) * sy
        out[:, 3] = (boxes[:, 3] - self.pad_top) * sy
        out[:, [0, 2]] = np.sort(out[:, [0, 2]], axis=1).clip(0, self.source_width)
        out[:, [1, 3]] = np.sort(out[:, [1, 3]], axis=1).clip(0, self.source_height)
        return out


def load_frame(path: Path):
    """An image the way ultralytics reads it: EXIF orientation applied, RGB.

    cv2 applies the EXIF rotation when it decodes, so every label in the
    library was drawn on the rotated image. PIL does not unless asked, and a
    sideways frame scored against upright labels would read as a bad model.
    """
    from PIL import Image, ImageOps

    with Image.open(path) as image:
        return ImageOps.exif_transpose(image).convert("RGB")


def letterbox(image, side: int) -> tuple[np.ndarray, Letterbox]:
    """The square the phone draws: [side, side, 3] uint8 RGB, and where the frame went.

    Kept as uint8 so a caller can hold hundreds of them; `to_input` makes one
    into the tensor.
    """
    from PIL import Image

    box = Letterbox.fit(image.width, image.height, side)
    canvas = Image.new("RGB", (side, side), (PAD_GREY, PAD_GREY, PAD_GREY))
    canvas.paste(
        image.resize((box.width, box.height), Image.Resampling.BILINEAR),
        (box.pad_left, box.pad_top),
    )
    return np.asarray(canvas, dtype=np.uint8), box


def to_input(square: np.ndarray) -> np.ndarray:
    """[1, side, side, 3] float32, RGB / 255 -- what `writeInput` builds on the phone."""
    return (square.astype(np.float32) / 255.0)[None, ...]


def decode(
    rows: np.ndarray, box: Letterbox, conf: float, n_classes: int
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """[N, 6] output rows -> (xyxy in source pixels, scores, class ids).

    The same filter `DetectionDecoder.decode` applies, in the same order. A
    padding row can hold anything, NaN included, and `score >= conf` is False
    for NaN, so it is dropped rather than kept.
    """
    rows = np.asarray(rows, dtype=np.float64).reshape(-1, ROW_WIDTH)
    with np.errstate(invalid="ignore"):
        rows = rows[rows[:, 4] >= conf]
    classes = np.rint(rows[:, 5])
    in_range = (classes >= 0) & (classes < n_classes)
    rows, classes = rows[in_range], classes[in_range]
    boxes = box.to_source(rows[:, :4])
    # Anything with no area after clamping sat entirely in the grey bars.
    keep = (boxes[:, 2] > boxes[:, 0]) & (boxes[:, 3] > boxes[:, 1])
    return boxes[keep], rows[keep, 4], classes[keep].astype(int)


def anchor_count(imgsz: int, strides: tuple[int, ...] = (8, 16, 32)) -> int:
    """Grid cells across the head's three levels: 2100 at 320."""
    return sum((imgsz // s) ** 2 for s in strides)


def float_region(
    ops: list[dict], shapes: dict[int, list[int]], n_classes: int, anchors: int
) -> set[int]:
    """Ops that must stay float when the rest of the graph goes to int8.

    Full int8 gives every tensor one scale, and two places in this graph put
    values of wildly different size in one tensor. The head concatenates box
    corners in pixels (0-320) with class probabilities (0-1), so at one shared
    scale every probability rounds to zero. And the box decode adds predicted
    distances to anchor positions, which calibration gave a step of 5 grid
    cells -- after the stride multiply, boxes off by up to 234 px. Quantizing
    the whole graph produced a model that detects nothing: mAP50 0.000.

    So this finds the head's output concat -- the one CONCATENATION shaped
    [4 + n_classes, anchors] in either order -- and returns it with everything
    downstream (the fused NMS) and everything upstream on the box branch back
    to the last convolutions. The network body stays int8.

    `ops` is LiteRT's `_get_ops_details()` (index, op_name, inputs, outputs);
    `shapes` maps tensor index to shape. Kept free of TensorFlow so it can be
    tested on a toy graph.
    """
    producer = {t: op for op in ops for t in op["outputs"]}
    consumers: dict[int, list[dict]] = defaultdict(list)
    for op in ops:
        for t in op["inputs"]:
            consumers[t].append(op)

    def dims(t: int) -> list[int]:
        return sorted(int(d) for d in shapes.get(t, [])[1:])

    heads = [
        op
        for op in ops
        if op["op_name"] == "CONCATENATION"
        and any(dims(t) == sorted([4 + n_classes, anchors]) for t in op["outputs"])
    ]
    if len(heads) != 1:
        raise ValueError(
            f"expected one head concat shaped [{4 + n_classes}, {anchors}], found "
            f"{len(heads)}. The export graph has changed shape; do not quantize "
            f"it to w8a8 until this is understood."
        )
    head = heads[0]
    region = {head["index"]}

    frontier = list(head["outputs"])
    while frontier:
        for op in consumers.get(frontier.pop(), []):
            if op["index"] not in region:
                region.add(op["index"])
                frontier.extend(op["outputs"])

    for t in head["inputs"]:
        if dims(t) != sorted([4, anchors]):
            continue
        stack = [t]
        while stack:
            op = producer.get(stack.pop())
            if op is None or op["index"] in region:
                continue
            if op["op_name"] in {"CONV_2D", "DEPTHWISE_CONV_2D"}:
                continue
            region.add(op["index"])
            stack.extend(op["inputs"])
    return region


def calibration_images(
    images_dir: Path, labels_dir: Path, n_classes: int, per_class: int
) -> list[Path]:
    """Training images to calibrate full-int8 quantization on.

    Walks the images in an order keyed on each file's name, and takes one
    whenever it holds a class that still has fewer than `per_class` images, so
    every class is represented and none dominates. Keyed on the name rather
    than on a shuffle so that adding images to the library leaves the ones
    already drawn in place, the same property `class_caps` and the held-out
    carve were given.

    It is the caller's job to point this at the training split. ADR 0001
    deferred full int8 precisely because the only representative images to
    hand were the held-out ones, and calibrating on those would put the test
    set inside the shipped model.
    """
    from ecosort.integrity import IMAGE_SUFFIXES

    images = [p for p in images_dir.rglob("*") if p.suffix.lower() in IMAGE_SUFFIXES]
    images.sort(key=lambda p: hashlib.sha256(p.name.encode("utf-8")).hexdigest())

    counts = [0] * n_classes
    chosen: list[Path] = []
    for image in images:
        label = labels_dir / image.relative_to(images_dir).with_suffix(".txt")
        if not label.is_file():
            continue
        present = {c for c in read_class_ids(label) if 0 <= c < n_classes}
        if any(counts[c] < per_class for c in present):
            chosen.append(image)
            for c in present:
                counts[c] += 1
        if all(c >= per_class for c in counts):
            break
    return chosen
