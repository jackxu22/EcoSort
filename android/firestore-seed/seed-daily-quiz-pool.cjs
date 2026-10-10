#!/usr/bin/env node
// Seeds daily_quiz_pool from daily_quiz_pool_manifest.json.
//
// daily_quiz_pool/{id} is the curated bank the daily draw samples 5-10
// questions from each day into daily_quiz/{dateKey} (WBS 2.4.4, SCRUM-60) --
// see ai/scripts (none yet) for that draw step. This script only loads the
// bank itself; it never writes daily_quiz directly.
//
//   node seed-daily-quiz-pool.cjs            dry run -- validates and prints a summary
//   node seed-daily-quiz-pool.cjs --write    also upsert into Firestore
//
// --write uses Application Default Credentials: GOOGLE_APPLICATION_CREDENTIALS
// pointing at a service-account key for ecosort-386b1, or `gcloud auth
// application-default login`. The Admin SDK bypasses firestore.rules, which
// denies all client access to daily_quiz_pool outright.
//
// Before running this, deploy the images themselves to Hosting:
//   cd android && firebase deploy --only hosting
// so https://ecosort-386b1.web.app/daily_quiz_images/pool/<filename> resolves
// before any document here points at it.
//
// Re-running is safe: ids are stable (e.g. "metal_01") and each run
// overwrites exactly the rows its manifest describes.

const { readFileSync } = require('node:fs');
const path = require('node:path');

const PROJECT_ID = 'ecosort-386b1';
const HOSTING_BASE = 'https://ecosort-386b1.web.app/daily_quiz_images/pool';
const MANIFEST_PATH = path.join(__dirname, 'daily_quiz_pool_manifest.json');

const VALID_CATEGORIES = new Set(['paper', 'plastic', 'metal', 'glass', 'e_waste']);

function toDocument(entry) {
  const { id, filename, category, bounding_box: box } = entry;
  if (!id || !filename) throw new Error(`manifest entry missing id/filename: ${JSON.stringify(entry)}`);
  if (!VALID_CATEGORIES.has(category)) throw new Error(`${id}: unknown category "${category}"`);
  for (const key of ['left', 'top', 'right', 'bottom']) {
    const value = box?.[key];
    if (typeof value !== 'number' || value < 0 || value > 1) {
      throw new Error(`${id}: bounding_box.${key} must be a number in [0, 1], got ${value}`);
    }
  }
  if (box.left >= box.right || box.top >= box.bottom) {
    throw new Error(`${id}: degenerate bounding_box ${JSON.stringify(box)}`);
  }
  return {
    id,
    data: {
      image_url: `${HOSTING_BASE}/${encodeURIComponent(filename)}`,
      category,
      bounding_box: { left: box.left, top: box.top, right: box.right, bottom: box.bottom },
    },
  };
}

async function upsert(documents) {
  const { initializeApp, applicationDefault } = require('firebase-admin/app');
  const { getFirestore } = require('firebase-admin/firestore');
  initializeApp({ credential: applicationDefault(), projectId: PROJECT_ID });
  const db = getFirestore();
  for (let i = 0; i < documents.length; i += 400) {
    const batch = db.batch();
    for (const { id, data } of documents.slice(i, i + 400)) {
      batch.set(db.doc(`daily_quiz_pool/${id}`), data);
    }
    await batch.commit();
    console.log(`wrote ${Math.min(i + 400, documents.length)} / ${documents.length}`);
  }
}

(async () => {
  const manifest = JSON.parse(readFileSync(MANIFEST_PATH, 'utf8'));
  const documents = manifest.map(toDocument);
  const byCategory = documents.reduce(
    (acc, d) => ({ ...acc, [d.data.category]: (acc[d.data.category] || 0) + 1 }),
    {},
  );
  console.log(`${documents.length} questions from ${MANIFEST_PATH}`, byCategory);
  if (process.argv.includes('--write')) {
    await upsert(documents);
  } else {
    console.log('dry run: pass --write to upsert into Firestore');
  }
})().catch(error => { console.error(error.message); process.exit(1); });
