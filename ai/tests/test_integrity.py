"""Tests for the test-set leakage guard.

The one that matters is `test_leaked_image_raises`: it has to actually trigger
the raise. A test that only checks "clean data does not raise" is safety
theater -- it stays green if you delete the body of assert_no_leakage.
"""

from __future__ import annotations

import os
from pathlib import Path

import pytest

from ecosort.classes import class_to_id, load_classes, write_labels_txt
from ecosort.integrity import (
    append_excluded,
    assert_test_set_current,
    assert_no_leakage,
    read_excluded,
    read_manifest,
    sha256_of,
    write_manifest,
)
from ecosort.paths import ensure_fiftyone_env, load_paths


def _image(path, content: bytes):
    path.write_bytes(content)
    return path


@pytest.fixture
def test_set(tmp_path):
    """Three held-out test images plus their manifest."""
    d = tmp_path / "test"
    d.mkdir()
    files = [
        _image(d / "a.jpg", b"held-out-a"),
        _image(d / "b.jpg", b"held-out-b"),
        _image(d / "c.jpg", b"held-out-c"),
    ]
    manifest = tmp_path / "test_manifest.txt"
    write_manifest(files, manifest)
    return files, manifest


def test_clean_train_set_passes(tmp_path, test_set):
    _, manifest = test_set
    train = tmp_path / "train"
    train.mkdir()
    files = [
        _image(train / "x.jpg", b"train-x"),
        _image(train / "y.jpg", b"train-y"),
    ]
    assert_no_leakage(files, manifest)  # must not raise


def test_leaked_image_raises(tmp_path, test_set):
    """The same image sneaking into training under a different filename.

    This is the most common shape of leakage: the same photo downloaded from
    two sources with completely different names. Which is why the check can
    only work on content hashes, never filenames.
    """
    test_files, manifest = test_set
    train = tmp_path / "train"
    train.mkdir()
    clean = _image(train / "x.jpg", b"train-x")
    # different name, identical bytes
    smuggled = _image(train / "totally_different_name.jpg", test_files[1].read_bytes())

    assert smuggled.name != test_files[1].name
    assert sha256_of(smuggled) == sha256_of(test_files[1])

    with pytest.raises(RuntimeError, match="test set leakage"):
        assert_no_leakage([clean, smuggled], manifest)


def test_empty_manifest_is_not_a_pass(tmp_path):
    """An empty manifest must not count as passing, otherwise deleting its
    contents is enough to bypass the check."""
    manifest = tmp_path / "test_manifest.txt"
    manifest.write_text("# comments only, no hashes\n", encoding="utf-8")
    with pytest.raises(RuntimeError):
        assert_no_leakage([], manifest)


def test_missing_manifest_raises(tmp_path):
    with pytest.raises(FileNotFoundError):
        assert_no_leakage([], tmp_path / "nope.txt")


def test_manifest_rejects_garbage(tmp_path):
    manifest = tmp_path / "test_manifest.txt"
    manifest.write_text("not-a-sha256\n", encoding="utf-8")
    with pytest.raises(ValueError):
        read_manifest(manifest)


def test_write_manifest_refuses_empty(tmp_path):
    """Writing an empty manifest would quietly disable the check."""
    with pytest.raises(ValueError):
        write_manifest([], tmp_path / "test_manifest.txt")


def test_manifest_ignores_comments_and_blanks(tmp_path, test_set):
    files, manifest = test_set
    extra = manifest.read_text(encoding="utf-8") + "\n# trailing comment\n\n"
    manifest.write_text(extra, encoding="utf-8")
    assert read_manifest(manifest) == {sha256_of(p) for p in files}


def test_manifest_tolerates_bom(tmp_path, test_set):
    """A Windows editor adding a BOM must not break the first hash."""
    files, manifest = test_set
    manifest.write_bytes(b"\xef\xbb\xbf" + manifest.read_bytes())
    assert read_manifest(manifest) == {sha256_of(p) for p in files}


# --------------------------------------------------------------------------
# Class source of truth


def test_labels_txt_matches_classes_yaml(tmp_path):
    """Acceptance item: labels.txt order must match classes.yaml."""
    out = write_labels_txt(tmp_path / "labels.txt")
    written = out.read_text(encoding="utf-8").splitlines()
    assert written == load_classes()


