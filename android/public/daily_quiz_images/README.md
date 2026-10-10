# Daily Quiz images

Images here are served as static files via Firebase Hosting (`firebase deploy
--only hosting`) and referenced by `image_url` in Firestore documents -- see
`android/FIRESTORE.md`.

Two layers:

- The two images at the top level (`C (28).jpg`, `IMG_0480.jpeg`) were added
  by hand, one at a time, directly into `daily_quiz/{dateKey}` documents.
- `pool/` (added for WBS 2.4.4's follow-up, replacing manual entry) is the
  curated bank behind `daily_quiz_pool/{id}` -- see
  `android/firestore-seed/seed-daily-quiz-pool.cjs`. The daily draw samples
  from this pool into `daily_quiz/{dateKey}` each day, rather than a question
  set being inserted by hand.

## Source and licence

`C (28).jpg`: Roboflow Universe, `goeys-workspace/ai-smart-recycling-assitant`
(https://universe.roboflow.com/goeys-workspace/ai-smart-recycling-assitant),
the same dataset the object-detection model trains on -- CC BY 4.0.

`pool/`: also Roboflow Universe, two further projects in the same workspace,
both CC BY 4.0:

- `pool/metal_*.jpg`, `pool/paper_*.jpg`, `pool/plastic_*.jpg`,
  `pool/glass_*.jpg` -- `goeys-workspace/waste-hsysm-a1tue`
  (https://universe.roboflow.com/goeys-workspace/waste-hsysm-a1tue). Each
  image's one annotated object was mapped from that project's own class name
  to the app's `WasteCategory` label (`Metal`/`Paper`/`cardboard` -> metal/
  paper, `Plastic` -> plastic, `glass` -> glass; `Random Trash` is not used).
- `pool/e_waste_*.jpg` -- `goeys-workspace/battery-kxr6t-fbbnr`
  (https://universe.roboflow.com/goeys-workspace/battery-kxr6t-fbbnr), the
  same source `ai/configs/label_map.yaml`'s `roboflow_battery` block already
  maps for training; all five of its battery sub-classes map to `e_waste`.

Only single-object images were used (one annotated item per photo, the same
bar the detector's held-out set applies), and `bounding_box` in each
corresponding Firestore document is the tight box around that one object's
polygon, converted straight from the export's already-normalized points --
no pixel math needed, unlike the center/width/height conversion
`android/FIRESTORE.md` documents for the two hand-added images above.
