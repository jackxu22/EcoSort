# SCRUM-57 — findings from the emulator pass

Captured on a Pixel 9 AVD (API 36, 1080x2424, 440dpi) on 2026-09-23, light and
dark, all four tabs. Screenshots are in the session scratchpad.

**This file is working notes, not a deliverable.** It exists so the overnight
pass is reviewable in the morning: every fix below is listed with what it was,
what it became, and why. Nothing here has been committed or pushed.

> The AVD is a Pixel 9, not the POCO F6 reference device. Layout, theming and
> contrast findings carry over; anything about frame rate or camera behaviour
> does not, and is not recorded here.

---

## Confirmed defects

### D1 — Scan: the saved-items chip sits on top of the status pills
**Severity: high.** The instruments row (`CAM / AI / in view`) is aligned
TopStart and the saved-items chip TopEnd, both inside the preview Box. With
two pills they cleared each other; SCRUM-49 added a third and they now
overlap, so "N in view" is unreadable in both themes.

This is a regression from my own SCRUM-49 change.

### D2 — Impact: "Unlocked" is drawn in two different colours
**Severity: medium.** On the achievements row, `First Scan` renders its
"Unlocked" label amber and `Recycle Streak 3` renders the same word green. One
state, two colours, side by side. A design system that cannot agree with
itself across two adjacent cards is the exact thing this ticket is for.

### ~~D3 — History: the last card is cut off by the navigation bar~~
**Withdrawn. This was my misdiagnosis, and the fix for it was a regression.**

What I saw was a card cut off at the bottom of a screenshot, and I read it as
the list running under the navigation bar. It was a list of six items in a
scrollable column: the card was simply below the fold, which is what below the
fold looks like.

`EcoSortApp` already hands the Scaffold's `innerPadding` to the NavHost, so
every screen's content area ends above the bar. Scrolling to the end of the
list proves it -- the last card sits fully visible with clear space beneath.

The 96dp of bottom padding I added "to fix" it did nothing but leave 96dp of
dead space at the end of the list. Reverted, along with the
`Spacing.bottomBarClearance` token invented for it.

Recorded rather than deleted because the lesson is worth keeping: a screenshot
shows one scroll position, and "content I cannot see" is not the same fact as
"content that cannot be seen".

### D4 — Impact: the achievements row clips mid-word
**Severity: low.** The horizontally scrolling achievements row cuts the third
card through the middle of a word with no fade or peek treatment, which reads
as a layout bug rather than as "there is more to the right".

### D6 — History cannot tell "loading" from "you have no history"
**Severity: high.** Found by accident: a screenshot taken immediately after
switching to the tab shows `0 items`, an empty Category breakdown card and an
empty Recent scans list. A second later the same screen shows six items.

Nothing marks the first state as provisional, so a user who opens History and
looks away for half a second is told, confidently and wrongly, that they have
never scanned anything. The ticket asks for an empty state *and* a loading
indicator precisely because these are two different facts.

### D7 — Two palette colours are hard to read on the dark surface
**Severity: medium. Recorded, deliberately not fixed.**

Side by side on the same dark card, the blue `Blue Bin (Recyclable)` tag is
crisp and the brown `Brown Bin (Organic)` tag is muddy -- the brown
(`0xFF8D6E63`) sits close enough to the dark surface that its outline and label
lose definition. The Paper category colour has the same problem in the History
breakdown bars and its `CategoryDisc`, for the same reason: it is the same
brown.

Not changed, because the instruction for this pass was to leave the palette
alone while the category list is still moving. When the team does settle it,
this is a one-line change each in `DisposalBinUi.tagColor` and
`WasteCategoryUi.markerColor` -- both need a lighter tone for dark mode, or a
per-theme pair the way `Color.kt` does it everywhere else.

It is worth noting that "flawless rendering in both light and dark" is one of
this ticket's acceptance criteria, so this is open work, not a closed decision.

### D8 — Leaderboard prints its own title under the app bar's
**Severity: medium.** `EcoSortApp`'s top bar already shows "Leaderboard", and
the screen opened with a `headlineSmall` reading "Leaderboard" again directly
beneath it. Challenge, on the same nav pattern, gets this right: its bar says
"Multi-Sort Challenge" and its content opens with "Ready to sort?" -- a heading
that says something the bar does not.

### D9 — Body copy uses `--` where it means an em dash
**Severity: low.** Three user-facing strings render a literal double hyphen
mid-sentence. It is a source-code convention that escaped into the product.

### D10 — `StatsScreen` is unreachable
**Severity: low, and not a design defect.** `ui/stats/StatsScreen.kt` is
referenced by no route in `EcoSortNavHost`; History absorbed what it did. It
is dead code carrying its own spacing and colour decisions, so it will keep
showing up in every design-system sweep and never on a device.

Left in place -- deleting another engineer's screen is not this ticket's call,
and it may be staged for a route that has not landed. Flagged for the team.

### D11 — Four surface treatments, no rule, no explicit elevation
**Severity: medium. Documented, deliberately not applied — needs the team.**

Audit of the UI package:

