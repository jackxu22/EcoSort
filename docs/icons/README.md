# Icons

## Launcher icon (`launcher.svg`)

The brand sprout (the same geometry as `SproutMark` in
`ui/common/Illustrations.kt`) inside a camera viewfinder, white and pale green
on a diagonal forest gradient (#40916C to #1B4332). Shipped as an adaptive
icon: `res/drawable/ic_launcher_background.xml` (the gradient) and
`ic_launcher_foreground.xml` (viewfinder + sprout, also the monochrome
layer). The SVG is both layers stacked, unmasked, on the 108dp grid; change it
and the two drawables together. Everything visible stays inside the 66dp safe
circle, so no launcher mask crops it.

Original work for EcoSort (2026-10), built from the app's own sprout geometry.
No third-party artwork or icon set was used, so there is nothing to attribute;
it is covered by the repository's own licence.

## Label icons (`labels/`, SCRUM-68)

One glyph per model label in `models/<version>/labels.txt`, shown where the app
names a single item:

- **Scan** -- a small disc inside the bottom-left corner of each detection box
  (`DetectionOverlay`), 16dp glyph on a 26dp disc of the bin colour with a white
  rim. Not drawn while a Quiz question is open: the glyph would give the
  answer away.
- **Quiz** -- the answer reveal, 28dp on a 48dp disc, with the tick or cross as
  a badge (`LearnMode`).
- **History** -- the leading disc of each row, 24dp (`HistoryScreen`).
- **Learn** -- each object tile, 24dp on a 44dp disc (`LearnScreen`), and the
  64dp hero disc of the Trashpedia page a tile opens (`TrashpediaDetailScreen`).

The five-bin controls (Quiz buttons, the Scan answer panel, the chips for
several objects) keep the category glyphs from `WasteCategoryUi.kt`: they ask
or answer "which bin", not "which item".

| File | Label | Category / bin |
|---|---|---|
| `plastic_bottle.svg` | plastic_bottle | Plastic / Yellow |
| `plastic_bag.svg` | plastic_bag | Plastic / Yellow |
| `plastic_food_container.svg` | plastic_food_container | Plastic / Yellow |
| `snack_bag.svg` | snack_bag | Plastic / Yellow |
| `aluminum_can.svg` | aluminum_can | Metal / Grey |
| `food_can.svg` | food_can | Metal / Grey |
| `glass_bottle.svg` | glass_bottle | Glass / Green |
| `cardboard_box.svg` | cardboard_box | Paper / Blue |
| `paper_sheet.svg` | paper_sheet | Paper / Blue |
| `battery.svg` | battery | E-waste / Drop-off |

### Format

- 24×24 viewBox, one filled path per icon, holes by the even-odd rule. No
  strokes, so the glyph thickens and thins with the tint and never depends on
  line width.
- Shipped as Android vector drawables (`res/drawable/ic_label_<label>.xml`),
  which scale to every density bucket; no PNG exports are needed. The SVG here
  and the `pathData` there are the same string -- change both together.
- Drawn to stay distinct at 15dp, the smallest size any glyph is shown at.
  The look-alike pairs are separated by silhouette, never by an inner detail
  alone: short neck and cap vs long neck (bottles), tall vs squat (cans),
  handles vs crimped ends (bags), lidded tub vs box.

### Licensing

**Original work, drawn for EcoSort by Haruto Iriyama (2026-09).** No
third-party artwork, icon font or generator was used, traced or adapted, so
there is no licence to comply with and nothing to attribute. The files are
covered by the repository's own licence.

The app's other icons are not covered by this section: they come from the
Material Icons set in `androidx.compose.material:material-icons-extended`,
Copyright Google LLC, under the Apache License 2.0.

### Adding a label

A class added to `classes.yaml` fails `LabelIconsTest` until it has a glyph:
draw `labels/<label>.svg`, copy its path into
`res/drawable/ic_label_<label>.xml`, and add the pair to `LabelIconRes`.
