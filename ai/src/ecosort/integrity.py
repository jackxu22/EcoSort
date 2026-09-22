"""Guard for the held-out test set.

The test set is 200-300 hand-picked real-world images that no script can
rebuild. It is the only evaluation baseline we can trust. Once training data
contaminates it, every NFR1 number is void -- and you cannot see it happen:
mAP just quietly looks better than it should.

Hence the policy here: trust content hashes, never filenames (the same image
downloaded twice under different names is entirely normal), and raise on any
overlap rather than warning and continuing.
"""

from __future__ import annotations

import hashlib
from pathlib import Path
from typing import Iterable, Iterator

# ai/src/ecosort/ -> ai/
MANIFEST_PATH = Path(__file__).resolve().parents[2] / "data" / "test_manifest.txt"

IMAGE_SUFFIXES = {".jpg", ".jpeg", ".png", ".bmp", ".webp"}

# Two exclusion lists, deliberately separate. Both are content hashes in git,
# so a judgement survives a re-download and reaches everyone else's clone.
#
# They are split because they have opposite lifecycles, and holding them in one
# file made a routine operation destructive. excluded_duplicates.txt is DERIVED:
# a near-duplicate pass regenerates it wholesale, and re-running that pass over
# a grown library should happen every time new data lands. excluded_manual.txt
# is a JUDGEMENT: a person looked at an image and said no, and nothing can
# recompute that.
#
# While they shared a file, refreshing the derived half meant destroying the
# other. On 2026-08-24 that cost 432 hand-made rejections, because the only way
# to get a clean duplicate pass over the whole library was to wipe everything.
DATA_DIR = Path(__file__).resolve().parents[2] / "data"
EXCLUDED_DUPLICATES_PATH = DATA_DIR / "excluded_duplicates.txt"
EXCLUDED_MANUAL_PATH = DATA_DIR / "excluded_manual.txt"

# Per-image class verdicts, for source classes label_map.yaml cannot settle
# by name. A source dataset may use one label for two things -- Roboflow's
# `can` covers drink cans and food tins, its `plastic_box` covers takeaway
# containers, cups and storage crates -- and which is which was decided by
# looking. Keyed by content hash, so the judgement survives a re-download.
VERDICTS_PATH = DATA_DIR / "roboflow_verdicts.txt"

# Which Roboflow images carry anything new, decided by clustering the whole
# source against the library before any of it was imported. Same hash space as
# VERDICTS_PATH -- the source bytes under zoo/, before the fetcher resizes.
#
# This exists because the usual arrangement does not hold for this source.
# Everywhere else a fetcher imports its whole dataset and the near-duplicate
# pass sorts out redundancy afterwards, on raw/ hashes. That works when a
# source is mostly novel. Roboflow is 86% redundant -- 4,718 images byte-
# identical to Drinking Waste and 7,552 of Roboflow's own augmented copies --
# and importing it whole was measured, not guessed: of 9,036 images imported,
# 7,748 were already known to be redundant, and the pass at threshold 0.2 then
# missed 399 of them. Augmentation moves an image far enough in embedding
# space to survive the threshold, so the pass cannot be the only defence.
#
# 399 stray copies inside 1,514 kept images is 26%, and inflating a class with
# copies of its own images is exactly what left cardboard_box with more
# training data than any other class and a score that has never reflected
# it. So the clustering verdict is recorded here and the
# fetcher honours it, rather than being rediscovered from a raw/ tree that
# should never have held those images.
NOVELTY_PATH = DATA_DIR / "roboflow_novelty.txt"

# Corrections to a class a source got wrong, decided by looking at the image.
#
# THIS ONE IS KEYED ON THE raw/ HASH, unlike VERDICTS_PATH and NOVELTY_PATH
# above -- the images are already imported, and the raw/ bytes are what every
# downstream tree copies. Keying it on the zoo hash instead would miss every
# lookup in silence and the corrections would evaporate.
#
# Needed because two source classes are broader than the EcoSort class they
# were mapped to, and no name-level table can fix that:
#
#   hf_garbage `Plastic`  -> plastic_bottle, but `Plastic` is a material and
#                            covers containers and bags as well as bottles
#   openimages `Box`      -> cardboard_box, the case 0002 has always flagged
#
# Applied by rewriting the label files in place, in raw/ and in the held-out
# tree. Nothing fingerprints a label file -- source_fingerprints and the
# coverage stamp both hash images only -- so a correction does not disturb the
# exclusion lists, the manifest or the duplicate coverage. It is idempotent:
# once the `from` class is gone from an image, re-applying does nothing.
#
# The file is the record, the rewrite is the effect. Re-running a fetcher
# discards the rewrite and this file is how it comes back.
RELABEL_PATH = DATA_DIR / "relabel.txt"