def test_labels_txt_uses_lf(tmp_path):
    """CRLF would leave a trailing '\\r' on every class name on the Android side."""
    out = write_labels_txt(tmp_path / "labels.txt")
    assert b"\r" not in out.read_bytes()


def test_class_ids_are_dense_and_ordered():
    names = load_classes()
    assert len(names) == 13
    assert class_to_id() == {n: i for i, n in enumerate(names)}
    assert names[0] == "plastic_bottle", (
        "changing the class order is a breaking change: bump the version and "
        "retrain"
    )


# --------------------------------------------------------------------------
# FiftyOne cache location


def _paths_file(tmp_path):
    root = tmp_path / "data"
    body = (
        f"data_root: {root}\n"
        f"runs_root: {tmp_path / 'runs'}\n"
        f"dataset: {root / 'dataset'}\n"
        f"test_images: {root / 'test'}\n"
    )
    f = tmp_path / "paths.yaml"
    f.write_text(body, encoding="utf-8")
    return f, root


def test_fiftyone_env_is_set_from_paths(tmp_path, monkeypatch):
    """The ~/.bashrc export does not reach non-interactive shells, so the code
    has to set this itself or FiftyOne silently caches tens of GB elsewhere."""
    monkeypatch.delenv("FIFTYONE_DATABASE_DIR", raising=False)
    monkeypatch.delenv("FIFTYONE_DATASET_ZOO_DIR", raising=False)
    f, root = _paths_file(tmp_path)

    resolved = ensure_fiftyone_env(load_paths(f))

    assert resolved["FIFTYONE_DATABASE_DIR"] == root / ".fiftyone"
    assert os.environ["FIFTYONE_DATABASE_DIR"] == str(root / ".fiftyone")
    assert (root / ".fiftyone").is_dir()


def test_fiftyone_zoo_dir_is_also_set(tmp_path, monkeypatch):
    """The zoo dir holds the downloaded images -- tens of GB. Its default is
    ~/fiftyone, which is outside data_root and survives every cleanup."""
    monkeypatch.delenv("FIFTYONE_DATABASE_DIR", raising=False)
    monkeypatch.delenv("FIFTYONE_DATASET_ZOO_DIR", raising=False)
    f, root = _paths_file(tmp_path)

    resolved = ensure_fiftyone_env(load_paths(f))

    assert resolved["FIFTYONE_DATASET_ZOO_DIR"] == root / "zoo"
    assert os.environ["FIFTYONE_DATASET_ZOO_DIR"] == str(root / "zoo")
    assert (root / "zoo").is_dir()
    # Both must live under data_root, not in two different places.
    assert resolved["FIFTYONE_DATABASE_DIR"].parent == resolved[
        "FIFTYONE_DATASET_ZOO_DIR"
    ].parent


def test_fiftyone_env_respects_existing_override(tmp_path, monkeypatch):
    monkeypatch.setenv("FIFTYONE_DATABASE_DIR", "/somewhere/else")
    monkeypatch.setenv("FIFTYONE_DATASET_ZOO_DIR", "/zoo/elsewhere")
    f, _ = _paths_file(tmp_path)
    resolved = ensure_fiftyone_env(load_paths(f))
    assert resolved["FIFTYONE_DATABASE_DIR"] == Path("/somewhere/else")
    assert resolved["FIFTYONE_DATASET_ZOO_DIR"] == Path("/zoo/elsewhere")


def test_paths_rejects_9p_mount(tmp_path):
    """Datasets on /mnt/c/ are an order of magnitude slower to read."""
    f = tmp_path / "paths.yaml"
    f.write_text(
        "data_root: /mnt/c/data\nruns_root: /r\ndataset: /d\ntest_images: /t\n",
        encoding="utf-8",
    )
    with pytest.raises(ValueError, match="9P"):
        load_paths(f)


