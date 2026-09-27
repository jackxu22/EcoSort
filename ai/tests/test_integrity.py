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
from ecosort.labels import iter_label_lines, read_class_ids
from ecosort.integrity import (
    append_excluded_manual,
    assert_test_set_current,
    assert_no_leakage,
    compare_raw_fingerprint,
    format_raw_fingerprint,
    library_fingerprint,
    merge_relabels,
    read_coverage,
    read_raw_fingerprint,
    read_novelty,
    read_relabels,
    read_verdicts,
    source_fingerprints,
    read_excluded_manual,
    read_hashes,
    write_excluded_duplicates,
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
    """Ids run 0..n-1 with no gaps, and the order is stable at the front.

    The count is deliberately not asserted. Pinning it turned a real invariant
    into a reminder to edit the test, and the invariant here is density and
    order -- a class appended at the end is a normal, intended change, while a
    class inserted in the middle silently relabels everything after it.
    """
    names = load_classes()
    assert names, "classes.yaml defines no classes"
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
# The two exclusion lists
#
# They exist separately because they have opposite lifecycles, and the tests
# that matter are the two that pin those opposites: the manual list must never
# lose a rejection, and the duplicate list must never keep a stale one.


def test_excluded_missing_file_is_empty(tmp_path):
    """No rejections yet is a normal state, unlike an empty test manifest."""
    assert read_excluded_manual(tmp_path / "excluded_manual.txt") == set()


def test_manual_list_is_additive(tmp_path):
    """A later review session must not erase an earlier one's rejections."""
    f = tmp_path / "excluded_manual.txt"
    a = "a" * 64
    b = "b" * 64
    assert append_excluded_manual([a], f, note="first pass") == 1
    assert append_excluded_manual([b], f, note="second pass") == 1
    assert read_excluded_manual(f) == {a, b}


def test_manual_list_ignores_repeats(tmp_path):
    f = tmp_path / "excluded_manual.txt"
    a = "a" * 64
    append_excluded_manual([a], f)
    assert append_excluded_manual([a.upper()], f) == 0
    assert read_excluded_manual(f) == {a}


def test_duplicate_list_is_replaced_not_appended(tmp_path):
    """The point of the split. A duplicate list describes one clustering of one
    library; when the library grows, the previous answer is not a partial answer
    to add to. Appending would accumulate the verdicts of every library the
    project ever had."""
    f = tmp_path / "excluded_duplicates.txt"
    old = "a" * 64
    new = "b" * 64

    assert write_excluded_duplicates([old], f, note="first clustering") == 1
    assert write_excluded_duplicates([new], f, note="second clustering") == 1

    assert read_hashes(f) == {new}


def test_duplicate_list_is_safe_to_delete(tmp_path):
    """It is derived, so losing it must cost nothing but a re-run."""
    f = tmp_path / "excluded_duplicates.txt"
    write_excluded_duplicates(["a" * 64], f)
    f.unlink()
    assert read_hashes(f) == set()


def test_regenerating_duplicates_cannot_touch_manual_judgements(tmp_path):
    """The regression this split exists for. On 2026-08-24 refreshing the
    derived half meant wiping 432 hand-made rejections, because both lived in
    one file."""
    duplicates = tmp_path / "excluded_duplicates.txt"
    manual = tmp_path / "excluded_manual.txt"
    judgement = "c" * 64

    append_excluded_manual([judgement], manual, note="a person looked at it")
    write_excluded_duplicates(["a" * 64], duplicates)
    write_excluded_duplicates(["b" * 64], duplicates)  # library grew, re-run

    assert read_excluded_manual(manual) == {judgement}
    assert read_hashes(duplicates) == {"b" * 64}


# --------------------------------------------------------------------------
# Coverage: has the near-duplicate pass seen this library?
#
# The exclusion list cannot answer that. An image absent from it was either kept
# on purpose or never examined, and those are indistinguishable -- Open Images
# read as an unusually clean source at 7 exclusions in 9091 when it was simply
# an unchecked one. Hence a separate record of what was looked at.


def test_fingerprint_ignores_order():
    a, b = "a" * 64, "b" * 64
    assert library_fingerprint([a, b]) == library_fingerprint([b, a])


def test_fingerprint_ignores_case_and_repeats():
    a = "a" * 64
    assert library_fingerprint([a]) == library_fingerprint([a.upper(), a])


def test_fingerprint_changes_when_the_library_does():
    """The whole point: one more image has to make this a different answer."""
    before = library_fingerprint(["a" * 64, "b" * 64])
    after = library_fingerprint(["a" * 64, "b" * 64, "c" * 64])
    assert before != after


def test_coverage_round_trips(tmp_path):
    f = tmp_path / "excluded_duplicates.txt"
    library = ["a" * 64, "b" * 64, "c" * 64]

    write_excluded_duplicates(["a" * 64], f, covered=library)

    assert read_coverage(f) == (3, library_fingerprint(library))


def test_unstamped_list_reports_no_coverage(tmp_path):
    """An older file, or one written without the stamp, must read as unknown
    rather than as covered -- carving on it is the failure this prevents."""
    f = tmp_path / "excluded_duplicates.txt"
    write_excluded_duplicates(["a" * 64], f)

    assert read_coverage(f) is None


def test_missing_list_reports_no_coverage(tmp_path):
    assert read_coverage(tmp_path / "nope.txt") is None


def test_coverage_survives_a_note(tmp_path):
    """Notes are written as comments too, so the stamp has to stay findable."""
    f = tmp_path / "excluded_duplicates.txt"
    write_excluded_duplicates(
        ["a" * 64], f, covered=["a" * 64, "b" * 64], note="two lines\nof note"
    )

    assert read_coverage(f) == (2, library_fingerprint(["a" * 64, "b" * 64]))


# --------------------------------------------------------------------------
# Has raw/ moved under the hand-made judgements?
#
# A rejection is a hash of specific bytes, and re-running a fetcher is not
# guaranteed to give the same bytes back. When it does not, the rejection stops
# matching and the image is quietly back in the training set -- so the stamp
# records what the reviewer was looking at.


def _export(root, source, names):
    d = root / source / "train"
    (d / "images").mkdir(parents=True)
    (d / "labels").mkdir(parents=True)
    for name, content in names.items():
        (d / "images" / f"{name}.jpg").write_bytes(content)
    return d


def test_fingerprint_is_per_source(tmp_path):
    a = _export(tmp_path, "alpha", {"1": b"a1", "2": b"a2"})
    b = _export(tmp_path, "beta", {"1": b"b1"})

    fps = source_fingerprints([a, b])

    assert set(fps) == {"alpha", "beta"}
    assert fps["alpha"][0] == 2
    assert fps["beta"][0] == 1
    assert fps["alpha"][1] != fps["beta"][1]


def test_fingerprint_moves_when_bytes_change(tmp_path):
    """The case that matters: same filename, same count, different content --
    a re-encode upstream, which is invisible to every other check."""
    export = _export(tmp_path, "alpha", {"1": b"original"})
    before = source_fingerprints([export])

    (export / "images" / "1.jpg").write_bytes(b"re-encoded")
    after = source_fingerprints([export])

    assert before["alpha"][0] == after["alpha"][0] == 1
    assert before["alpha"][1] != after["alpha"][1]
    assert compare_raw_fingerprint(before, after) == [
        "alpha: same 1 images but different bytes"
    ]


def test_fingerprint_round_trips_through_a_note(tmp_path):
    f = tmp_path / "excluded_manual.txt"
    export = _export(tmp_path, "alpha", {"1": b"a1"})
    fps = source_fingerprints([export])

    append_excluded_manual(["a" * 64], f, note=format_raw_fingerprint(fps))

    assert read_raw_fingerprint(f) == fps


def test_only_the_newest_stamp_is_read(tmp_path):
    """The file is append-only and every session stamps its own; the latest
    describes the tree the newest judgements were made against."""
    f = tmp_path / "excluded_manual.txt"
    first = _export(tmp_path, "alpha", {"1": b"a1"})
    append_excluded_manual(["a" * 64], f, note=format_raw_fingerprint(
        source_fingerprints([first])))

    (first / "images" / "2.jpg").write_bytes(b"a2")
    grown = source_fingerprints([first])
    append_excluded_manual(["b" * 64], f, note=format_raw_fingerprint(grown))

    assert read_raw_fingerprint(f) == grown


def test_no_stamp_reports_no_drift(tmp_path):
    """An unstamped list predates the mechanism. Unknown is not drift, and must
    not fabricate a warning."""
    export = _export(tmp_path, "alpha", {"1": b"a1"})

    assert read_raw_fingerprint(tmp_path / "nope.txt") is None
    assert compare_raw_fingerprint(None, source_fingerprints([export])) == []


def test_a_new_source_is_reported(tmp_path):
    a = _export(tmp_path, "alpha", {"1": b"a1"})
    recorded = source_fingerprints([a])
    b = _export(tmp_path, "beta", {"1": b"b1"})

    drift = compare_raw_fingerprint(recorded, source_fingerprints([a, b]))

    assert drift == ["beta: new since the last manual review (1 images)"]


# --------------------------------------------------------------------------
# Per-image verdicts
#
# For source classes whose name does not settle the question: Roboflow's `can`
# is a drink can in some images and a food tin in others, and no name-to-name
# mapping can say which.


def test_verdicts_parse(tmp_path):
    f = tmp_path / "verdicts.txt"
    a, b = "a" * 64, "b" * 64
    f.write_text(
        f"# a comment\n\n{a}  can=food_can\n{b}  can=aluminum_can\n",
        encoding="utf-8",
    )

    assert read_verdicts(f) == {a: {"can": "food_can"}, b: {"can": "aluminum_can"}}


def test_one_image_can_rule_on_several_source_classes(tmp_path):
    f = tmp_path / "verdicts.txt"
    a = "a" * 64
    f.write_text(f"{a}  can=food_can\n{a}  plastic_box=plastic_cup\n", encoding="utf-8")

    assert read_verdicts(f) == {a: {"can": "food_can", "plastic_box": "plastic_cup"}}


def test_a_missing_file_rules_on_nothing(tmp_path):
    """No verdicts is a normal state; every image then takes label_map.yaml."""
    assert read_verdicts(tmp_path / "nope.txt") == {}


def test_contradictory_verdicts_raise(tmp_path):
    """Keeping either silently would make the import depend on file order."""
    f = tmp_path / "verdicts.txt"
    a = "a" * 64
    f.write_text(f"{a}  can=food_can\n{a}  can=aluminum_can\n", encoding="utf-8")

    with pytest.raises(ValueError, match="contradicts"):
        read_verdicts(f)


def test_a_repeated_identical_verdict_is_fine(tmp_path):
    f = tmp_path / "verdicts.txt"
    a = "a" * 64
    f.write_text(f"{a}  can=food_can\n{a}  can=food_can\n", encoding="utf-8")

    assert read_verdicts(f) == {a: {"can": "food_can"}}


def test_malformed_lines_raise(tmp_path):
    for bad in ("notahash  can=food_can", "a" * 64 + "  can", "a" * 64 + "  =food_can"):
        f = tmp_path / "verdicts.txt"
        f.write_text(bad + "\n", encoding="utf-8")
        with pytest.raises(ValueError):
            read_verdicts(f)


# --------------------------------------------------------------------------
# Reading a YOLO label file
#
# One parser, because there were four and two of them could not survive a BOM.
# `test_a_bom_does_not_break_the_first_class_id` is the one that matters: the
# drift was invisible until a file picked one up, and then half the pipeline
# raised `invalid literal for int()` while the other half carried on.


def test_label_lines_carry_their_line_number(tmp_path):
    f = tmp_path / "a.txt"
    f.write_text("0 0.5 0.5 0.2 0.2\n\n\n3 0.1 0.1 0.1 0.1\n", encoding="utf-8")

    assert list(iter_label_lines(f)) == [
        (1, ["0", "0.5", "0.5", "0.2", "0.2"]),
        (4, ["3", "0.1", "0.1", "0.1", "0.1"]),
    ]


def test_a_bom_does_not_break_the_first_class_id(tmp_path):
    """A Windows editor has done this to a file in this project before -- see
    test_manifest_tolerates_bom."""
    f = tmp_path / "a.txt"
    f.write_bytes("﻿0 0.5 0.5 0.2 0.2\n".encode("utf-8"))

    assert read_class_ids(f) == [0]


def test_a_float_class_id_still_counts(tmp_path):
    """Third-party exporters write `6.0`. YOLO accepts it, so a count should
    not stop on it."""
    f = tmp_path / "a.txt"
    f.write_text("6.0 0.5 0.5 0.2 0.2\n", encoding="utf-8")

    assert read_class_ids(f) == [6]


def test_an_empty_label_file_yields_nothing(tmp_path):
    f = tmp_path / "a.txt"
    f.write_text("\n  \n", encoding="utf-8")

    assert list(iter_label_lines(f)) == []
    assert read_class_ids(f) == []


# --------------------------------------------------------------------------
# Relabels
#
# Corrections where a source class is broader than the EcoSort class it was
# mapped to -- hf_garbage's `Plastic` covers containers and bags as well as
# bottles. Applied by rewriting label files, so the test that matters is
# `test_applying_twice_changes_nothing`: the correction has to survive being
# run again after a re-fetch without corrupting anything.


def _pair(tmp_path, name, lines):
    img = tmp_path / "images" / f"{name}.jpg"
    lbl = tmp_path / "labels" / f"{name}.txt"
    img.parent.mkdir(parents=True, exist_ok=True)
    lbl.parent.mkdir(parents=True, exist_ok=True)
    img.write_bytes(name.encode())
    lbl.write_text("".join(f"{c} 0.5 0.5 0.2 0.2\n" for c in lines), encoding="utf-8")
    from ecosort.merge import Pair

    return Pair(image=img, label=lbl)


def test_relabels_parse(tmp_path):
    f = tmp_path / "relabel.txt"
    a = "a" * 64
    f.write_text(f"# note\n{a}  plastic_bottle=plastic_bag\n", encoding="utf-8")

    assert read_relabels(f) == {a: {"plastic_bottle": "plastic_bag"}}


def test_a_new_review_round_adds_to_the_recorded_relabels():
    """The bug this guards: --relabel rewrote relabel.txt from the tags on
    the dataset, and --build does not carry class tags over, so a second
    round would have dropped all 61 corrections from the first."""
    a, b = "a" * 64, "b" * 64
    recorded = {a: {"plastic_bottle": "plastic_bag"}}
    merged = merge_relabels(recorded, {b: {"food_can": "aluminum_can"}})
    assert merged == {a: {"plastic_bottle": "plastic_bag"}, b: {"food_can": "aluminum_can"}}


def test_retagging_an_image_the_same_way_is_fine():
    a = "a" * 64
    rule = {a: {"food_can": "aluminum_can"}}
    assert merge_relabels(rule, rule) == rule


def test_correcting_an_image_a_second_way_is_refused():
    a = "a" * 64
    with pytest.raises(ValueError, match="already corrected"):
        merge_relabels({a: {"food_can": "aluminum_can"}}, {a: {"aluminum_can": "food_can"}})


def test_applying_rewrites_only_the_named_class(tmp_path):
    from ecosort.merge import apply_relabels

    ids = class_to_id()
    pair = _pair(tmp_path, "x", [ids["plastic_bottle"], ids["aluminum_can"]])
    table = {sha256_of(pair.image): {"plastic_bottle": "plastic_food_container"}}

    imgs, boxes, per_rule = apply_relabels([pair], table)

    assert (imgs, boxes) == (1, 1)
    got = [int(line.split()[0]) for line in pair.label.read_text().splitlines()]
    assert got == [ids["plastic_food_container"], ids["aluminum_can"]]
    assert per_rule["plastic_bottle=plastic_food_container"] == 1


def test_applying_leaves_coordinates_alone(tmp_path):
    from ecosort.merge import apply_relabels

    ids = class_to_id()
    pair = _pair(tmp_path, "x", [ids["plastic_bottle"]])
    pair.label.write_text(f"{ids['plastic_bottle']} 0.1 0.2 0.3 0.4\n", encoding="utf-8")

    apply_relabels([pair], {sha256_of(pair.image): {"plastic_bottle": "plastic_bag"}})

    assert pair.label.read_text().split()[1:] == ["0.1", "0.2", "0.3", "0.4"]


def test_applying_twice_changes_nothing(tmp_path):
    """Idempotence is what makes this safe to re-run after a fetcher wipes the
    tree. The second pass finds no box of the `from` class and does nothing."""
    from ecosort.merge import apply_relabels

    ids = class_to_id()
    pair = _pair(tmp_path, "x", [ids["plastic_bottle"]])
    table = {sha256_of(pair.image): {"plastic_bottle": "plastic_bag"}}

    apply_relabels([pair], table)
    first = pair.label.read_text()
    imgs, boxes, _ = apply_relabels([pair], table)

    assert (imgs, boxes) == (0, 0)
    assert pair.label.read_text() == first


def test_an_untouched_image_is_left_alone(tmp_path):
    from ecosort.merge import apply_relabels

    ids = class_to_id()
    pair = _pair(tmp_path, "x", [ids["plastic_bottle"]])
    before = pair.label.read_text()

    imgs, boxes, _ = apply_relabels([pair], {"b" * 64: {"plastic_bottle": "plastic_bag"}})

    assert (imgs, boxes) == (0, 0)
    assert pair.label.read_text() == before


def test_a_rule_naming_an_unknown_class_raises(tmp_path):
    """A typo in the target would otherwise write a class id that does not
    exist, and validate_labels only catches it if the id lands out of range."""
    from ecosort.merge import apply_relabels

    pair = _pair(tmp_path, "x", [class_to_id()["plastic_bottle"]])

    with pytest.raises(ValueError, match="not.*in classes.yaml"):
        apply_relabels([pair], {sha256_of(pair.image): {"plastic_bottle": "nonsense"}})


# --------------------------------------------------------------------------
# Class caps
#
# label_map.yaml's class_caps drops whole images until a capped class is under
# its ceiling. The property that matters is stability: which capped images
# survive must depend only on the capped images themselves, or every
# experiment that adds or removes anything else quietly changes what the
# capped class trains on. fruit and food_waste were the ones capped until
# classes.yaml 0.8.0 set them aside; cardboard_box stands in here because it
# is the class label_map.yaml names as the likely next one.


def _capped_library(tmp_path, n=40):
    ids = class_to_id()
    pairs = [_pair(tmp_path, f"f{i}", [ids["cardboard_box"]] * (1 + i % 3)) for i in range(n)]
    return [(f"{i:064x}", p) for i, p in enumerate(pairs)]


def test_adding_an_uncapped_image_does_not_redraw_the_cap(tmp_path):
    """The bug this guards: the cap shuffled range(len(unique)), so one extra
    image of an uncapped class -- a new source with none of the capped class in it --
    produced a different permutation and re-drew which capped images trained."""
    from ecosort.merge import apply_class_caps

    unique = _capped_library(tmp_path)
    kept_before, _ = apply_class_caps(unique, {"cardboard_box": 30})

    bottle = _pair(tmp_path, "bottle", [class_to_id()["plastic_bottle"]])
    grown = [("f" * 64, bottle)] + unique
    kept_after, _ = apply_class_caps(grown, {"cardboard_box": 30})

    assert {h for h, p in kept_after if p is not bottle} == {h for h, _ in kept_before}
    assert any(p is bottle for _, p in kept_after)


def test_the_cap_does_not_depend_on_input_order(tmp_path):
    from ecosort.merge import apply_class_caps

    unique = _capped_library(tmp_path)
    forward, _ = apply_class_caps(unique, {"cardboard_box": 30})
    backward, _ = apply_class_caps(list(reversed(unique)), {"cardboard_box": 30})

    assert {h for h, _ in forward} == {h for h, _ in backward}


def test_the_cap_reduces_but_never_goes_below_its_ceiling(tmp_path):
    """An image is dropped only while the class would stay at or above the
    cap afterwards, so the cap is a floor on what is kept, never a target
    overshot downwards."""
    from ecosort.merge import apply_class_caps

    _, report = apply_class_caps(_capped_library(tmp_path), {"cardboard_box": 30})

    before, after = report["cardboard_box"]
    assert before > 30
    assert 30 <= after < before


# --------------------------------------------------------------------------
# Crowded scenes
#
# label_map.yaml's crowd_limits drops whole images holding too many boxes of
# one class -- for cardboard_box, the warehouses and moving-house rooms where
# recall fell to 28%. The merge and the carve share is_crowded(), and the test
# that matters most is the boundary: the limit is inclusive, and it counts only
# the class it names.


def test_a_crowded_image_is_dropped_whole(tmp_path):
    from ecosort.merge import drop_crowded

    card = class_to_id()["cardboard_box"]
    crowded = _pair(tmp_path, "crowd", [card] * 4)
    ordinary = _pair(tmp_path, "three", [card] * 3)
    unique = [("a" * 64, crowded), ("b" * 64, ordinary)]

    kept, report = drop_crowded(unique, {"cardboard_box": 4})

    assert [p for _, p in kept] == [ordinary]
    assert report == {"cardboard_box": (1, 4)}


def test_the_limit_counts_only_its_own_class(tmp_path):
    """Three boxes and five cans is not a crowd of boxes. A shelf of cans is a
    different question, and this rule does not answer it."""
    from ecosort.merge import drop_crowded

    ids = class_to_id()
    pair = _pair(tmp_path, "mixed", [ids["cardboard_box"]] * 3 + [ids["food_can"]] * 5)

    kept, report = drop_crowded([("a" * 64, pair)], {"cardboard_box": 4})

    assert [p for _, p in kept] == [pair]
    assert report == {}


def test_is_crowded_is_inclusive_at_the_limit():
    """`cardboard_box: 4` means four or more. The carve and the merge both
    call this, so an off-by-one here would put the same image in training and
    in the set that scores it."""
    from ecosort.merge import is_crowded

    card = class_to_id()["cardboard_box"]
    assert is_crowded({card: 4}, {card: 4})
    assert not is_crowded({card: 3}, {card: 4})
    assert not is_crowded({}, {card: 4})


def test_no_crowd_limits_drops_nothing(tmp_path):
    from ecosort.merge import drop_crowded

    pair = _pair(tmp_path, "x", [class_to_id()["cardboard_box"]] * 50)
    unique = [("a" * 64, pair)]

    assert drop_crowded(unique, {}) == (unique, {})


def test_a_crowd_limit_below_two_is_refused(tmp_path):
    """A limit of 1 drops every image holding the class at all, which deletes
    the class by a side door. It has to fail at load, not in the merge."""
    from ecosort.sources import load_label_map

    f = tmp_path / "label_map.yaml"
    f.write_text("version: '1'\ncrowd_limits:\n  cardboard_box: 1\n", encoding="utf-8")
    with pytest.raises(ValueError, match="at least 2"):
        load_label_map(f)


def test_a_crowd_limit_on_an_unknown_class_is_refused(tmp_path):
    from ecosort.sources import load_label_map

    f = tmp_path / "label_map.yaml"
    f.write_text("version: '1'\ncrowd_limits:\n  cardbord_box: 4\n", encoding="utf-8")
    with pytest.raises(ValueError, match="crowd_limits names"):
        load_label_map(f)


# --------------------------------------------------------------------------
# Novelty verdicts
#
# Which Roboflow source images carry anything new. Separate from the
# near-duplicate pass because that pass was measured letting 399 known-
# redundant images through: an augmented copy sits further from its original
# in embedding space than a threshold of 0.2 reaches.


def test_novelty_parses(tmp_path):
    f = tmp_path / "novelty.txt"
    a, b = "a" * 64, "b" * 64
    f.write_text(
        "# a comment\n\n" + f"{a}  new_candidate\n{b}  internal_duplicate\n",
        encoding="utf-8",
    )

    assert read_novelty(f) == {a: "new_candidate", b: "internal_duplicate"}


def test_a_missing_novelty_file_is_empty(tmp_path):
    """Empty rather than an error. The Roboflow fetcher decides that is fatal
    itself, with a message naming the command that fixes it."""
    assert read_novelty(tmp_path / "nope.txt") == {}


def test_contradictory_novelty_raises(tmp_path):
    """One image cannot be both novel and redundant. Taking either silently
    would make the import depend on file order."""
    f = tmp_path / "novelty.txt"
    a = "a" * 64
    f.write_text(f"{a}  new_candidate\n{a}  exact_duplicate\n", encoding="utf-8")

    with pytest.raises(ValueError, match="contradicts"):
        read_novelty(f)


def test_a_repeated_identical_novelty_is_fine(tmp_path):
    f = tmp_path / "novelty.txt"
    a = "a" * 64
    f.write_text(f"{a}  new_candidate\n{a}  new_candidate\n", encoding="utf-8")

    assert read_novelty(f) == {a: "new_candidate"}


def test_malformed_novelty_lines_raise(tmp_path):
    for bad in ("notahash  new_candidate", "a" * 64, "a" * 64 + "  a  b"):
        f = tmp_path / "novelty.txt"
        f.write_text(bad + "\n", encoding="utf-8")
        with pytest.raises(ValueError):
            read_novelty(f)


def test_merge_skips_excluded_images(tmp_path, monkeypatch):
    """The whole point: an excluded hash keeps that image out of the dataset,
    however it was named or which source it came from."""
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
    monkeypatch.setattr(merge, "read_excluded_duplicates", lambda: {doomed})
    monkeypatch.setattr(merge, "read_excluded_manual", set)

    pairs = merge.collect_pairs(raw)
    unique, _ = merge.dedupe(pairs)
    kept = [p for h, p in unique if h not in {doomed}]
    assert len(pairs) == 4
    assert len(kept) == 3
    assert all(p.image.name != "2.jpg" for p in kept)


def test_merge_reports_held_out_images_that_were_later_excluded(tmp_path, monkeypatch):
    """A rejection made after the carve reaches the training set and nothing
    else. The held-out tree is a copy the merge never writes to, so the image
    stays on disk and the eval keeps scoring it.

    This was silent: the exclusion step runs before the held-out step, so the
    only symptom was held_out_removed counting lower than the manifest, which
    reads as a smaller set rather than as a contradiction.
    """
    import ecosort.merge as merge

    raw = tmp_path / "raw" / "src" / "train"
    (raw / "images" / "val").mkdir(parents=True)
    (raw / "labels" / "val").mkdir(parents=True)
    images = []
    for i in range(40):
        img = raw / "images" / "val" / f"{i}.jpg"
        img.write_bytes(f"image-{i}".encode())
        (raw / "labels" / "val" / f"{i}.txt").write_text(
            "0 0.5 0.5 0.2 0.2\n", encoding="utf-8"
        )
        images.append(img)

    manifest = tmp_path / "test_manifest.txt"
    write_manifest(images[:6], manifest)
    # Two of the six held-out images are rejected afterwards.
    doomed = {sha256_of(images[0]), sha256_of(images[1])}
    monkeypatch.setattr(merge, "read_excluded_manual", lambda: doomed)
    monkeypatch.setattr(merge, "read_excluded_duplicates", set)
    monkeypatch.setattr(merge, "read_raw_fingerprint", lambda *a, **k: None)

    stats = merge.build(
        raw_dirs=[raw],
        dataset_dir=tmp_path / "dataset",
        test_images=None,
        manifest=manifest,
        val_frac=0.5,
    )

    assert set(stats["excluded_held_out"]) == doomed
    # And the count that used to be the only clue still under-reports, which is
    # exactly why the explicit list is needed.
    assert stats["held_out_removed"] == 4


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
# The models/ handoff contract (11_gen_labels_txt.py verify())
#
# These guard invariant 5. Every one of them describes a card that is valid
# JSON, complete-looking, and wrong -- the export succeeds, nothing raises, and
# the Android side receives it. As with the leakage test above, what matters is
# that each actually triggers; a card that merely passes proves nothing.


def _load_verify():
    """11_gen_labels_txt.py is a script, not an importable module."""
    import importlib.util

    path = Path(__file__).resolve().parents[1] / "scripts" / "11_gen_labels_txt.py"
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
    """09_eval_heldout.py can score either head. Scoring the one that was not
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


def test_the_manifest_records_which_classes_were_not_measured(tmp_path, test_set):
    """--skip-class writes them into the note, and the eval reads them back:
    a class nobody carved is a decision, not a missing dataset."""
    from ecosort.integrity import read_not_measured

    f = tmp_path / "manifest.txt"
    write_manifest(sorted((tmp_path / "test").glob("*.jpg")), f,
                   note="carved by 06, seed=0; not measured: food_waste, fruit")

    assert read_not_measured(f) == {"food_waste", "fruit"}


def test_a_manifest_without_the_note_reports_nothing_skipped(tmp_path, test_set):
    from ecosort.integrity import read_not_measured

    f = tmp_path / "manifest.txt"
    write_manifest(sorted((tmp_path / "test").glob("*.jpg")), f, note="carved by 06")

    assert read_not_measured(f) == set()
    assert read_not_measured(tmp_path / "nope.txt") == set()