# The one verdict that means "import this". Everything else is a redundancy
# finding: a byte-identical twin elsewhere in the library, an augmented copy
# from inside the source, or an image shared with another dataset.
NOVELTY_KEEP = "new_candidate"

# Stamped into the manifest when it is written, and checked before the held-out
# set is used. The held-out images are moved out of the source exports before
# the merge runs, so nothing regenerates their label files when the class list
# changes -- and stale ids are not out of range, so validate_labels() cannot see
# the problem either.
CLASSES_VERSION_KEY = "classes_version:"

# Stamped into excluded_duplicates.txt: how many images the pass that wrote
# it looked at, and a fingerprint of exactly which. Needed because the
# exclusion list alone cannot answer "has this image been checked?" -- an
# image absent from it was either kept deliberately or never examined, and
# those look identical. Open Images sat at 7 exclusions out of 9091 and read
# as an unusually clean source; it was an unchecked one.
COVERAGE_KEY = "covered:"

# Stamped into excluded_manual.txt beside each batch of judgements: the state
# of raw/ the reviewer was actually looking at, per source.
#
# A hand-made rejection is a hash of specific bytes. Re-running a fetcher is
# not guaranteed to reproduce those bytes -- Open Images can re-encode, a
# HuggingFace repo can be edited, a TACO image host can change -- and when
# they differ the rejection simply stops matching. Nothing raises: the image
# quietly returns to the training set. This is the third form of the same
# blindness the coverage stamp fixed for duplicates. "Not in the exclusion
# list" can mean checked-and-kept, never-checked, or checked-but-no-longer-
# the-same-file, and only a record of what was looked at tells them apart.
RAW_FINGERPRINT_KEY = "raw:"

_CHUNK = 1 << 20  # 1 MiB


def sha256_of(path: Path) -> str:
    """SHA256 of an image's contents. Chunked -- test images can be a few MB."""
    digest = hashlib.sha256()
    with open(path, "rb") as fh:
        while chunk := fh.read(_CHUNK):
            digest.update(chunk)
    return digest.hexdigest()


def read_manifest(manifest: Path = MANIFEST_PATH) -> set[str]:
    """Read the manifest and return the set of hashes.

    Format: one lowercase SHA256 per line. Blank lines and `#` comments are
    ignored -- the comments matter, otherwise nobody remembers when this
    manifest was generated or against what.
    """
    if not manifest.exists():
        raise FileNotFoundError(
            f"{manifest} not found. Run "
            f"`07_merge_split.py --rebuild-test-manifest` to record the "
            f"held-out test set's hashes first."
        )

    return _parse_hashes(manifest)


NOT_MEASURED_KEY = "not measured:"


def read_not_measured(manifest: Path = MANIFEST_PATH) -> set[str]:
    """Classes the carve deliberately left out of the held-out set.

    06_carve_heldout.py --skip-class records them in the manifest note. The
    eval reads them so it can tell a decision from a data problem: a class with
    no held-out instances because nobody carved any needs a decision, and one
    with too few because the sources hold too few needs more data. Reporting
    the first as the second sent the last reader looking for a dataset that was
    never missing.
    """
    if not manifest.exists():
        return set()
    for line in comment_lines(manifest):
        _, marker, rest = line.partition(NOT_MEASURED_KEY)
        if marker:
            return {name.strip() for name in rest.split(",") if name.strip()}
    return set()


def write_manifest(
    test_images: Iterable[Path],
    manifest: Path = MANIFEST_PATH,
    note: str = "",
) -> int:
    """Record the held-out test set's hashes into the manifest (which is in
    git). Returns the number of entries.

    Only run this when the test set itself changes. Every manifest change
    should be its own commit with a justification.
    """
    files = sorted(p for p in test_images if p.suffix.lower() in IMAGE_SUFFIXES)
    if not files:
        raise ValueError("no test images found; refusing to write an empty manifest")

    from ecosort.classes import classes_version

    lines = [
        "# EcoSort held-out test set -- one image content SHA256 per line.",
        "# Generated by ecosort.integrity.write_manifest(). Do not edit by hand.",
        "# Any overlap between training data and these hashes makes",
        "# 07_merge_split.py raise.",
        f"# {CLASSES_VERSION_KEY} {classes_version()}",
    ]
    if note:
        lines += [f"# {line}" for line in note.splitlines()]
    lines += ["", *sorted(sha256_of(p) for p in files)]

    manifest.parent.mkdir(parents=True, exist_ok=True)
    manifest.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    return len(files)