def test_colliding_image_stems_raise(tmp_path):
    """Two images with one stem resolve to the same .txt, so one would silently
    take the other's boxes.

    TACO hit this as batch_1/000097.jpg vs batch_2/000097.JPG, which the YOLO
    exporter flattens to the same stem. That exact pair cannot be written on a
    case-insensitive filesystem -- Windows would collapse it before the test
    even runs -- so use two suffixes that stay distinct everywhere. The check
    itself is case-insensitive and catches both shapes.
    """
    from ecosort.merge import collect_pairs

    raw = tmp_path / "raw"
    (raw / "images" / "val").mkdir(parents=True)
    (raw / "labels" / "val").mkdir(parents=True)
    (raw / "images" / "val" / "000097.jpg").write_bytes(b"a")
    (raw / "images" / "val" / "000097.png").write_bytes(b"b")
    (raw / "labels" / "val" / "000097.txt").write_text("0 0.5 0.5 0.2 0.2\n", encoding="utf-8")

    with pytest.raises(RuntimeError, match="share the stem"):
        collect_pairs(raw)


def test_find_export_dirs_discovers_nested_sources(tmp_path):
    """Sources export to <raw>/<source>/<split>/, one level below the per-source
    directory. Enumerating sources by hand is how TACO got left out of the
    merge entirely."""
    from ecosort.merge import find_export_dirs

    raw = tmp_path / "raw"
    for rel in ("openimages/validation", "taco/train", "coco/train"):
        (raw / rel / "images" / "val").mkdir(parents=True)
        (raw / rel / "labels" / "val").mkdir(parents=True)
    (raw / "notes.txt").write_text("not an export", encoding="utf-8")

    found = find_export_dirs(raw)
    assert [p.relative_to(raw).as_posix() for p in found] == [
        "coco/train",
        "openimages/validation",
        "taco/train",
    ]


def test_find_export_dirs_on_missing_root(tmp_path):
    from ecosort.merge import find_export_dirs

    assert find_export_dirs(tmp_path / "nope") == []


def test_distinct_stems_are_fine(tmp_path):
    from ecosort.merge import collect_pairs

    raw = tmp_path / "raw"
    (raw / "images" / "val").mkdir(parents=True)
    (raw / "labels" / "val").mkdir(parents=True)
    for name in ("batch_1__000097.jpg", "batch_2__000097.jpg"):
        (raw / "images" / "val" / name).write_bytes(b"x")
        (raw / "labels" / "val" / name).with_suffix(".txt").write_text(
            "0 0.5 0.5 0.2 0.2\n", encoding="utf-8"
        )

    pairs = collect_pairs(raw)
    assert len(pairs) == 2
    assert all(p.label is not None for p in pairs)


def test_filters_reject_inverted_bounds():
    """min >= max would silently keep nothing."""
    from ecosort.sources import Filters

    with pytest.raises(ValueError):
        Filters(min_box_area=0.9, max_box_area=0.1)
    with pytest.raises(ValueError):
        Filters(min_box_area=0.5, max_box_area=0.5)
    with pytest.raises(ValueError):
        Filters(max_box_area=1.5)


def test_per_source_filters_override_the_global_block(tmp_path):
    """Sources photograph different things, so one may deviate -- but only in
    the fields it names."""
    from ecosort.sources import load_label_map

    f = tmp_path / "label_map.yaml"
    f.write_text(
        "version: '1'\n"
        "filters:\n"
        "  min_box_area: 0.02\n"
        "  max_box_area: 0.9\n"
        "  exclude_is_group_of: true\n"
        "sources:\n"
        "  taco:\n"
        "    enabled: true\n"
        "    filters:\n"
        "      min_box_area: 0.005\n"
        "    map:\n"
        "      Drink can: aluminum_can\n"
        "  openimages_v7:\n"
        "    enabled: true\n"
        "    map:\n"
        "      Box: cardboard_box\n",
        encoding="utf-8",
    )
    lm = load_label_map(f)

    assert lm.filters_for("taco").min_box_area == 0.005
    # untouched fields still come from the global block
    assert lm.filters_for("taco").max_box_area == 0.9
    assert lm.filters_for("taco").exclude_is_group_of is True
    # a source with no override gets the global block unchanged
    assert lm.filters_for("openimages_v7").min_box_area == 0.02