| Screen | ElevatedCard | OutlinedCard | Card | Surface |
|---|---|---|---|---|
| Impact | 2 | 1 | 6 | 2 |
| History | 1 | 0 | 6 | 1 |
| Learn | 0 | 0 | 6 | 0 |
| Leaderboard | 0 | 0 | 4 | 0 |
| Challenge | 0 | 0 | 3 | 0 |
| Scan | 0 | 0 | 3 | 0 |
| Login | 0 | 0 | 1 | 0 |

And **not one explicit elevation value in the whole package** -- every card
takes whatever default its component ships with. So "which surface sits above
which" has never actually been decided; it is a side effect of which component
each author reached for.

The rule is written up on `Elevation` in `ui/theme/Spacing.kt`, and **has now
been applied** -- see F8.

### D5 — No spacing or elevation tokens
**Severity: medium (the ticket's own acceptance criterion).** 169 hard-coded
`.dp` values across the UI package, and no elevation scale at all. Changing a
padding today means finding every site by hand.

---

## Not a SCRUM-57 defect, but worth raising

### N1 — Impact metrics read zero after six scans
History shows 6 scanned items and `First Scan` is unlocked, while the Impact
tab shows `0.0 kg CO2e`, `0.0 L`, `0.00 Trees` and `0 / 101 XP`. Either the
ledger is not folding scans into the profile, or the profile being displayed
belongs to a different user than the one the scans were written under.

Owner is whoever holds the gamification engine (SCRUM-63), not this ticket.
Recorded here only because the emulator pass is where it surfaced.

---

## Fixes applied

### F1 — D1: status pills moved to the foot of the preview
`ScanScreen`: `ScanStatusRow` aligns `BottomStart` instead of `TopStart`, so
the saved-items chip has the top band to itself. Verified on the emulator: all
three pills readable, no overlap.

### ~~F2 — D3: History list clears the navigation bar~~
Reverted. See the withdrawn D3 above: the defect was not real and this change
only added dead space. `HistoryScreen` is back to a uniform `PaddingValues`,
and the token it introduced is gone.

### F3 — D2: one state, one colour
`ImpactScreen.BadgeStatusLine`: the "Unlocked" label takes
`colorScheme.primary` instead of the badge's own `accentColor`. The accent
still owns the icon and the in-progress bar, which is the decoration it was
for. Pixel diff against the pre-fix capture: 0.11% of the screen changed, and
the changed region is exactly the two status lines.

### F4 — D5: spacing and elevation tokens
New `ui/theme/Spacing.kt` with a 4dp scale (`Spacing.xs`..`xxl`, plus
`bottomBarClearance`) and Material 3 tonal `Elevation` levels. 85 spacing
values across 11 files now reference the scale.

Only `padding(...)`, `PaddingValues(...)` and `spacedBy(...)` were rewritten --
the places where a number is unambiguously *space between things*. Icon sizes,
stroke widths and `minWidth` floors were left alone on purpose: an 18dp icon is
18dp because that is how big the icon should be, and coupling it to the padding
scale means one has to move when the other does.

The token values are identical to what they replaced, so this changed nothing
on screen and was not meant to. Naming the values is what makes the next
step -- deciding whether they are the *right* values -- a single edit instead
of 85.

### F5 — D6: History tells loading, empty and populated apart
`HistoryViewModel.records` is now `StateFlow<List<ScanRecord>?>` starting at
`null`. The empty list was doing double duty as the placeholder, so the two
facts -- "no answer yet" and "the answer is none" -- were the same value and
the screen could not distinguish them.

`HistoryScreen` renders a spinner for null and a real empty state for the
empty list. The empty state uses `history_empty_title` and `history_empty`,
two strings that had been defined since M1 and **never referenced by anything**
-- the empty state had been specified and then not built.

A filter matching nothing deliberately keeps the chips and summary on screen:
there the answer is "not in this window", and hiding the window control would
leave the user no way back.

New test `records are null until the first read lands` pins the distinction.

### F6 — D8: Leaderboard stops repeating the app bar
`LeaderboardScreen` no longer draws its own `leaderboard_title` heading. The
period tabs now sit directly under the bar, which is what every other pushed
screen does. Verified on the emulator.

### F7 — D9: em dashes in body copy
`challenge_ready_body`, `challenge_guest_hint` and `leaderboard_empty` use a
real em dash. XML comments were left alone -- the `-->` in a comment is not
prose.

### F8 — D11: one surface rule, applied
Eleven card sites now state their level explicitly, by what the card *is*
rather than by which component its author reached for:

| Level | Cards |
|---|---|
| `level0` (outlined) | History's Category breakdown; Impact's badge cards |
| `level1` | History Stat and scan rows; Impact metric tiles; Leaderboard rows; Learn material rows |
| `level2` | Challenge entry card; Scan detection card; Learn Mode question; Leaderboard podium; Impact profile header; Challenge's in-play card |

`ElevatedCard` is gone from the app. It was only ever "a card, but raised", and
with an explicit level on a plain `Card` the raising is stated rather than
implied by the choice of component.

> **Not visually verified.** `assembleDebug` and 293 tests pass, but the
> emulator was shut down before a screenshot of the result landed -- the one
> capture attempted caught the splash screen. This is the only change in this
> branch that has not been looked at on a device. Check Impact and History
> first: they had the most surfaces and therefore changed the most.

**Verification:** `assembleDebug` + 293 unit tests green after every fix. Every
fix except F8 was re-checked on the emulator against the capture that found it.
