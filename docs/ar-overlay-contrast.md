# AR overlay contrast

WBS 2.3.3 / 2.3.4 -- "high legibility in diverse ambient lighting conditions".

## The requirement, made testable

WCAG 2.1 SC 1.4.11 (non-text contrast): a graphical object needed to understand
the content needs a contrast ratio of at least **3:1** against the colours next
to it. A detection box is such an object.

The overlay draws on live camera output, so what is behind a box is unknown and
anything from a white wall to a dark bin. A requirement stated against "the
background" cannot be checked. It is checked instead against what the overlay
controls -- the colour drawn next to each outline.

## Why one colour cannot do it

Ratio of each box colour against three possible scenes:

| Stream | Colour | White | Mid-grey `#808080` | Black |
|---|---|---:|---:|---:|
| Paper | `#1E88E5` | 3.68 | **1.07** | 5.71 |
| Plastic | `#F9A825` | **1.97** | **2.00** | 10.66 |
| Metal | `#607D8B` | 4.37 | **1.11** | 4.80 |
| Glass | `#43A047` | 3.30 | **1.20** | 6.36 |
| E-waste | `#E8590C` | 3.58 | **1.10** | 5.87 |

A colour light enough for dark scenes fails on light ones and the reverse, and
every mid-tone disappears into a mid-tone scene. No palette change fixes this.

## What the overlay does

Every outline -- the solid brackets and the dashed "not sure" box -- is drawn
over a **black casing 1.5dp wider on each side**, as roads are on a map
(`BoxHalo` in `DetectionOverlay.kt`). The colour's neighbour is then always
black, whatever the scene, and the casing stands off any light scene itself.

The casing is opaque because a translucent one takes on the scene's lightness.
Worst case over a white scene, by casing opacity:

| Casing opacity | 50% | 70% | 80% | 100% |
|---|---:|---:|---:|---:|
| Weakest material stream | 1.07 (paper) | 1.93 (metal) | 2.89 (metal) | **4.80** (metal) |

## Result

| Pair | Ratio |
|---|---:|
| Weakest material stream (metal) vs casing | 4.80 |
| General waste (unrecognised item) vs casing | 4.56 |
| Quiz white vs casing | 21.0 |
| Item badge glyph vs its disc, weakest (glass) | 3.30 |

All above 3:1. `BoxContrastTest` computes these from the palette the app ships
and fails if a colour change drops any of them below 3:1.

**Not covered:** boxes deliberately faded back -- the non-focused ones when
several objects are in view (70%), and the other boxes in a Quiz scene (35%).
They are context, not the answer, and their casing fades with them.

## Checked on the device

2026-09-28, POCO F6 (the reference device, `docs/hardware-requirements.md`),
by eye: boxes against a light, a mid-tone and a dark scene all stayed legible,
with no outline lost into the background. No screenshots were kept; for the
report, capture them with `adb exec-out screencap -p > scene.png`.