def assert_no_leakage(
    train_files: list[Path], manifest: Path = MANIFEST_PATH
) -> None:
    """Raise if any test image appears in the training set. Never warn-and-pass.

    Call site: 07_merge_split.py, BEFORE the dataset is written to disk.
    Calling it afterwards is pointless -- the dirty data is already on disk and
    the next person to run `make train` picks it up anyway.
    """
    test_hashes = read_manifest(manifest)
    if not test_hashes:
        raise RuntimeError(
            f"{manifest} contains no hashes. Either the test set does not exist "
            f"yet or the manifest was emptied. Neither counts as a passing check."
        )

    leaked: dict[str, Path] = {}
    for path in train_files:
        digest = sha256_of(path)
        if digest in test_hashes and digest not in leaked:
            leaked[digest] = path

    if leaked:
        sample = "\n".join(f"  {h[:12]}...  {p}" for h, p in list(leaked.items())[:10])
        more = f"\n  ...and {len(leaked) - 10} more" if len(leaked) > 10 else ""
        raise RuntimeError(
            f"test set leakage: {len(leaked)} image(s) appear in both the "
            f"training set and the held-out test set\n{sample}{more}\n"
            f"Remove them from the training data and re-run. Do not edit this "
            f"check."
        )


_HEX = frozenset("0123456789abcdef")


def is_sha256(token: str) -> bool:
    """A lowercase 64-character hex digest, and nothing else.

    Three files are keyed on one of these and each used to spell the check
    out. They agreed, which is the only reason a fourth reader would have
    trusted any of them.
    """
    return len(token) == 64 and all(c in _HEX for c in token)


def data_lines(path: Path) -> Iterator[tuple[int, str, str]]:
    """(line number, stripped line, raw line) for every record in a list file.

    Blank lines and `#` comments are skipped. The raw line comes back too
    because every caller that raises wants to quote what it actually saw.

    Every file this module reads shares one format -- one record per line, `#`
    comments carrying the metadata -- and this is half of it. utf-8-sig
    because the team spans Windows and Linux and a BOM would otherwise be
    read as part of the first record.
    """
    for lineno, raw in enumerate(
        path.read_text(encoding="utf-8-sig").splitlines(), 1
    ):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        yield lineno, line, raw


def comment_lines(path: Path) -> Iterator[str]:
    """The body of every `#` line, with the marker and whitespace removed.

    The other half of the format. Comments are not decoration in these files:
    they carry the coverage stamp and the per-source fingerprints, which is
    how a list can say what library it was computed against.

    A stamp is only ever read from a comment. read_raw_fingerprint() used to
    accept a bare line as well, which no writer produces and _parse_hashes
    would reject as a malformed hash.
    """
    for raw in path.read_text(encoding="utf-8-sig").splitlines():
        line = raw.strip()
        if line.startswith("#"):
            yield line.lstrip("#").strip()


def _parse_hashes(path: Path) -> set[str]:
    """One lowercase SHA256 per line; blank lines and `#` comments ignored.

    The comments matter -- without them nobody remembers when a hash file was
    generated or against what.
    """
    hashes: set[str] = set()
    for lineno, line, raw in data_lines(path):
        # Tolerate `sha256sum` style "<hash>  <filename>"; keep the first field
        token = line.split()[0].lower()
        if not is_sha256(token):
            raise ValueError(f"{path}:{lineno} is not a valid SHA256: {raw!r}")
        hashes.add(token)
    return hashes


_DUPLICATES_HEADER = [
    "# EcoSort near-duplicate exclusions -- one image content SHA256 per line.",
    "#",
    "# DERIVED, NOT A JUDGEMENT. Written wholesale by",
    "# `review.py --near-duplicates`, and safe to delete: re-running that pass",
    "# rebuilds it exactly. Re-run it whenever new data lands, because nothing",
    "# else covers the training set -- merge.dedupe() is exact-SHA256 only and",
    "# cannot see a re-encode, and 06_carve_heldout.py clusters only to decide",
    "# the held-out split.",
    "#",
    "# Hand-made rejections live in excluded_manual.txt and must never be put",
    "# here: this file gets overwritten.",
]

