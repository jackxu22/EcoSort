"""Tests for mAP counted outside ultralytics' validator.

The one that matters is `test_match_agrees_with_ultralytics`: the whole claim
of `ecosort.scoring` is that it counts exactly as 09_eval_heldout.py does, and
that is only true for as long as the port and the original agree.
"""

from __future__ import annotations

import numpy as np
import pytest

from ecosort.scoring import IOU_THRESHOLDS, Scorer, box_iou, match


def test_box_iou():
    a = np.array([[0, 0, 10, 10]])
    b = np.array([[0, 0, 10, 10], [5, 0, 15, 10], [20, 20, 30, 30]])
    np.testing.assert_allclose(box_iou(a, b), [[1.0, 1 / 3, 0.0]], atol=1e-6)


def test_a_second_box_on_one_object_is_a_false_positive():
    truth = np.array([[0, 0, 10, 10]])
    preds = np.array([[0, 0, 10, 10], [0, 0, 10, 9.5]])
    correct = match(np.array([0, 0]), np.array([0]), box_iou(truth, preds))
    assert correct[:, 0].tolist() == [True, False]


def test_the_wrong_class_never_matches():
    truth = np.array([[0, 0, 10, 10]])
    correct = match(np.array([1]), np.array([0]), box_iou(truth, truth))
    assert not correct.any()


def test_match_agrees_with_ultralytics():
    torch = pytest.importorskip("torch")
    from ultralytics.models.yolo.detect import DetectionValidator

    validator = DetectionValidator()
    np.testing.assert_allclose(validator.iouv.numpy(), IOU_THRESHOLDS, atol=1e-6)

    rng = np.random.default_rng(0)
    for _ in range(50):
        n_true, n_pred = rng.integers(0, 6), rng.integers(0, 8)
        true_classes = rng.integers(0, 3, n_true)
        pred_classes = rng.integers(0, 3, n_pred)
        iou = rng.random((n_true, n_pred))
        ours = match(pred_classes, true_classes, iou)
        theirs = validator.match_predictions(
            torch.from_numpy(pred_classes), torch.from_numpy(true_classes), torch.from_numpy(iou)
        ).numpy()
        np.testing.assert_array_equal(ours, theirs)


def test_perfect_detections_score_the_ceiling():
    scorer = Scorer()
    for i in range(10):
        truth = np.array([[i, i, i + 50, i + 50]], dtype=float)
        scorer.add(truth, np.array([0.9]), np.array([i % 2]), truth, np.array([i % 2]))
    result = scorer.per_class()
    assert set(result) == {0, 1}
    for ap50, ap in result.values():
        # COCO-style 101-point interpolation tops out just under 1.
        assert ap50 == pytest.approx(0.995, abs=1e-3)
        assert ap == pytest.approx(0.995, abs=1e-3)


def test_missed_objects_cost_recall():
    scorer = Scorer()
    truth = np.array([[0, 0, 50, 50]], dtype=float)
    scorer.add(truth, np.array([0.9]), np.array([0]), truth, np.array([0]))
    scorer.add(np.zeros((0, 4)), np.zeros(0), np.zeros(0), truth, np.array([0]))
    ap50, _ = scorer.per_class()[0]
    assert ap50 == pytest.approx(0.5, abs=0.01)


def test_score_litert_keeps_same_named_exports_apart():
    """Every export is `export-w8a32/ecosort.tflite`; keyed on that, one
    model's results would silently replace another's."""
    from pathlib import Path

    from score_litert import _column_names

    paths = [
        Path("/runs/yolo26n_320-8/export-w8a32/ecosort.tflite"),
        Path("/runs/yolo11n_320/export-w8a32/ecosort.tflite"),
        Path("/runs/yolo11n_320/weights/best.pt"),
    ]
    assert _column_names(paths) == [
        "yolo26n_320-8/export-w8a32/ecosort.tflite",
        "yolo11n_320/export-w8a32/ecosort.tflite",
        "yolo11n_320/weights/best.pt",
    ]
    assert _column_names([Path("/a/b/model.tflite")]) == ["b/model.tflite"]


def test_a_class_with_no_ground_truth_is_absent_not_zero():
    scorer = Scorer()
    truth = np.array([[0, 0, 50, 50]], dtype=float)
    # A confident detection of class 3 on an image that holds only class 0.
    scorer.add(np.vstack([truth, truth]), np.array([0.9, 0.8]), np.array([0, 3]), truth, np.array([0]))
    assert set(scorer.per_class()) == {0}