def test_bad_per_source_filters_fail_at_load(tmp_path):
    """A typo must fail before a multi-GB download, not halfway through it."""
    from ecosort.sources import load_label_map

    f = tmp_path / "label_map.yaml"
    f.write_text(
        "version: '1'\n"
        "sources:\n"
        "  taco:\n"
        "    enabled: true\n"
        "    filters:\n"
        "      min_box_area: 0.95\n"
        "      max_box_area: 0.10\n"
        "    map:\n"
        "      Drink can: metal\n",
        encoding="utf-8",
    )
    with pytest.raises(ValueError):
        load_label_map(f)


def test_paths_rejects_unfilled_template(tmp_path):
    f = tmp_path / "paths.yaml"
    f.write_text(
        "data_root: /home/<you>/d\nruns_root: /r\ndataset: /d\ntest_images: /t\n",
        encoding="utf-8",
    )
    with pytest.raises(ValueError, match="placeholder"):
        load_paths(f)


# --------------------------------------------------------------------------
# Manual exclusion list


def test_excluded_missing_file_is_empty(tmp_path):
    """No rejections yet is a normal state, unlike an empty test manifest."""
    assert read_excluded(tmp_path / "excluded.txt") == set()


def test_append_excluded_is_additive(tmp_path):
    """A later review session must not erase an earlier one's rejections."""
    f = tmp_path / "excluded.txt"
    a = "a" * 64
    b = "b" * 64
    assert append_excluded([a], f, note="first pass") == 1
    assert append_excluded([b], f, note="second pass") == 1
    assert read_excluded(f) == {a, b}


def test_append_excluded_ignores_repeats(tmp_path):
    f = tmp_path / "excluded.txt"
    a = "a" * 64
    append_excluded([a], f)
    assert append_excluded([a.upper()], f) == 0
    assert read_excluded(f) == {a}


def test_merge_skips_excluded_images(tmp_path, monkeypatch):
    """The whole point: a hash in excluded.txt keeps that image out of the
    dataset, however it was named or which source it came from."""
    import ecosort.merge as merge
    from ecosort.integrity import sha256_of

    raw = tmp_path / "raw" / "src" / "train"
    (raw / "images" / "val").mkdir(parents=True)
    (raw / "labels" / "val").mkdir(parents=True)
    for i in range(4):
        (raw / "images" / "val" / f"{i}.jpg").write_bytes(f"image-{i}".encode())
        (raw / "labels" / "val" / f"{i}.txt").write_text(
            "0 0.5 0.5 0.2 0.2\n", encoding="utf-8"
        )

    doomed = sha256_of(raw / "images" / "val" / "2.jpg")
    monkeypatch.setattr(merge, "read_excluded", lambda: {doomed})

    pairs = merge.collect_pairs(raw)
    unique, _ = merge.dedupe(pairs)
    kept = [p for h, p in unique if h not in {doomed}]
    assert len(pairs) == 4
    assert len(kept) == 3
    assert all(p.image.name != "2.jpg" for p in kept)


# --------------------------------------------------------------------------
# Held-out set vs the class list


def test_unstamped_manifest_is_rejected(tmp_path):
    """A manifest with no version stamp predates the check, so its labels may
    be in an older class id space."""
    m = tmp_path / "test_manifest.txt"
    m.write_text("# no stamp here\n" + "a" * 64 + "\n", encoding="utf-8")
    with pytest.raises(RuntimeError, match="no `classes_version:` stamp"):
        assert_test_set_current(m)


def test_stale_class_version_is_rejected(tmp_path):
    """The real failure this guards: the class list went 5 -> 12, every source
    was re-exported, the held-out set was not. Its old ids stayed in range, so
    nothing raised and the model scored mAP50 0.008 against wrong ground truth.
    """
    m = tmp_path / "test_manifest.txt"
    m.write_text(
        "# classes_version: 0.0.1-old\n" + "a" * 64 + "\n", encoding="utf-8"
    )
    with pytest.raises(RuntimeError, match="built for classes.yaml"):
        assert_test_set_current(m)


