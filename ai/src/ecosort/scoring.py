"""mAP for detections that did not come out of ultralytics' validator.

`09_eval_heldout.py` hands a .pt to `model.val()` and reads the answer back.
A .tflite cannot go that way without being scored on a different question --
see `ecosort.litert` -- so its detections are produced elsewhere and counted
here.

Counted the same way, deliberately: greedy IoU matching at ten thresholds is a
port of `DetectionValidator.match_predictions` (its default, non-scipy
branch), and the curves come from ultralytics' own `ap_per_class`. A number
from here and a number from 09 can therefore differ only in what was fed in,
never in how it was counted. `tests/test_scoring.py` holds the port to the
original on random inputs, so an ultralytics upgrade that changes the matching
fails a test instead of shifting a score.
"""

from __future__ import annotations

import numpy as np

IOU_THRESHOLDS = np.linspace(0.5, 0.95, 10)


def box_iou(a: np.ndarray, b: np.ndarray, eps: float = 1e-7) -> np.ndarray:
    """Pairwise IoU of two xyxy arrays, [len(a), len(b)]."""
    a = np.asarray(a, dtype=np.float64).reshape(-1, 4)
    b = np.asarray(b, dtype=np.float64).reshape(-1, 4)
    top_left = np.maximum(a[:, None, :2], b[None, :, :2])
    bottom_right = np.minimum(a[:, None, 2:], b[None, :, 2:])
    inter = np.clip(bottom_right - top_left, 0, None).prod(axis=2)
    area_a = (a[:, 2] - a[:, 0]) * (a[:, 3] - a[:, 1])
    area_b = (b[:, 2] - b[:, 0]) * (b[:, 3] - b[:, 1])
    return inter / (area_a[:, None] + area_b[None, :] - inter + eps)


def match(
    pred_classes: np.ndarray, true_classes: np.ndarray, iou: np.ndarray
) -> np.ndarray:
    """Which predictions are true positives, [N predictions, 10 thresholds].

    `iou` is [M labels, N predictions], the orientation ultralytics uses. Each
    label is claimed by at most one prediction and each prediction claims at
    most one label, highest IoU first -- so a second box on the same object is
    a false positive, which is the behaviour that makes duplicates cost mAP.
    """
    correct = np.zeros((len(pred_classes), len(IOU_THRESHOLDS)), dtype=bool)
    iou = iou * (np.asarray(true_classes)[:, None] == np.asarray(pred_classes)[None, :])
    for i, threshold in enumerate(IOU_THRESHOLDS):
        matches = np.array(np.nonzero(iou >= threshold)).T
        if matches.shape[0]:
            if matches.shape[0] > 1:
                matches = matches[iou[matches[:, 0], matches[:, 1]].argsort()[::-1]]
                matches = matches[np.unique(matches[:, 1], return_index=True)[1]]
                matches = matches[np.unique(matches[:, 0], return_index=True)[1]]
            correct[matches[:, 1].astype(int), i] = True
    return correct


class Scorer:
    """Accumulates one image at a time; reports per-class AP at the end."""

    def __init__(self) -> None:
        self._tp: list[np.ndarray] = []
        self._conf: list[np.ndarray] = []
        self._pred_cls: list[np.ndarray] = []
        self._target_cls: list[np.ndarray] = []

    def add(
        self,
        boxes: np.ndarray,
        scores: np.ndarray,
        classes: np.ndarray,
        true_boxes: np.ndarray,
        true_classes: np.ndarray,
    ) -> None:
        """One image's detections and ground truth, both xyxy in source pixels."""
        classes = np.asarray(classes, dtype=np.int64).reshape(-1)
        true_classes = np.asarray(true_classes, dtype=np.int64).reshape(-1)
        self._target_cls.append(true_classes)
        if len(classes) == 0:
            return
        if len(true_classes) == 0:
            tp = np.zeros((len(classes), len(IOU_THRESHOLDS)), dtype=bool)
        else:
            tp = match(classes, true_classes, box_iou(true_boxes, boxes))
        self._tp.append(tp)
        self._conf.append(np.asarray(scores, dtype=np.float64).reshape(-1))
        self._pred_cls.append(classes)

    def per_class(self) -> dict[int, tuple[float, float]]:
        """class id -> (AP50, AP50-95), for every class with ground truth.

        A class with no ground truth is absent rather than zero, as it is in
        ultralytics' own report: it was not evaluated, which is not the same as
        scoring nothing.
        """
        from ultralytics.utils.metrics import ap_per_class

        target_cls = np.concatenate(self._target_cls) if self._target_cls else np.zeros(0)
        if not len(target_cls):
            return {}
        if self._tp:
            tp = np.concatenate(self._tp)
            conf = np.concatenate(self._conf)
            pred_cls = np.concatenate(self._pred_cls)
        else:
            tp = np.zeros((0, len(IOU_THRESHOLDS)), dtype=bool)
            conf = np.zeros(0)
            pred_cls = np.zeros(0)

        results = ap_per_class(tp, conf, pred_cls, target_cls)
        ap, classes = results[5], results[6]
        return {
            int(c): (float(ap[i, 0]), float(ap[i].mean())) for i, c in enumerate(classes)
        }