_MANUAL_HEADER = [
    "# EcoSort manual exclusions -- one image content SHA256 per line.",
    "#",
    "# A JUDGEMENT, NOT DERIVED. A person looked at the image and said no -- a",
    "# mislabelled object, a box around the wrong thing, a photo nothing like",
    "# how the app will be used. Nothing can recompute these, so this file is",
    "# append-only and no tool may overwrite it.",
    "#",
    "# Written by `review.py --apply`. Near-duplicate results belong in",
    "# excluded_duplicates.txt, which is regenerated and would take these with",
    "# it.",
]


def library_fingerprint(hashes: Iterable[str]) -> str:
    """A stable id for one set of image hashes, order-independent."""
    digest = hashlib.sha256()
    for value in sorted({h.lower() for h in hashes}):
        digest.update(value.encode("ascii"))
    return digest.hexdigest()


def read_coverage(path: Path = EXCLUDED_DUPLICATES_PATH) -> tuple[int, str] | None:
    """(image count, fingerprint) of the library the duplicate pass covered.

    None when the file predates the stamp or does not exist, which callers must
    treat as "coverage unknown" rather than "coverage complete".
    """
    if not path.exists():
        return None
    for body in comment_lines(path):
        if not body.startswith(COVERAGE_KEY):
            continue
        parts = body[len(COVERAGE_KEY):].split()
        if len(parts) == 2 and parts[0].isdigit():
            return int(parts[0]), parts[1].lower()
    return None


def source_fingerprints(exports: Iterable[Path]) -> dict[str, tuple[int, str]]:
    """Per-source (image count, fingerprint) over a list of export directories.

    Takes the exports rather than the root they sit under, so it fingerprints
    exactly what the merge was handed rather than re-discovering a possibly
    different set.

    Per source rather than one figure for the lot, because the useful question
    after a drift is "which fetcher do I re-check?" and a single hash cannot
    answer it.
    """
    per_source: dict[str, list[str]] = {}
    for export in exports:
        export = Path(export)
        source = export.parent.name
        digests = per_source.setdefault(source, [])
        for path in export.rglob("*"):
            if path.suffix.lower() in IMAGE_SUFFIXES:
                digests.append(sha256_of(path))
    return {
        source: (len(digests), library_fingerprint(digests))
        for source, digests in sorted(per_source.items())
    }


def format_raw_fingerprint(fingerprints: dict[str, tuple[int, str]]) -> str:
    """The stamp as note text, one source per line."""
    return "\n".join(
        f"{RAW_FINGERPRINT_KEY} {source} {count} {digest}"
        for source, (count, digest) in sorted(fingerprints.items())
    )


def read_raw_fingerprint(
    path: Path = EXCLUDED_MANUAL_PATH,
) -> dict[str, tuple[int, str]] | None:
    """The most recent raw/ stamp in a list file, or None if never stamped.

    The most recent, because the file is append-only and each review session
    stamps its own: the last one describes the tree the newest judgements were
    made against, which is the one worth checking.
    """
    if not path.exists():
        return None
    latest: dict[str, tuple[int, str]] = {}
    for body in comment_lines(path):
        if not body.startswith(RAW_FINGERPRINT_KEY):
            continue
        parts = body[len(RAW_FINGERPRINT_KEY):].split()
        if len(parts) == 3 and parts[1].isdigit():
            source, count, digest = parts[0], int(parts[1]), parts[2].lower()
            if source in latest:
                latest = {}  # a newer block started; keep only it
            latest[source] = (count, digest)
    return latest or None


def compare_raw_fingerprint(
    recorded: dict[str, tuple[int, str]] | None,
    current: dict[str, tuple[int, str]],
) -> list[str]:
    """Sources whose bytes have moved since the judgements were made."""
    if recorded is None:
        return []
    drift = []
    for source, (count, digest) in sorted(current.items()):
        was = recorded.get(source)
        if was is None:
            drift.append(f"{source}: new since the last manual review ({count} images)")
        elif was != (count, digest):
            drift.append(
                f"{source}: {was[0]} images at review time, {count} now"
                if was[0] != count
                else f"{source}: same {count} images but different bytes"
            )
    for source, (count, _) in sorted(recorded.items()):
        if source not in current:
            drift.append(f"{source}: was reviewed ({count} images) and is now gone")
    return drift


