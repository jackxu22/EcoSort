"""Tests for the test-set leakage guard.

The one that matters is `test_leaked_image_raises`: it has to actually trigger
the raise. A test that only checks "clean data does not raise" is safety
theater -- it stays green if you delete the body of assert_no_leakage.
"""

from __future__ import annotations

import pytest

from ecosort.classes import class_to_id, load_classes, write_labels_txt
from ecosort.integrity import (
    assert_no_leakage,
    read_manifest,
    sha256_of,
    write_manifest,
)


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
    assert class_to_id() == {n: i for i, n in enumerate(names)}
    assert names[0] == "paper", (
        "changing the class order is a breaking change: bump the version and "
        "retrain"
    )
