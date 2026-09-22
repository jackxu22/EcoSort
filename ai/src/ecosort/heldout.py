"""Which images go into the held-out set.

06_carve_heldout.py does the I/O -- the coverage check, the pool, the copy --
and asks this module for the choice. It lives here, not in the script, so the
properties below are tested.

Four rules, each from something measured on 2026-09-22:

1. **The quota is images, not boxes.** A box quota lets one crowded image fill
   a class: the set carved on 2026-08-27 held 257 fruit boxes from 69 images,
   74% of them in images with four or more fruit.
2. **Images crowded with any one class are not eligible**, and neither are
   images holding a box under MIN_BOX_AREA. Four or more boxes of one class is
   a market stall or a warehouse, and a box under 2% of the frame is a speck of
   litter on grass; neither is one object held up to a phone. They stay in
   TRAINING -- dropping crowds there made cardboard_box worse, see
   label_map.yaml's crowd_limits -- they just do not set the score.
3. **Sources are balanced by images**, in proportion to what each source
   contributes to the class, for the same reason as 1.
4. **Order is keyed on each image's own hash.** The held-out set is reviewed
   by hand before it is carved, and a rejection has to replace that one image.
   The previous shuffle drew from one shared random stream, and rejecting a
   single planned image re-drew 918 of the other 1,110.

What no rule here can see is label quality -- an image with one of its five
apples boxed looks uncrowded. That is what the hand review is for.
"""

from __future__ import annotations

import collections
import hashlib
from dataclasses import dataclass, field

# Four, the same threshold the cardboard crowd experiment used, where recall
# fell from 83% on one-box images to 28% at four and above.
CROWD = 4

# A box smaller than this share of the frame -- about 45x45 px at imgsz 320 --
# does not go in the set, and nor does the image holding it. The label file
# carries every box in its image, so one speck scores whether or not the image
# was drawn for it. The import filters already drop boxes under 0.5%
# (label_map.yaml's min_box_area); this is the stricter bar for measuring,
# chosen on 2026-09-23 after the review kept turning up litter a few pixels
# across in images that were otherwise fine.
MIN_BOX_AREA = 0.02

TARGET_FRAC = 0.15
TARGET_MAX = 120
# A floor for the small classes, so snack_bag does not sit on the 30-instance
# measurability line -- but never more than a quarter of a class's eligible
# images, because every held-out image is one training loses.
TARGET_MIN = 40
MIN_CAP_FRAC = 0.25

# There is no guard against serving one class pushing ANOTHER past its target.
# The box-quota carve needed one; with image quotas and source balancing it
# changed nothing on the 2026-09-22 library -- the worst class ended at 1.01x
# its target without it -- so it was removed rather than kept untested.


@dataclass(frozen=True)
class Candidate:
    """One pool image: its content hash, its source, boxes per class id, and
    the area of its smallest box as a share of the frame."""

    key: str
    source: str
    counts: dict[int, int]
    smallest_box: float = 1.0


@dataclass
class Selection:
    chosen: list[int]  # indices into the candidate list, ascending
    eligible: dict[int, int] = field(default_factory=dict)  # class id -> images
    target: dict[int, int] = field(default_factory=dict)  # class id -> images
    images: dict[int, int] = field(default_factory=dict)  # class id -> chosen images
    boxes: dict[int, int] = field(default_factory=dict)  # class id -> chosen boxes


def is_eligible(
    candidate: Candidate, crowd: int = CROWD, min_area: float = MIN_BOX_AREA
) -> bool:
    """Whether an image may be held out at all, before any class is counted.

    Crowded or holding anything tiny disqualifies the whole image, not just
    the offending class: see rule 2.
    """
    counts = candidate.counts
    return (
        bool(counts)
        and max(counts.values()) < crowd
        and candidate.smallest_box >= min_area
    )


def target_for(
    eligible: int,
    frac: float = TARGET_FRAC,
    max_images: int = TARGET_MAX,
    min_images: int = TARGET_MIN,
) -> int:
    floor = min(min_images, int(eligible * MIN_CAP_FRAC))
    return min(max_images, max(round(eligible * frac), floor))


def select(
    candidates: list[Candidate],
    seed: int = 0,
    frac: float = TARGET_FRAC,
    max_images: int = TARGET_MAX,
    min_images: int = TARGET_MIN,
    crowd: int = CROWD,
    skip: frozenset[int] = frozenset(),
    min_area: float = MIN_BOX_AREA,
) -> Selection:
    """Choose the held-out images, scarcest class first.

    Scarcity first because the scarce classes have the fewest candidates and
    the least freedom; the abundant ones can be topped up afterwards. Within a
    class, the next image comes from whichever source is furthest below its
    share, and within a source, in hash order.

    `skip` holds classes that are not to be measured yet -- a class whose
    labels have not been reviewed, or one that may be cut. An image holding
    one is left out of the set entirely rather than merely not drawn for it:
    the held-out label file carries every box in the image, so an image taken
    for another class would score the skipped one through the back door, on
    exactly the labels that are not trusted. It stays in training either way.
    """
    rank = [
        hashlib.sha256(f"{seed}:{c.key}".encode()).digest() for c in candidates
    ]

    by_class: dict[int, dict[str, list[int]]] = collections.defaultdict(
        lambda: collections.defaultdict(list)
    )
    for i, c in enumerate(candidates):
        if is_eligible(c, crowd, min_area) and not c.counts.keys() & skip:
            for cid in c.counts:
                by_class[cid][c.source].append(i)

    eligible = {cid: sum(map(len, srcs.values())) for cid, srcs in by_class.items()}
    target = {
        cid: target_for(n, frac, max_images, min_images) for cid, n in eligible.items()
    }

    chosen: set[int] = set()
    images: collections.Counter = collections.Counter()
    src_images: dict[int, collections.Counter] = collections.defaultdict(
        collections.Counter
    )

    for cid in sorted(by_class, key=lambda c: (eligible[c], c)):
        queues = {
            src: collections.deque(sorted(members, key=rank.__getitem__))
            for src, members in by_class[cid].items()
        }
        while images[cid] < target[cid]:
            best = None
            for src, q in sorted(queues.items()):
                # Already chosen while serving another class: it counts for
                # this one too, and stays chosen, so drop it from the queue.
                while q and q[0] in chosen:
                    q.popleft()
                if q:
                    key = (src_images[cid][src] / len(by_class[cid][src]), rank[q[0]])
                    if best is None or key < best[0]:
                        best = (key, src)
            if best is None:
                break
            pick = queues[best[1]].popleft()
            chosen.add(pick)
            for o in candidates[pick].counts:
                images[o] += 1
                src_images[o][candidates[pick].source] += 1

    boxes: collections.Counter = collections.Counter()
    for i in chosen:
        boxes.update(candidates[i].counts)
    return Selection(
        chosen=sorted(chosen),
        eligible=eligible,
        target=target,
        images=dict(images),
        boxes=dict(boxes),
    )