def read_verdicts(path: Path = VERDICTS_PATH) -> dict[str, dict[str, str]]:
    """image hash -> {source class: ecosort class}, from a verdicts file.

    An image absent from the result has no per-image ruling and takes whatever
    label_map.yaml says. An image present for one source class but not another
    is ruled on only for that one.
    """
    if not path.exists():
        return {}
    verdicts: dict[str, dict[str, str]] = {}
    for lineno, line, raw in data_lines(path):
        parts = line.split()
        if len(parts) != 2 or "=" not in parts[1]:
            raise ValueError(
                f"{path}:{lineno} is not `<sha256>  <source>=<target>`: {raw!r}"
            )
        digest, rule = parts[0].lower(), parts[1]
        if not is_sha256(digest):
            raise ValueError(f"{path}:{lineno} does not start with a SHA256: {raw!r}")
        source, target = rule.split("=", 1)
        if not source or not target:
            raise ValueError(f"{path}:{lineno} has an empty side: {raw!r}")
        existing = verdicts.setdefault(digest, {})
        if source in existing and existing[source] != target:
            # Two rulings for one image and one source class. Silently keeping
            # either would make the import depend on file order.
            raise ValueError(
                f"{path}:{lineno} contradicts an earlier line: {source} is "
                f"already {existing[source]} for {digest[:12]}..., now {target}"
            )
        existing[source] = target
    return verdicts


def read_relabels(path: Path = RELABEL_PATH) -> dict[str, dict[str, str]]:
    """image hash -> {wrong class: right class}, from a relabel file.

    Same on-disk format as read_verdicts and the same parser, but a different
    hash space and a different meaning, so it is a separate function rather
    than a default argument: these hashes are of the raw/ image, AFTER import,
    and a verdict file's are of the zoo/ source before it. See RELABEL_PATH.

    An absent file returns {}, which means "no corrections", and is normal.
    """
    return read_verdicts(path)


def merge_relabels(
    recorded: dict[str, dict[str, str]], tagged: dict[str, dict[str, str]]
) -> dict[str, dict[str, str]]:
    """The recorded corrections plus the newly tagged ones.

    A review round adds to relabel.txt and never replaces it. Once the review
    dataset is rebuilt the class tags are gone -- `--build` does not carry them
    over -- so the file is the only record left, and rewriting it from the tags
    of the current round would silently drop every earlier correction.

    An image already corrected one way and now tagged another is refused
    rather than resolved: stacking a second rule on an image whose label file
    was already rewritten by the first can cycle between the two on re-apply.
    """
    out = {digest: dict(rule) for digest, rule in recorded.items()}
    for digest, rule in tagged.items():
        if digest in out and out[digest] != rule:
            raise ValueError(
                f"{digest[:12]}... is already corrected as {out[digest]}, and is now "
                f"tagged {rule}. Resolve it in relabel.txt by hand."
            )
        out[digest] = dict(rule)
    return out


def read_novelty(path: Path = NOVELTY_PATH) -> dict[str, str]:
    """image hash -> clustering verdict, from a novelty file.

    See NOVELTY_PATH for why this is separate from the near-duplicate pass.
    The hashes are of the SOURCE image under zoo/, like read_verdicts and
    unlike every excluded_*.txt -- mixing the two spaces misses every lookup
    without raising, which here would silently import the whole source.

    An absent file returns {}. The caller decides what that means: for the
    Roboflow fetcher it is fatal, because importing 14,466 images when 1,992
    are new is the failure this file exists to prevent.
    """
    if not path.exists():
        return {}
    out: dict[str, str] = {}
    for lineno, line, raw in data_lines(path):
        parts = line.split()
        if len(parts) != 2:
            raise ValueError(f"{path}:{lineno} is not `<sha256>  <verdict>`: {raw!r}")
        digest, verdict = parts[0].lower(), parts[1]
        if not is_sha256(digest):
            raise ValueError(f"{path}:{lineno} does not start with a SHA256: {raw!r}")
        if digest in out and out[digest] != verdict:
            # One image cannot be both novel and redundant. Keeping either
            # silently would make the import depend on file order.
            raise ValueError(
                f"{path}:{lineno} contradicts an earlier line: {digest[:12]}... is "
                f"already {out[digest]}, now {verdict}"
            )
        out[digest] = verdict
    return out


def read_hashes(path: Path) -> set[str]:
    """Hashes from one list file. An absent or empty file is simply empty.

    Nothing here is a guard that must fire, unlike the test manifest, so a
    missing file means "nothing excluded yet" rather than an error.
    """
    return _parse_hashes(path) if path.exists() else set()


