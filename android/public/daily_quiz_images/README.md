# Daily Quiz images

Images here are served as static files via Firebase Hosting (`firebase deploy
--only hosting`) and referenced by `image_url` in Firestore's
`daily_quiz/{dateKey}` documents -- see `android/FIRESTORE.md`.

## Source and licence

Sourced from Roboflow Universe, `goeys-workspace/ai-smart-recycling-assitant`
(https://universe.roboflow.com/goeys-workspace/ai-smart-recycling-assitant),
the same dataset the object-detection model trains on -- CC BY 4.0.

Each bounding box in the corresponding Firestore question document is
converted from that project's YOLO-style center/width/height annotation
(normalized against the image's own dimensions) to the app's
left/top/right/bottom corner format; see the conversion notes in
`android/FIRESTORE.md`.