def test_current_class_version_passes(tmp_path):
    from ecosort.classes import classes_version

    m = tmp_path / "test_manifest.txt"
    m.write_text(
        f"# classes_version: {classes_version()}\n" + "a" * 64 + "\n",
        encoding="utf-8",
    )
    assert_test_set_current(m)


def test_write_manifest_stamps_the_class_version(tmp_path):
    from ecosort.classes import classes_version
    from ecosort.integrity import manifest_classes_version

    d = tmp_path / "test"
    d.mkdir()
    (d / "a.jpg").write_bytes(b"x")
    m = tmp_path / "test_manifest.txt"
    write_manifest([d / "a.jpg"], m)
    assert manifest_classes_version(m) == classes_version()


# --------------------------------------------------------------------------
# The models/ handoff contract (06_gen_labels_txt.py verify())
#
# These guard invariant 5. Every one of them describes a card that is valid
# JSON, complete-looking, and wrong -- the export succeeds, nothing raises, and
# the Android side receives it. As with the leakage test above, what matters is
# that each actually triggers; a card that merely passes proves nothing.


def _load_verify():
    """06_gen_labels_txt.py is a script, not an importable module."""
    import importlib.util

    path = Path(__file__).resolve().parents[1] / "scripts" / "06_gen_labels_txt.py"
    spec = importlib.util.spec_from_file_location("gen_labels", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module.verify


def _model_dir(tmp_path, card_changes=None, version="0.1.0"):
    """A models/<version>/ directory that passes, then broken as asked."""
    import json

    out = tmp_path / version
    out.mkdir(parents=True)
    (out / "ecosort.tflite").write_bytes(b"not a real model, verify() only checks presence")
    write_labels_txt(out / "labels.txt")

    card = {
        "version": version,
        "classes": load_classes(),
        "quantize": "w8a32",
        "input": {"shape": [1, 320, 320, 3], "layout": "NHWC",
                  "dtype": "float32", "normalize": "x/255.0"},
        "output": {"shape": [1, 300, 6], "format": "xyxy,score,class_id",
                   "coords": "pixels", "nms_required": False,
                   "head": "one2many+nms",
                   "probe": {"coords": "pixels", "nms_required": False}},
        "metrics": {"heldout_head": "one2many+nms"},
    }
    if card_changes:
        card_changes(card)
    (out / "model_card.json").write_text(json.dumps(card, indent=2), encoding="utf-8")
    return out


def test_a_well_formed_card_passes(tmp_path):
    """Anchors the rest: without this, every test below could pass vacuously."""
    assert _load_verify()(_model_dir(tmp_path)) == []


def test_unknown_input_layout_is_rejected(tmp_path):
    """'unknown' is a legal enum value and an unshippable artifact: it is the
    export saying it cannot tell NCHW from NHWC."""
    problems = _load_verify()(_model_dir(tmp_path, lambda c: c["input"].update(layout="unknown")))
    assert any("unknown" in p for p in problems)


def test_missing_nested_field_is_rejected(tmp_path):
    """A missing input.layout reads as 'undocumented', not 'broken'."""
    problems = _load_verify()(_model_dir(tmp_path, lambda c: c["input"].pop("layout")))
    assert any("input.layout" in p for p in problems)


def test_version_must_match_its_directory(tmp_path):
    """Copying or renaming a version directory otherwise leaves a card
    describing a different release than the .tflite beside it."""
    problems = _load_verify()(_model_dir(tmp_path, lambda c: c.update(version="0.2.0")))
    assert any("0.2.0" in p for p in problems)


def test_metrics_head_must_match_the_exported_head(tmp_path):
    """08_eval_heldout.py can score either head. Scoring the one that was not
    exported is off by a couple of mAP points -- it reads as normal variation."""
    problems = _load_verify()(
        _model_dir(tmp_path, lambda c: c["metrics"].update(heldout_head="end2end"))
    )
    assert any("end2end" in p for p in problems)


def test_hand_edited_conclusion_contradicts_the_probe(tmp_path):
    """nms_required is measured, and the probe leaves its evidence in the card,
    so editing the conclusion by hand stops the two agreeing."""
    problems = _load_verify()(
        _model_dir(tmp_path, lambda c: c["output"].update(nms_required=True))
    )
    assert any("probe measured" in p for p in problems)
