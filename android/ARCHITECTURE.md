# Android app architecture

MVVM on Jetpack Compose, single `:app` module, three layers. Dependencies
point downward only: UI → data → Room. The UI layer never touches a DAO, and
the data layer never imports anything from `ui/`.

```
ui (Compose screens + ViewModels)
 │   StateFlow down, method calls up
 ▼
data (ScanHistoryRepository interface + Room-backed impl)
 │
 ▼
data/local (Room: entity, DAO, database)

ml/WasteDetector  ── the LiteRT seam, injected wherever detection is needed
di/AppContainer   ── hand-rolled DI, owned by EcoSortApplication
```

## Package map

| Package | Contents |
|---|---|
| `model/` | Plain Kotlin models shared by all layers: `ScanRecord`, `Detection`, `WasteCategory` |
| `ml/` | `WasteDetector` interface + `StubWasteDetector`. The LiteRT implementation replaces the stub in `DefaultAppContainer`. |
| `data/local/` | Room: `ScanRecordEntity`, `ScanRecordDao`, `EcoSortDatabase` |
| `data/` | `ScanHistoryRepository` (interface) and `RoomScanHistoryRepository`. Entity↔model mapping lives here; entities never leave this layer. |
| `di/` | `AppContainer` / `DefaultAppContainer`. No Hilt — with AGP 9's built-in Kotlin the KSP/Hilt version matrix is not worth it for one module. |
| `ui/navigation/` | `TopLevelDestination` (route + label + icon) and `EcoSortNavHost` |
| `ui/scan`, `ui/history`, `ui/stats` | One screen + one ViewModel per feature |
| `ui/common/` | UI metadata for `WasteCategory` (display name, icon, marker color) and the shared `CategoryDisc` element |
| `ui/theme/` | Hand-tuned Material 3 "forest" color schemes (light + dark), type scale, shapes. Dynamic color is off so demos look identical on every device. |

## Rules the structure encodes

- **ViewModels expose `StateFlow`, screens collect with
  `collectAsStateWithLifecycle()`.** No LiveData, no mutable state exposed.
- **ViewModels get dependencies through their companion `Factory`** (reads
  `AppContainer` from `EcoSortApplication` via `CreationExtras`). Screens call
  `viewModel(factory = XxxViewModel.Factory)`.
- **All DAO functions are `suspend` or return `Flow`** — nothing on the data
  path blocks the main thread, so repositories need no explicit dispatcher.
- **The raw model label string is what gets persisted.** `WasteCategory` is
  display metadata resolved at render time via `WasteCategory.fromLabel()`,
  with `UNKNOWN` as the fallback. The class list's source of truth stays
  `models/<version>/labels.txt` (root invariant #1); never treat the enum as a
  class-index table.
- **Room schema history is committed** under `app/schemas/` (configured via
  the `androidx.room` Gradle plugin). Bumping `@Database(version = …)` without
  a migration will fail review because the schema diff makes it visible.

## The two seams the M1 slice fills in

1. **Camera** (`ui/scan`): replace the placeholder `Box` in `ScanScreen` with
   a CameraX `PreviewView` + overlay. The analyzer calls
   `WasteDetector.detect(bitmap)` off the main thread and pushes results into
   `ScanViewModel.onDetections()`. The save path (`saveDetection` → Room row)
   already works end-to-end — the "Simulate detection" button exercises it.
2. **Model** (`ml/`): implement `WasteDetector` on LiteRT, reading
   `ecosort.tflite` + `labels.txt` + `model_card.json` from `models/<version>/`
   (input layout and NMS behavior come from the model card, not from
   assumptions). Swap it for `StubWasteDetector` in `DefaultAppContainer` —
   that one line is the only app change.

## Adding a screen

1. Create `ui/<feature>/` with `<Feature>Screen.kt` and `<Feature>ViewModel.kt`
   (copy the History pair — list + delete covers most shapes).
2. Add a route: entry in `TopLevelDestination` for a bottom tab, or a plain
   `composable(...)` in `EcoSortNavHost` for a detail screen.
3. New dependency? Add it to `AppContainer`, construct it in
   `DefaultAppContainer`, inject it in the ViewModel's `Factory`.

## Testing pattern

- **ViewModels** — JVM tests with `FakeScanHistoryRepository` +
  `MainDispatcherRule` (see `HistoryViewModelTest`). No Robolectric.
- **DAO / queries** — instrumented tests on an in-memory database (see
  `ScanRecordDaoTest`), run with `gradlew connectedDebugAndroidTest` on an
  emulator or device.
- Repositories are thin mapping layers; they're covered through the DAO tests
  and not tested separately until they grow logic.