def read_excluded_duplicates(path: Path = EXCLUDED_DUPLICATES_PATH) -> set[str]:
    """The derived half: images a near-duplicate pass judged redundant."""
    return read_hashes(path)


def read_excluded_manual(path: Path = EXCLUDED_MANUAL_PATH) -> set[str]:
    """The human half: images a person rejected on their own merits."""
    return read_hashes(path)


def read_excluded() -> set[str]:
    """Every excluded hash, both lists. What the merge actually filters on."""
    return read_excluded_duplicates() | read_excluded_manual()


def append_excluded_manual(
    hashes: Iterable[str], path: Path = EXCLUDED_MANUAL_PATH, note: str = ""
) -> int:
    """Add hand-made rejections. Returns how many were new.

    Appends rather than rewrites: each review session builds on the last, and a
    rejection must not quietly disappear because someone later reviewed a
    different subset. Nothing regenerates this file, so nothing may overwrite it.
    """
    existing = read_hashes(path)
    new = sorted({h.lower() for h in hashes} - existing)
    if not new:
        return 0

    path.parent.mkdir(parents=True, exist_ok=True)
    lines: list[str] = []
    if not path.exists():
        lines += _MANUAL_HEADER + [""]
    if note:
        lines += [f"# {line}" for line in note.splitlines()]
    lines += new

    with open(path, "a", encoding="utf-8", newline="\n") as fh:
        fh.write("\n".join(lines) + "\n")
    return len(new)


def write_excluded_duplicates(
    hashes: Iterable[str],
    path: Path = EXCLUDED_DUPLICATES_PATH,
    note: str = "",
    covered: Iterable[str] | None = None,
) -> int:
    """Replace the duplicate list outright. Returns how many hashes it holds.

    Overwrites on purpose, which is the reason this is a separate file at all.
    The list describes one clustering of one library; when the library grows the
    old answer is not a partial answer to add to, it is the answer to a
    different question. Appending would accumulate the verdicts of every library
    the project ever had.

    Safe to delete: re-running the near-duplicate pass rebuilds it exactly.

    [covered] is every hash the pass examined, not just the ones it rejected.
    It is stamped into the header so a later step can ask whether the pass
    covered the library it is looking at, which the exclusions alone cannot
    say.
    """
    ordered = sorted({h.lower() for h in hashes})
    path.parent.mkdir(parents=True, exist_ok=True)
    lines = list(_DUPLICATES_HEADER)
    if covered is not None:
        seen = {h.lower() for h in covered}
        lines.append(f"# {COVERAGE_KEY} {len(seen)} {library_fingerprint(seen)}")
    if note:
        lines += [f"# {line}" for line in note.splitlines()]
    lines += [""] + ordered
    path.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    return len(ordered)


def manifest_classes_version(manifest: Path = MANIFEST_PATH) -> str | None:
    """The classes.yaml version the manifest was written under, if stamped."""
    if not manifest.exists():
        return None
    for body in comment_lines(manifest):
        if CLASSES_VERSION_KEY in body:
            return body.split(CLASSES_VERSION_KEY, 1)[1].strip()
    return None


def assert_test_set_current(manifest: Path = MANIFEST_PATH) -> None:
    """Refuse to use a held-out set built under a different class list.

    This exists because of a real failure. The class list went from 5 to 12,
    every source was re-exported, and the held-out set was not -- it lives
    outside the merge, having been moved out of the exports beforehand. Its
    label files still carried the old ids, which are perfectly in range for the
    new list, so nothing raised. The model scored mAP50 0.008 against ground
    truth where `1` still meant the old `plastic`.
    """
    from ecosort.classes import classes_version

    stamped = manifest_classes_version(manifest)
    current = classes_version()
    if stamped is None:
        raise RuntimeError(
            f"{manifest} has no `{CLASSES_VERSION_KEY}` stamp, so it predates "
            f"this check and its labels may be in an older class id space. "
            f"Re-carve the held-out set and re-run "
            f"`07_merge_split.py --rebuild-test-manifest`."
        )
    if stamped != current:
        raise RuntimeError(
            f"the held-out set was built for classes.yaml {stamped}, but "
            f"classes.yaml is now {current}. Its label files still use the old "
            f"class ids, which are in range for the new list and so fail "
            f"silently -- the model would be scored against the wrong ground "
            f"truth. Re-carve the held-out set from the current exports and "
            f"re-run `07_merge_split.py --rebuild-test-manifest`."
        )
